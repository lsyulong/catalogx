package io.catalogx.infrastructure.persistence.mybatisplus.repository;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.DomainException;
import io.catalogx.core.assets.Asset;
import io.catalogx.core.connections.ConnectionRepository;
import io.catalogx.core.governance.GovernanceRepository;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.sync.SyncRepository.External;

import org.noear.solon.annotation.Component;
import org.noear.solon.annotation.Inject;
import org.noear.solon.data.annotation.Transaction;

import java.util.Map;

@Component
public class CatalogRegistrationWriter {
    @Inject private WorkspaceWriteAccess access;
    @Inject private ConnectionRepository connections;
    @Inject private CatalogRepository catalog;
    @Inject private GovernanceRepository governance;

    @Transaction
    public Asset register(
            String workspace,
            Actor actor,
            ConnectionRepository.Connection source,
            External external,
            Map<String, Object> projection,
            String search) {
        access.requireAdministratorOwner(workspace, actor);
        var current =
                connections.find(workspace, source.id()).orElseThrow(DomainException::missing);
        if (!current.connection().enabled() || current.connection().version() != source.version())
            throw DomainException.conflict();
        var asset =
                catalog.importTypedExternal(
                        workspace,
                        external.name(),
                        external.qualifiedName(),
                        external.kind(),
                        external.description(),
                        external.source(),
                        actor);
        governance.observe(workspace, actor, asset.id(), projection, search);
        return asset;
    }
}
