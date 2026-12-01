package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.catalogx.core.*;
import io.catalogx.core.analysis.AnalysisCollaboration;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.Actor;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.*;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.*;
import org.noear.solon.data.annotation.Transaction;

import java.time.OffsetDateTime;
import java.util.*;

@Component
public class MybatisAnalysisCollaboration implements AnalysisCollaboration {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Db("catalogx")
    private SavedAnalysisMapper saved;

    @Db("catalogx")
    private AnalysisVersionMapper history;

    @Inject private CatalogRepository audit;

    @Inject private WorkspaceWriteAccess writeAccess;

    private SavedAnalysisEntity visible(String workspace, String user, String id) {
        return Optional.ofNullable(
                        saved.selectOne(
                                Wrappers.<SavedAnalysisEntity>lambdaQuery()
                                        .eq(SavedAnalysisEntity::getWorkspaceId, workspace)
                                        .eq(SavedAnalysisEntity::getId, id)
                                        .and(
                                                w ->
                                                        w.eq(SavedAnalysisEntity::getActorId, user)
                                                                .or()
                                                                .eq(
                                                                        SavedAnalysisEntity
                                                                                ::getShared,
                                                                        true))))
                .orElseThrow(DomainException::missing);
    }

    @Override
    public PageSlice<Document> list(
            String workspace, String user, String search, int page, int size) {
        var q =
                Wrappers.<SavedAnalysisEntity>lambdaQuery()
                        .eq(SavedAnalysisEntity::getWorkspaceId, workspace)
                        .and(
                                w ->
                                        w.eq(SavedAnalysisEntity::getActorId, user)
                                                .or()
                                                .eq(SavedAnalysisEntity::getShared, true))
                        .orderByDesc(SavedAnalysisEntity::getUpdatedAt)
                        .orderByAsc(SavedAnalysisEntity::getId);
        if (!search.isBlank())
            q.and(
                    w ->
                            w.like(SavedAnalysisEntity::getName, search)
                                    .or()
                                    .like(SavedAnalysisEntity::getFolder, search)
                                    .or()
                                    .like(SavedAnalysisEntity::getTags, search));
        var r = saved.selectPage(new Page<>(page, size), q);
        return new PageSlice<>(
                r.getRecords().stream().map(MybatisAnalysisCollaboration::document).toList(),
                r.getTotal(),
                page,
                size);
    }

    @Override
    public Document read(String workspace, String user, String id) {
        return document(visible(workspace, user, id));
    }

    @Override
    public PageSlice<Document> versions(
            String workspace, String user, String id, int page, int size) {
        var current = visible(workspace, user, id);
        var r =
                history.selectPage(
                        new Page<>(page, size),
                        Wrappers.<AnalysisVersionEntity>lambdaQuery()
                                .eq(AnalysisVersionEntity::getWorkspaceId, workspace)
                                .eq(AnalysisVersionEntity::getAnalysisId, id)
                                .eq(
                                        !current.getActorId().equals(user),
                                        AnalysisVersionEntity::getShared,
                                        true)
                                .orderByDesc(AnalysisVersionEntity::getVersion));
        return new PageSlice<>(
                r.getRecords().stream()
                        .map(
                                e ->
                                        new Document(
                                                e.getAnalysisId(),
                                                e.getWorkspaceId(),
                                                e.getActorId(),
                                                e.getName(),
                                                e.getSql(),
                                                e.getMaxRows(),
                                                e.getVersion(),
                                                e.getUpdatedAt(),
                                                e.getFolder(),
                                                tags(e.getTags()),
                                                e.getShared()))
                        .toList(),
                r.getTotal(),
                page,
                size);
    }

    @Override
    @Transaction
    public Document sharing(
            String workspace,
            Actor actor,
            String id,
            long version,
            String folder,
            List<String> tags,
            boolean shared) {
        writeAccess.requireMember(workspace, actor);
        var current = visible(workspace, actor.id(), id);
        if (!current.getActorId().equals(actor.id())) throw DomainException.denied();
        if (saved.update(
                        Wrappers.<SavedAnalysisEntity>lambdaUpdate()
                                .eq(SavedAnalysisEntity::getWorkspaceId, workspace)
                                .eq(SavedAnalysisEntity::getActorId, actor.id())
                                .eq(SavedAnalysisEntity::getId, id)
                                .eq(SavedAnalysisEntity::getVersion, version)
                                .set(SavedAnalysisEntity::getFolder, folder)
                                .set(SavedAnalysisEntity::getTags, json(tags))
                                .set(SavedAnalysisEntity::getShared, shared)
                                .set(SavedAnalysisEntity::getVersion, version + 1)
                                .set(SavedAnalysisEntity::getUpdatedAt, OffsetDateTime.now()))
                != 1) throw DomainException.conflict();
        audit.recordEvent(
                workspace,
                actor,
                "ANALYSIS_SHARING_UPDATED",
                id,
                shared ? "分享到空间；不授予数据及结果权限" : "设为私有分析");
        return document(visible(workspace, actor.id(), id));
    }

    @Override
    @Transaction
    public Document copy(String workspace, Actor actor, String id) {
        writeAccess.requireMember(workspace, actor);
        var old = visible(workspace, actor.id(), id);
        if (saved.selectCount(
                        Wrappers.<SavedAnalysisEntity>lambdaQuery()
                                .eq(SavedAnalysisEntity::getWorkspaceId, workspace)
                                .eq(SavedAnalysisEntity::getActorId, actor.id()))
                >= 100) throw DomainException.invalid("每账号每空间最多保存 100 项分析");
        var copy = new SavedAnalysisEntity();
        copy.setId(UUID.randomUUID().toString());
        copy.setWorkspaceId(workspace);
        copy.setActorId(actor.id());
        String name = old.getName();
        copy.setName((name.length() > 116 ? name.substring(0, 116) : name) + " 副本");
        copy.setSql(old.getSql());
        copy.setMaxRows(old.getMaxRows());
        copy.setVersion(0L);
        copy.setUpdatedAt(OffsetDateTime.now());
        copy.setFolder(old.getFolder());
        copy.setTags(old.getTags());
        copy.setShared(false);
        saved.insert(copy);
        audit.recordEvent(workspace, actor, "ANALYSIS_COPIED", copy.getId(), "复制可见分析为私有副本");
        return document(copy);
    }

    private static Document document(SavedAnalysisEntity e) {
        return new Document(
                e.getId(),
                e.getWorkspaceId(),
                e.getActorId(),
                e.getName(),
                e.getSql(),
                e.getMaxRows(),
                e.getVersion(),
                e.getUpdatedAt(),
                e.getFolder(),
                tags(e.getTags()),
                e.getShared());
    }

    private static List<String> tags(String text) {
        try {
            return JSON.readValue(text, new TypeReference<List<String>>() {});
        } catch (Exception error) {
            throw new IllegalStateException("Invalid stored analysis tags");
        }
    }

    private static String json(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot encode analysis tags");
        }
    }
}
