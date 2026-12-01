package io.catalogx.core.analysis;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.assets.*;
import io.catalogx.core.identity.Actor;

import java.util.List;

public final class CollaborationService {
    private final AnalysisCollaboration repository;
    private final AccessService access;

    public CollaborationService(AnalysisCollaboration repository, AccessService access) {
        this.repository = repository;
        this.access = access;
    }

    public PageSlice<AnalysisCollaboration.Document> list(
            Actor actor, String workspace, String search, int page, int size) {
        access.requireMember(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.list(workspace, actor.id(), Checks.optionalText(search, 120), page, size);
    }

    public AnalysisCollaboration.Document read(Actor actor, String workspace, String id) {
        access.requireMember(actor, workspace);
        return repository.read(workspace, actor.id(), Checks.id(id));
    }

    public PageSlice<AnalysisCollaboration.Document> versions(
            Actor actor, String workspace, String id, int page, int size) {
        access.requireMember(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.versions(workspace, actor.id(), Checks.id(id), page, size);
    }

    public AnalysisCollaboration.Document sharing(
            Actor actor,
            String workspace,
            String id,
            Long version,
            String folder,
            List<String> tags,
            Boolean shared) {
        access.requireMember(actor, workspace);
        if (version == null || version < 0 || shared == null || tags == null || tags.size() > 20)
            throw DomainException.invalid("请提供版本、标签和分享范围");
        return repository.sharing(
                workspace,
                actor,
                Checks.id(id),
                version,
                Checks.optionalText(folder, 200),
                tags.stream().map(t -> Checks.text(t, "标签", 60)).distinct().sorted().toList(),
                shared);
    }

    public AnalysisCollaboration.Document copy(Actor actor, String workspace, String id) {
        access.requireMember(actor, workspace);
        return repository.copy(workspace, actor, Checks.id(id));
    }
}
