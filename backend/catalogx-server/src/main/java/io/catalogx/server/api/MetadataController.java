package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.analysis.AnalysisRepository;
import io.catalogx.core.assets.*;
import io.catalogx.server.security.CurrentRequest;
import io.catalogx.spi.MetadataProvider;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

@Controller
@Mapping("/api/v1/catalog")
@SaCheckLogin
public class MetadataController {
    @Post
    @Mapping("/journal/{id}/resolve")
    public Object resolve(Context context, String id) {
        var input = RequestBody.read(context, Resolution.class);
        metadata.resolve(request.actor(), request.workspace(), id, input.state(), input.message());
        return java.util.Map.of("resolved", true);
    }

    public record Resolution(String state, String message) {}

    @Inject private MetadataService metadata;
    @Inject private CurrentRequest request;

    @Get
    @Mapping("/operations")
    public MetadataProvider.Manifest operations() {
        return metadata.manifest(request.actor());
    }

    @Post
    @Mapping("/execute")
    public MetadataService.Outcome execute(Context context) {
        return metadata.execute(
                request.actor(),
                request.workspace(),
                RequestBody.read(context, MetadataProvider.Request.class));
    }

    @Get
    @Mapping("/journal")
    public PageSlice<AnalysisRepository.Operation> journal(Integer page, Integer size) {
        return metadata.operations(
                request.actor(),
                request.workspace(),
                page == null ? 1 : page,
                size == null ? 20 : size);
    }
}
