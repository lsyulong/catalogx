package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaCheckPermission;

import io.catalogx.core.DomainException;
import io.catalogx.core.assets.Asset;
import io.catalogx.core.assets.AssetService;
import io.catalogx.core.assets.PageSlice;
import io.catalogx.server.runtime.LanceSearchService;
import io.catalogx.server.security.CurrentRequest;
import io.catalogx.spi.LanceSearch;

import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Delete;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.annotation.Put;
import org.noear.solon.core.handle.Context;

import java.util.Map;

@Controller
@Mapping("/api/v1/assets")
@SaCheckLogin
public class AssetController {
    @Inject private AssetService assets;
    @Inject private CurrentRequest request;
    @Inject private LanceSearchService vectors;

    @Get
    @Mapping("/{id}/vector-search")
    @SaCheckPermission("asset:read")
    public LanceSearch.Describe describeVectors(String id) {
        return vectors.describe(request.actor(), request.workspace(), id);
    }

    @Post
    @Mapping("/{id}/vector-search")
    @SaCheckPermission("asset:read")
    public LanceSearch.Result searchVectors(Context context, String id) {
        return vectors.search(
                request.actor(),
                request.workspace(),
                id,
                RequestBody.read(context, LanceSearch.Input.class));
    }

    @Get
    @Mapping("")
    @SaCheckPermission("asset:read")
    public PageSlice<Asset> list(String search, Integer page, Integer size) {
        return assets.list(
                request.actor(),
                request.workspace(),
                search,
                page == null ? 1 : page,
                size == null ? 20 : size);
    }

    @Post
    @Mapping("")
    @SaCheckPermission("asset:write")
    public Asset create(Context context) {
        CreateAsset input = RequestBody.read(context, CreateAsset.class);
        context.status(201);
        return assets.create(
                request.actor(),
                request.workspace(),
                input.name(),
                input.qualifiedName(),
                input.kind(),
                input.description());
    }

    @Put
    @Mapping("/{id}")
    @SaCheckPermission("asset:write")
    public Asset update(Context context, String id) {
        UpdateAsset input = RequestBody.read(context, UpdateAsset.class);
        if (input.version() == null) throw DomainException.invalid("必须提供资产版本号");
        return assets.update(
                request.actor(),
                request.workspace(),
                id,
                input.version(),
                input.name(),
                input.description());
    }

    @Delete
    @Mapping("/{id}")
    @SaCheckPermission("asset:write")
    public Object delete(String id, Long version) {
        if (version == null) throw DomainException.invalid("必须提供资产版本号");
        assets.delete(request.actor(), request.workspace(), id, version);
        return Map.of("deleted", true);
    }

    public record CreateAsset(String name, String qualifiedName, String kind, String description) {}

    public record UpdateAsset(String name, String description, Long version) {}
}
