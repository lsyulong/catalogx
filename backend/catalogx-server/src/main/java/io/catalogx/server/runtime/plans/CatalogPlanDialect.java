package io.catalogx.server.runtime.plans;

import io.catalogx.spi.MetadataProvider;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

public interface CatalogPlanDialect {
    String provider();

    String readOnlyPlan(Map<?, ?> properties, String alias);

    default String readOnlyPlan(Map<?, ?> properties, String alias, String sourceSchema) {
        if (sourceSchema != null && !sourceSchema.isBlank())
            throw io.catalogx.core.DomainException.invalid("此来源类型不接受数据库范围参数");
        return readOnlyPlan(properties, alias);
    }

    record Source(
            String metalake,
            String catalog,
            Map<?, ?> properties,
            String alias,
            String sourceSchema) {}

    default String readOnlyPlan(MetadataProvider metadata, Source source) {
        return readOnlyPlan(source.properties(), source.alias(), source.sourceSchema());
    }

    default void validateStoredPlan(Source source, String plan) {}

    default String previewTable(String alias, String sourceSchema, String schema, String table) {
        return tablePath(alias, sourceSchema, schema, table).stream()
                .map(CatalogPlanDialect::quote)
                .collect(Collectors.joining("."));
    }

    default List<String> tablePath(String alias, String sourceSchema, String schema, String table) {
        return List.of(alias, schema, table);
    }

    static String quote(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }
}
