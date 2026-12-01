package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.analysis.*;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

import java.util.List;

@Controller
@Mapping("/api/v1/analyses/library")
@SaCheckLogin
public class CollaborationController {
    @Inject private CollaborationService service;
    @Inject private CurrentRequest request;

    @Get
    @Mapping("")
    public PageSlice<AnalysisCollaboration.Document> list(
            String search, Integer page, Integer size) {
        return service.list(
                request.actor(),
                request.workspace(),
                search,
                page == null ? 1 : page,
                size == null ? 20 : size);
    }

    @Get
    @Mapping("/{id}")
    public AnalysisCollaboration.Document read(String id) {
        return service.read(request.actor(), request.workspace(), id);
    }

    @Get
    @Mapping("/{id}/versions")
    public PageSlice<AnalysisCollaboration.Document> versions(
            String id, Integer page, Integer size) {
        return service.versions(
                request.actor(),
                request.workspace(),
                id,
                page == null ? 1 : page,
                size == null ? 20 : size);
    }

    @Put
    @Mapping("/{id}/sharing")
    public AnalysisCollaboration.Document share(Context context, String id) {
        var input = RequestBody.read(context, Input.class);
        return service.sharing(
                request.actor(),
                request.workspace(),
                id,
                input.version(),
                input.folder(),
                input.tags(),
                input.shared());
    }

    @Post
    @Mapping("/{id}/copy")
    public AnalysisCollaboration.Document copy(String id) {
        return service.copy(request.actor(), request.workspace(), id);
    }

    public record Input(String folder, List<String> tags, Boolean shared, Long version) {}
}
