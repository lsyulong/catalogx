package io.catalogx.server.api;

import static io.catalogx.core.governance.GovernanceRepository.*;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.governance.*;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

import java.time.OffsetDateTime;
import java.util.List;

@Controller
@Mapping("/api/v1")
@SaCheckLogin
public class GovernanceController {
    @Inject private GovernanceService service;
    @Inject private CurrentRequest request;

    @Post
    @Mapping("/assets/lookup")
    public java.util.List<io.catalogx.core.assets.Asset> lookup(Context context) {
        var input = RequestBody.read(context, LookupInput.class);
        return service.lookup(request.actor(), request.workspace(), input.ids());
    }

    public record LookupInput(List<String> ids) {}

    @Get
    @Mapping("/assets/{id}/profile")
    public Profile profile(String id) {
        return service.profile(request.actor(), request.workspace(), id);
    }

    @Put
    @Mapping("/assets/{id}/profile")
    public Profile save(Context context, String id) {
        var input = RequestBody.read(context, ProfileInput.class);
        return service.save(
                request.actor(),
                request.workspace(),
                id,
                input.version(),
                input.tags(),
                input.ownerId(),
                input.restricted(),
                input.status());
    }

    @Get
    @Mapping("/access/requests")
    public PageSlice<Request> requests(Integer page, Integer size) {
        return service.requests(request.actor(), request.workspace(), page(page), size(size));
    }

    @Post
    @Mapping("/access/requests")
    public Request apply(Context context) {
        var input = RequestBody.read(context, RequestInput.class);
        var result =
                service.request(
                        request.actor(),
                        request.workspace(),
                        input.assetId(),
                        input.action(),
                        input.reason());
        context.status(201);
        return result;
    }

    @Post
    @Mapping("/access/requests/{id}/decision")
    public Request decide(Context context, String id) {
        var input = RequestBody.read(context, DecisionInput.class);
        return service.decide(
                request.actor(),
                request.workspace(),
                id,
                input.version(),
                input.approved(),
                input.decision(),
                time(input.expiresAt()));
    }

    @Get
    @Mapping("/access/grants")
    public PageSlice<Grant> grants(Integer page, Integer size) {
        return service.grants(request.actor(), request.workspace(), page(page), size(size));
    }

    @Post
    @Mapping("/access/grants/{id}/revoke")
    public Grant revoke(String id, Long version) {
        return service.revoke(request.actor(), request.workspace(), id, version);
    }

    @Get
    @Mapping("/assets/{id}/lineage")
    public PageSlice<Edge> lineage(String id, Integer page, Integer size) {
        return service.lineage(request.actor(), request.workspace(), id, page(page), size(size));
    }

    @Post
    @Mapping("/lineage/events")
    public Edge ingest(Context context) {
        var input = RequestBody.read(context, LineageInput.class);
        var result =
                service.ingest(
                        request.actor(),
                        request.workspace(),
                        input.eventId(),
                        input.sourceId(),
                        input.targetId(),
                        input.source(),
                        time(input.observedAt()));
        context.status(201);
        return result;
    }

    @Post
    @Mapping("/lineage/openlineage")
    public List<Edge> ingestOpenLineage(Context context) {
        return OpenLineageRequest.ingest(context, service, request.actor(), request.workspace());
    }

    private static OffsetDateTime time(String value) {
        try {
            return OffsetDateTime.parse(value);
        } catch (RuntimeException error) {
            throw io.catalogx.core.DomainException.invalid("时间须为带时区的 ISO 8601 格式");
        }
    }

    private static int page(Integer value) {
        return value == null ? 1 : value;
    }

    private static int size(Integer value) {
        return value == null ? 20 : value;
    }

    public record ProfileInput(
            List<String> tags, String ownerId, Boolean restricted, String status, Long version) {}

    public record RequestInput(String assetId, Action action, String reason) {}

    public record DecisionInput(
            Boolean approved, String decision, String expiresAt, Long version) {}

    public record LineageInput(
            String eventId, String sourceId, String targetId, String source, String observedAt) {}
}
