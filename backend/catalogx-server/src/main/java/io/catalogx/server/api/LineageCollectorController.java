package io.catalogx.server.api;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.governance.GovernanceRepository.Edge;
import io.catalogx.core.governance.GovernanceService;
import io.catalogx.server.security.LineageCollectorIdentity;

import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.Context;

import java.util.List;

@Controller
public class LineageCollectorController {
    @Inject private GovernanceService governance;
    @Inject private CatalogRepository accounts;
    @Inject private LineageCollectorIdentity identity;

    @Post
    @Mapping("/api/v1/lineage")
    public List<Edge> ingest(Context context) {
        var principal = identity.authenticate(context.header("Authorization"), accounts);
        return OpenLineageRequest.ingest(
                context, governance, principal.actor(), principal.workspace());
    }
}
