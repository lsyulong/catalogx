package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.connections.*;
import io.catalogx.server.runtime.ConnectionRuntime;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

import java.util.Map;

@Controller
@Mapping("/api/v1/connections")
@SaCheckLogin
public class ConnectionController {
    @Inject private ConnectionService service;
    @Inject private ConnectionRuntime runtime;
    @Inject private CurrentRequest request;
    @Inject private io.catalogx.server.runtime.CatalogEntityService entities;
    @Inject private io.catalogx.core.assets.MetadataService metadata;

    @Get
    @Mapping("/types")
    public java.util.List<io.catalogx.spi.ConnectionType> types() {
        return service.types(request.actor(), request.workspace());
    }

    @Get
    @Mapping("")
    public PageSlice<ConnectionRepository.Connection> list(Integer page, Integer size) {
        return service.list(
                request.actor(),
                request.workspace(),
                page == null ? 1 : page,
                size == null ? 20 : size);
    }

    @Post
    @Mapping("")
    public ConnectionRepository.Connection create(Context context) {
        var result = save(context, null);
        context.status(201);
        return result;
    }

    @Put
    @Mapping("/{id}")
    public ConnectionRepository.Connection update(Context context, String id) {
        return save(context, id);
    }

    private ConnectionRepository.Connection save(Context context, String id) {
        var input = RequestBody.read(context, Input.class);
        var workspace = request.workspace();
        var result =
                service.save(
                        request.actor(),
                        workspace,
                        id,
                        input.version(),
                        input.name(),
                        input.provider(),
                        input.endpoint(),
                        input.auxiliaryEndpoint(),
                        input.scopeMetalake(),
                        input.scopeCatalog(),
                        input.enabled(),
                        input.credential(),
                        Boolean.TRUE.equals(input.clearCredential()));
        runtime.invalidate(workspace, result.id());
        return result;
    }

    @Delete
    @Mapping("/{id}")
    public Object delete(String id, Long version) {
        String workspace = request.workspace();
        service.delete(request.actor(), workspace, id, version);
        runtime.invalidate(workspace, id);
        return Map.of("deleted", true);
    }

    @Post
    @Mapping("/{id}/probe")
    public ConnectionRuntime.Probe probe(String id) {
        return runtime.probe(request.actor(), request.workspace(), id);
    }

    @Post
    @Mapping("/{id}/metadata")
    public io.catalogx.core.assets.MetadataService.Outcome invoke(Context context, String id) {
        var actor = request.actor();
        String workspace = request.workspace();
        var input = RequestBody.read(context, io.catalogx.spi.MetadataProvider.Request.class);
        try (var lease = runtime.acquire(actor, workspace, id)) {
            var connection = lease.connection();
            boolean global =
                    connection.scopeMetalake().equals("*") && connection.scopeCatalog().equals("*");
            if (!global
                    && (connection.scopeMetalake().isEmpty()
                            || connection.scopeCatalog().isEmpty()
                            || !connection.scopeMetalake().equals(input.path().get("metalake"))
                            || !connection.scopeCatalog().equals(input.path().get("catalog"))))
                throw io.catalogx.core.DomainException.denied();
            if (!(lease.provider() instanceof io.catalogx.spi.MetadataProvider provider))
                throw io.catalogx.core.DomainException.invalid("此连接不是目录服务");
            var operation =
                    provider.manifest().operations().stream()
                            .filter(o -> o.id().equals(input.operationId()))
                            .findFirst()
                            .orElseThrow(io.catalogx.core.DomainException::missing);
            if (!global
                    && (!operation.path().contains("{metalake}")
                            || !operation.path().contains("{catalog}")))
                throw io.catalogx.core.DomainException.denied();
            return metadata.execute(actor, workspace, input, provider);
        }
    }

    @Post
    @Mapping("/{id}/register")
    public io.catalogx.core.assets.Asset register(Context context, String id) {
        var input = RequestBody.read(context, RegisterInput.class);
        var asset =
                entities.register(
                        request.actor(),
                        request.workspace(),
                        id,
                        input.schema(),
                        input.name(),
                        input.kind());
        context.status(201);
        return asset;
    }

    public record RegisterInput(String schema, String name, String kind) {}

    public record Input(
            String name,
            String provider,
            String endpoint,
            String auxiliaryEndpoint,
            String scopeMetalake,
            String scopeCatalog,
            Boolean enabled,
            String credential,
            Boolean clearCredential,
            Long version) {
        @Override
        public String toString() {
            return "ConnectionInput[REDACTED]";
        }
    }
}
