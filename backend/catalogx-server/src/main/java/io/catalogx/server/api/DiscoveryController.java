package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.assets.*;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

import java.util.List;

@Controller
@Mapping("/api/v1/discovery")
@SaCheckLogin
public class DiscoveryController {
    @Inject private CatalogImportService discovery;
    @Inject private CurrentRequest request;

    @Get
    @Mapping("/schemas")
    public List<String> schemas(String metalake, String catalog) {
        return discovery.schemas(request.actor(), metalake, catalog);
    }

    @Get
    @Mapping("/tables")
    public List<String> tables(String metalake, String catalog, String schema) {
        return discovery.tables(request.actor(), metalake, catalog, schema);
    }

    @Post
    @Mapping("/import")
    public Asset register(Context context) {
        Input input = RequestBody.read(context, Input.class);
        return discovery.register(
                request.actor(),
                request.workspace(),
                input.metalake(),
                input.catalog(),
                input.schema(),
                input.table());
    }

    @Get
    @Mapping("/objects")
    public List<String> objects(String metalake, String catalog, String schema, String kind) {
        return discovery.objects(request.actor(), metalake, catalog, schema, kind);
    }

    @Post
    @Mapping("/import-object")
    public Asset registerObject(Context context) {
        ObjectInput input = RequestBody.read(context, ObjectInput.class);
        return discovery.registerObject(
                request.actor(),
                request.workspace(),
                input.metalake(),
                input.catalog(),
                input.schema(),
                input.name(),
                input.kind());
    }

    public record ObjectInput(
            String metalake, String catalog, String schema, String name, String kind) {}

    public record Input(String metalake, String catalog, String schema, String table) {}
}
