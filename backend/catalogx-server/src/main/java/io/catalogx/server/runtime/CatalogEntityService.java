package io.catalogx.server.runtime;

import io.catalogx.core.*;
import io.catalogx.core.assets.Asset;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.sync.SyncRepository.External;
import io.catalogx.infrastructure.persistence.mybatisplus.repository.CatalogRegistrationWriter;
import io.catalogx.spi.*;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Imports only an explicit metadata projection. Catalog secrets/properties are never indexed. */
public final class CatalogEntityService {
    private final ConnectionRuntime runtime;
    private final CatalogRegistrationWriter writer;

    public CatalogEntityService(ConnectionRuntime runtime, CatalogRegistrationWriter writer) {
        this.runtime = runtime;
        this.writer = writer;
    }

    public Asset register(
            Actor actor,
            String workspace,
            String connectionId,
            String schema,
            String name,
            String kind) {
        try (var lease = runtime.acquire(actor, workspace, connectionId)) {
            var connection = lease.connection();
            if (connection.scopeMetalake().isEmpty()
                    || connection.scopeCatalog().isEmpty()
                    || connection.scopeMetalake().equals("*")
                    || connection.scopeCatalog().equals("*"))
                throw DomainException.invalid("请先配置连接的目录管理范围");
            schema = Checks.text(schema, "Schema", 128);
            name = Checks.text(name, "资产名称", 120);
            String key =
                    switch (kind == null ? "" : kind) {
                        case "TABLE" -> "table";
                        case "VIEW" -> "view";
                        case "FILESET" -> "fileset";
                        case "TOPIC" -> "topic";
                        case "MODEL" -> "model";
                        case "FUNCTION" -> "function";
                        default -> throw DomainException.invalid("资产类型不支持");
                    };
            String operation =
                    key.equals("function")
                            ? "getFunction"
                            : key.equals("model")
                                    ? "getModel"
                                    : "load"
                                            + Character.toUpperCase(key.charAt(0))
                                            + key.substring(1);
            if (!(lease.provider() instanceof MetadataProvider metadata))
                throw DomainException.invalid("请选择目录连接");
            var reply =
                    metadata.invoke(
                            new MetadataProvider.Request(
                                    operation,
                                    Map.of(
                                            "metalake",
                                            connection.scopeMetalake(),
                                            "catalog",
                                            connection.scopeCatalog(),
                                            "schema",
                                            schema,
                                            key,
                                            name),
                                    Map.of(),
                                    null));
            if (!(reply.document().get(key) instanceof Map<?, ?> object)
                    || !name.equals(object.get("name")))
                throw new DomainException(502, "INVALID_UPSTREAM", "目录未返回预期的对象详情");
            Map<String, Object> projection = MetadataProjection.project(object, 0);
            String source =
                    "gravitino+instance://"
                            + connectionId
                            + "/"
                            + segment(connection.scopeMetalake())
                            + "/"
                            + segment(connection.scopeCatalog())
                            + "/"
                            + segment(schema)
                            + "/"
                            + kind.toLowerCase(Locale.ROOT)
                            + "/"
                            + segment(name);
            String qualified =
                    Checks.text(
                            (kind.equals("TABLE") ? "" : kind.toLowerCase(Locale.ROOT) + ":")
                                    + connection.scopeMetalake()
                                    + "."
                                    + connection.scopeCatalog()
                                    + "."
                                    + schema
                                    + "."
                                    + name,
                            "完整名称",
                            255);
            String comment =
                    object.get("comment") instanceof String text
                            ? Checks.optionalText(text, 2000)
                            : "";
            String search = projection.toString();
            if (search.length() > 30000) search = search.substring(0, 30000);
            return writer.register(
                    workspace,
                    actor,
                    connection,
                    new External(Checks.text(source, "来源引用", 1000), qualified, name, kind, comment),
                    projection,
                    search);
        } catch (ProviderException error) {
            throw new DomainException(503, "PROVIDER_UNAVAILABLE", "目录对象读取失败，请检查对象及连接权限");
        }
    }

    static String segment(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
