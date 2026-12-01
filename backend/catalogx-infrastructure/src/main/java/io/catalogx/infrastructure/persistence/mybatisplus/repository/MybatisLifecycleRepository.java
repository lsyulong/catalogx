package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;

import io.catalogx.core.*;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.operations.LifecycleRepository;
import io.catalogx.core.sync.StagedSyncRepository;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.*;
import io.catalogx.infrastructure.persistence.mybatisplus.mapper.*;

import org.apache.ibatis.solon.annotation.Db;
import org.noear.solon.annotation.*;
import org.noear.solon.data.annotation.Transaction;

import java.time.OffsetDateTime;
import java.util.List;

@Component
public class MybatisLifecycleRepository implements LifecycleRepository {
    @Db("catalogx")
    private LifecycleMapper lifecycle;

    @Db("catalogx")
    private SyncRunMapper runs;

    @Db("catalogx")
    private SyncChangeMapper changes;

    @Db("catalogx")
    private ScanCheckpointMapper checkpoints;

    @Inject private StagedSyncRepository stage;
    @Inject private CatalogRepository audit;

    @Override
    @Transaction
    public Cleanup prune(int historyDays, int auditDays, int batch) {
        if (historyDays < 7
                || historyDays > 3650
                || auditDays < 30
                || auditDays > 3650
                || batch < 1
                || batch > 1000) throw new IllegalArgumentException("Invalid lifecycle budget");
        var cutoff = OffsetDateTime.now().minusDays(historyDays);
        long queryCount = lifecycle.queries(cutoff, batch) + lifecycle.managed(cutoff, batch);
        var old =
                runs.selectList(
                        Wrappers.<SyncRunEntity>lambdaQuery()
                                .in(
                                        SyncRunEntity::getState,
                                        List.of("APPLIED", "FAILED", "CANCELLED", "INTERRUPTED"))
                                .lt(SyncRunEntity::getFinishedAt, cutoff)
                                .orderByAsc(SyncRunEntity::getFinishedAt)
                                .orderByAsc(SyncRunEntity::getId)
                                .last("LIMIT " + batch + " FOR UPDATE SKIP LOCKED"));
        long syncCount = 0;
        for (var run : old) {
            stage.discard(run.getWorkspaceId(), run.getId());
            changes.delete(
                    Wrappers.<SyncChangeEntity>lambdaQuery()
                            .eq(SyncChangeEntity::getWorkspaceId, run.getWorkspaceId())
                            .eq(SyncChangeEntity::getRunId, run.getId()));
            checkpoints.delete(
                    Wrappers.<ScanCheckpointEntity>lambdaQuery()
                            .eq(ScanCheckpointEntity::getWorkspaceId, run.getWorkspaceId())
                            .eq(ScanCheckpointEntity::getId, run.getId()));
            syncCount +=
                    runs.delete(
                            Wrappers.<SyncRunEntity>lambdaQuery()
                                    .eq(SyncRunEntity::getWorkspaceId, run.getWorkspaceId())
                                    .eq(SyncRunEntity::getId, run.getId())
                                    .eq(SyncRunEntity::getState, run.getState())
                                    .eq(SyncRunEntity::getFinishedAt, run.getFinishedAt()));
        }
        long operations = lifecycle.operations(cutoff, batch);
        long versions = lifecycle.versions(batch);
        long audits = lifecycle.audit(OffsetDateTime.now().minusDays(auditDays), batch);
        int operational =
                lifecycle.profiles(cutoff)
                        + lifecycle.states()
                        + lifecycle.tickets()
                        + lifecycle.sessions()
                        + lifecycle.replays()
                        + lifecycle.throttles()
                        + lifecycle.lineageRuns(batch);
        if (queryCount + syncCount + operations + versions + audits > 0)
            audit.recordEvent(
                    null,
                    new Actor(null, "系统维护", false),
                    "LIFECYCLE_PRUNED",
                    "retention",
                    "按保留策略清理：查询 "
                            + queryCount
                            + "，同步 "
                            + syncCount
                            + "，操作 "
                            + operations
                            + "，版本 "
                            + versions
                            + "，审计 "
                            + audits);
        return new Cleanup(queryCount, syncCount, operations, versions, audits);
    }
}
