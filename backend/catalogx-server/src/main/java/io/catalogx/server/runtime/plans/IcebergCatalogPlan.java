package io.catalogx.server.runtime.plans;

import io.catalogx.core.DomainException;
import io.catalogx.spi.MetadataProvider;

import java.net.URI;
import java.util.Map;

public final class IcebergCatalogPlan implements CatalogPlanDialect {
    private final URI endpoint;
    private final String metalake;
    private final String catalog;
    private final String delegation;

    public IcebergCatalogPlan(String endpoint, String metalake, String catalog) {
        this(endpoint, metalake, catalog, "none");
    }

    public IcebergCatalogPlan(String endpoint, String metalake, String catalog, String delegation) {
        this.endpoint = endpoint(endpoint);
        if (metalake.isBlank() || catalog.isBlank())
            throw new IllegalArgumentException(
                    "Iceberg execution requires an explicit metalake and catalog");
        this.metalake = metalake;
        this.catalog = catalog;
        if (!"none".equals(delegation) && !"vended_credentials".equals(delegation))
            throw new IllegalArgumentException("Unsupported Iceberg access delegation mode");
        this.delegation = delegation;
    }

    @Override
    public String provider() {
        return "lakehouse-iceberg";
    }

    @Override
    public String readOnlyPlan(Map<?, ?> properties, String alias) {
        throw DomainException.invalid("生成 Iceberg 挂载计划需要请求来源目录");
    }

    @Override
    public String readOnlyPlan(MetadataProvider metadata, Source source) {
        requireSource(source);
        Object advertised =
                metadata.invoke(
                                new MetadataProvider.Request(
                                        "getIcebergRestServiceUri",
                                        Map.of(),
                                        Map.of("metalake", metalake),
                                        null))
                        .document()
                        .get("uri");
        if (!matchesEndpoint(advertised))
            throw new DomainException(
                    409, "ICEBERG_ENDPOINT_MISMATCH", "来源 Metalake 未返回预先配置的 Iceberg REST 地址");
        return attach(source.alias());
    }

    @Override
    public void validateStoredPlan(Source source, String plan) {
        requireSource(source);
        if (!attach(source.alias()).equals(plan))
            throw new DomainException(
                    409, "CATALOG_PLAN_CHANGED", "Iceberg REST 接入配置已变更，请重新生成执行配置");
    }

    private void requireSource(Source source) {
        if (!metalake.equals(source.metalake()) || !catalog.equals(source.catalog()))
            throw DomainException.invalid("此 Iceberg 目录未配置自动挂载");
        if (source.sourceSchema() != null && !source.sourceSchema().isBlank())
            throw DomainException.invalid("Iceberg 挂载不接受数据库范围参数");
    }

    private String attach(String alias) {
        return "ATTACH "
                + literal(catalog)
                + " AS "
                + CatalogPlanDialect.quote(alias)
                + " (TYPE ICEBERG, ENDPOINT "
                + literal(endpoint.toASCIIString())
                + ", AUTHORIZATION_TYPE 'none', ACCESS_DELEGATION_MODE "
                + literal(delegation)
                + ", READ_ONLY)";
    }

    private boolean matchesEndpoint(Object advertised) {
        if (!(advertised instanceof String uri)) return false;
        try {
            return endpoint.equals(endpoint(uri));
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    private static URI endpoint(String value) {
        var uri = URI.create(value);
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null
                || uri.getPort() == 0
                || uri.getPort() > 65535
                || uri.getRawUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || !("/iceberg".equals(uri.getRawPath()) || "/iceberg/".equals(uri.getRawPath())))
            throw new IllegalArgumentException("Invalid Gravitino Iceberg REST endpoint");
        return uri.resolve("/iceberg");
    }

    private static String literal(String value) {
        return "'" + value.replace("'", "''") + "'";
    }
}
