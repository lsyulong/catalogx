package io.catalogx.core.assets;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.identity.Actor;
import io.catalogx.spi.*;

import java.util.List;
import java.util.function.Supplier;

public final class CatalogImportService {
    private final ProviderRegistry providers;
    private final AccessService access;
    private final CatalogRepository repository;

    public CatalogImportService(
            ProviderRegistry providers, AccessService access, CatalogRepository repository) {
        this.providers = providers;
        this.access = access;
        this.repository = repository;
    }

    private CatalogProvider provider(Actor actor) {
        access.requireAdministrator(actor);
        return providers
                .find("gravitino")
                .filter(CatalogProvider.class::isInstance)
                .map(CatalogProvider.class::cast)
                .orElseThrow(DomainException::missing);
    }

    public List<String> schemas(Actor actor, String metalake, String catalog) {
        return call(() -> provider(actor).listSchemas(metalake, catalog));
    }

    public List<String> tables(Actor actor, String metalake, String catalog, String schema) {
        return call(() -> provider(actor).listTables(metalake, catalog, schema));
    }

    public Asset register(
            Actor actor,
            String workspace,
            String metalake,
            String catalog,
            String schema,
            String table) {
        access.requireOwner(actor, workspace);
        var value = inspect(actor, metalake, catalog, schema, table, "TABLE");
        return repository.importExternal(
                workspace,
                value.name(),
                value.qualifiedName(),
                value.description(),
                value.source(),
                actor);
    }

    private MetadataProvider metadata(Actor actor) {
        var provider = provider(actor);
        if (!(provider instanceof MetadataProvider metadata))
            throw new DomainException(503, "PROVIDER_UNAVAILABLE", "目录提供方尚不支持多类型资产");
        return metadata;
    }

    private static String objectKey(String kind) {
        return switch (kind == null ? "" : kind) {
            case "TABLE" -> "table";
            case "FILESET" -> "fileset";
            case "TOPIC" -> "topic";
            case "MODEL" -> "model";
            case "FUNCTION" -> "function";
            default -> throw DomainException.invalid("不支持此资产类型");
        };
    }

    public List<String> objects(
            Actor actor, String metalake, String catalog, String schema, String kind) {
        if ("TABLE".equals(kind)) return tables(actor, metalake, catalog, schema);
        String key = objectKey(kind);
        String operation =
                switch (key) {
                    case "fileset" -> "listFilesets";
                    case "topic" -> "listTopics";
                    case "function" -> "listFunctions";
                    default -> "listModels";
                };
        var document = invoke(actor, operation, objectPath(metalake, catalog, schema, null, null));
        Object identifiers = document.get("identifiers");
        if (!(identifiers instanceof List<?> list))
            throw new DomainException(502, "INVALID_UPSTREAM", "外部资产列表格式不兼容");
        var names = new java.util.ArrayList<String>();
        for (Object item : list) {
            if (!(item instanceof java.util.Map<?, ?> map)
                    || !(map.get("name") instanceof String name)
                    || name.isBlank())
                throw new DomainException(502, "INVALID_UPSTREAM", "外部资产标识格式不兼容");
            names.add(name);
        }
        return List.copyOf(names);
    }

    public Asset registerObject(
            Actor actor,
            String workspace,
            String metalake,
            String catalog,
            String schema,
            String name,
            String kind) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, workspace);
        var value = inspect(actor, metalake, catalog, schema, name, kind);
        return repository.importTypedExternal(
                workspace,
                value.name(),
                value.qualifiedName(),
                value.kind(),
                value.description(),
                value.source(),
                actor);
    }

    public io.catalogx.core.sync.SyncRepository.External inspect(
            Actor actor, String metalake, String catalog, String schema, String name, String kind) {
        String key = objectKey(kind);
        String description;
        if (kind.equals("TABLE"))
            description =
                    call(() -> provider(actor).loadTable(metalake, catalog, schema, name))
                            .description();
        else {
            String operation =
                    switch (key) {
                        case "fileset" -> "loadFileset";
                        case "topic" -> "loadTopic";
                        case "function" -> "getFunction";
                        default -> "getModel";
                    };
            var document =
                    invoke(actor, operation, objectPath(metalake, catalog, schema, key, name));
            Object raw = document.get(key);
            if (!(raw instanceof java.util.Map<?, ?> object) || !name.equals(object.get("name")))
                throw new DomainException(502, "INVALID_UPSTREAM", "外部资产详情格式不兼容");
            description = object.get("comment") instanceof String comment ? comment : "";
        }
        String qualified =
                (kind.equals("TABLE") ? "" : kind.toLowerCase(java.util.Locale.ROOT) + ":")
                        + String.join(".", metalake, catalog, schema, name);
        String source =
                (kind.equals("TABLE") ? "gravitino" : "gravitino+" + key)
                        + "://"
                        + scope(metalake, catalog, schema)
                        + encode(name);
        return new io.catalogx.core.sync.SyncRepository.External(
                Checks.text(source, "来源引用", 1000),
                Checks.text(qualified, "外部资产完整名称", 255),
                Checks.text(name, "资产名称", 120),
                kind,
                Checks.optionalText(description, 2000));
    }

    public static String scope(String metalake, String catalog, String schema) {
        return java.util.stream.Stream.of(metalake, catalog, schema)
                        .map(CatalogImportService::encode)
                        .collect(java.util.stream.Collectors.joining("/"))
                + "/";
    }

    private static String encode(String value) {
        return java.net.URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8)
                .replace("+", "%20");
    }

    private static java.util.Map<String, String> objectPath(
            String metalake, String catalog, String schema, String key, String name) {
        var path = new java.util.HashMap<String, String>();
        path.put("metalake", Checks.text(metalake, "Metalake", 128));
        path.put("catalog", Checks.text(catalog, "目录", 128));
        path.put("schema", Checks.text(schema, "Schema", 128));
        if (key != null) path.put(key, Checks.text(name, "资产名称", 120));
        return path;
    }

    private java.util.Map<String, Object> invoke(
            Actor actor, String operation, java.util.Map<String, String> path) {
        try {
            return metadata(actor)
                    .invoke(new MetadataProvider.Request(operation, path, java.util.Map.of(), null))
                    .document();
        } catch (ProviderCallException error) {
            throw new DomainException(error.status(), "UPSTREAM_REJECTED", error.getMessage());
        }
    }

    private static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (ProviderException error) {
            throw new DomainException(503, "PROVIDER_UNAVAILABLE", error.getMessage());
        }
    }
}
