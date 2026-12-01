package io.catalogx.server.runtime;

import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;
import io.catalogx.server.runtime.plans.CatalogPlanDialect;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

final class SemanticSql {
    private static final String IDENTIFIER = "[A-Za-z_][A-Za-z0-9_]{0,127}";
    private static final Pattern FIELD = Pattern.compile(IDENTIFIER);
    private static final Pattern METRIC =
            Pattern.compile(
                    "(SUM|COUNT|AVG|MIN|MAX)\\s*\\(\\s*("
                            + IDENTIFIER
                            + ")\\.("
                            + IDENTIFIER
                            + ")\\s*\\)",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern COUNT =
            Pattern.compile("COUNT\\s*\\(\\s*\\*\\s*\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern DISTINCT_COUNT =
            Pattern.compile(
                    "COUNT\\s*\\(\\s*DISTINCT\\s+("
                            + IDENTIFIER
                            + ")\\.("
                            + IDENTIFIER
                            + ")\\s*\\)",
                    Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMERIC = Pattern.compile("-?[0-9]{1,18}(?:\\.[0-9]{1,10})?");

    private SemanticSql() {}

    record SemanticMetric(String name, String description, List<String> synonyms) {}

    record AgentMetric(String metric, List<String> synonyms, List<String> dimensions) {
        boolean mentionedIn(String question) {
            return Stream.concat(Stream.of(metric), synonyms.stream())
                    .anyMatch(
                            name ->
                                    Pattern.compile(
                                                    "(?<![a-z0-9_])"
                                                            + Pattern.quote(name)
                                                            + "(?![a-z0-9_])",
                                                    Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE)
                                            .matcher(question)
                                            .find());
        }
    }

    record SemanticDataset(String name, String source, List<String> dimensions) {}

    record RatioOption(String metric, List<String> fields) {}

    record Relationship(
            String name,
            String from,
            String to,
            List<String> fromColumns,
            List<String> toColumns) {}

    record Model(
            String name,
            String description,
            List<SemanticDataset> datasets,
            List<SemanticMetric> metrics,
            List<Relationship> relationships,
            boolean agentEnabled,
            List<RatioOption> ratioOptions) {}

    record Source(String catalog, String schema, String table) {
        String qualified(String metalake) {
            return metalake + "." + catalog + "." + schema + "." + table;
        }
    }

    record Compiled(
            String metric,
            String description,
            Source source,
            String aggregate,
            String dimension,
            String scope,
            String subset) {
        String sql(String table) {
            if (!subset.isEmpty()) {
                return "WITH counts AS (SELECT "
                        + aggregate
                        + " FILTER (WHERE "
                        + subset
                        + ") AS numerator, "
                        + aggregate
                        + " AS denominator FROM "
                        + table
                        + " WHERE "
                        + scope
                        + ") SELECT numerator, denominator, ROUND(numerator * 100.0 /"
                        + " NULLIF(denominator, 0), 2) AS percentage FROM counts";
            }
            String value = aggregate + " AS " + CatalogPlanDialect.quote(metric);
            if (dimension.isEmpty()) return "SELECT " + value + " FROM " + table;
            String column = CatalogPlanDialect.quote(dimension);
            return "SELECT "
                    + column
                    + " AS dimension_value, "
                    + value
                    + " FROM "
                    + table
                    + " GROUP BY "
                    + column
                    + " ORDER BY "
                    + column
                    + " LIMIT 100";
        }
    }

    static Model summarize(Map<?, ?> model, boolean agentEnabled, String catalog, String schema) {
        var definition = object(model.get("definition"));
        return new Model(
                text(model.get("name")),
                text(model.get("comment")),
                objects(definition.get("datasets")).stream()
                        .map(
                                dataset -> {
                                    var source = source(dataset);
                                    return new SemanticDataset(
                                            text(dataset.get("name")),
                                            source.catalog()
                                                    + "."
                                                    + source.schema()
                                                    + "."
                                                    + source.table(),
                                            objects(dataset.get("fields")).stream()
                                                    .filter(field -> field.get("dimension") != null)
                                                    .map(field -> text(field.get("name")))
                                                    .toList());
                                })
                        .toList(),
                objects(definition.get("metrics")).stream().map(SemanticSql::metric).toList(),
                objects(definition.get("relationships")).stream()
                        .map(
                                r ->
                                        new Relationship(
                                                text(r.get("name")),
                                                text(r.get("from")),
                                                text(r.get("to")),
                                                strings(r.get("fromColumns")),
                                                strings(r.get("toColumns"))))
                        .toList(),
                agentEnabled,
                ratioOptions(definition, catalog, schema));
    }

    static Compiled compile(Map<?, ?> model, String question, String dimension) {
        return compile(model, question, dimension, null);
    }

    static Compiled compile(
            Map<?, ?> model, String question, String dimension, SemanticAnalysis.Ratio ratio) {
        var definition = object(model.get("definition"));
        var measures = objects(definition.get("metrics"));
        String normalized = normalize(question);
        var matches =
                measures.stream().filter(value -> question.equals(value.get("name"))).toList();
        if (matches.isEmpty())
            matches =
                    measures.stream()
                            .filter(
                                    value -> {
                                        var m = metric(value);
                                        return normalize(m.name()).equals(normalized)
                                                || m.synonyms().stream()
                                                        .anyMatch(
                                                                synonym ->
                                                                        normalize(synonym)
                                                                                .equals(
                                                                                        normalized));
                                    })
                            .toList();
        if (matches.size() != 1)
            throw DomainException.invalid(
                    matches.isEmpty() ? "请选择已有指标，或输入模型中定义的指标名称或同义词" : "问题匹配多个指标，请直接选择指标");
        var measure = resolve(definition, matches.getFirst());
        String column = "";
        if (!dimension.isBlank()) {
            var field = named(measure.fields(), dimension, "所选维度不属于该指标的数据集");
            if (field.get("dimension") == null) throw DomainException.invalid("所选字段未声明为维度");
            column = columnName(field);
        }
        if (ratio != null && (!column.isEmpty() || !measure.aggregate().startsWith("COUNT(")))
            throw DomainException.invalid("占比只支持同一数据集的计数指标，请清除分组维度");
        return new Compiled(
                Checks.text(measure.metric().name(), "指标名称", 255),
                measure.metric().description(),
                measure.source(),
                measure.aggregate(),
                column,
                ratio == null ? "" : predicate(measure, ratio.scope()),
                ratio == null ? "" : predicate(measure, ratio.subset()));
    }

    private static List<RatioOption> ratioOptions(
            Map<?, ?> definition, String catalog, String schema) {
        List<RatioOption> options = new ArrayList<>();
        var measures = objects(definition.get("metrics"));
        for (var item : measures) {
            String name = text(item.get("name"));
            if (name.isBlank() || name.length() > 200) continue;
            Measure measure;
            try {
                measure = resolve(definition, item);
            } catch (DomainException error) {
                continue;
            }
            if (!measure.aggregate().startsWith("COUNT(")
                    || !catalog.equals(measure.source().catalog())
                    || !schema.isEmpty() && !schema.equals(measure.source().schema())) continue;
            var fields =
                    measure.fields().stream()
                            .filter(SemanticSql::numericFilter)
                            .map(field -> text(field.get("name")))
                            .distinct()
                            .toList();
            if (!fields.isEmpty()) options.add(new RatioOption(name, fields));
        }
        return options;
    }

    private static boolean numericFilter(Map<?, ?> field) {
        String name = text(field.get("name"));
        String type = text(field.get("datatype"));
        if (name.isBlank() || name.length() > 128 || !Set.of("Integer", "Decimal").contains(type))
            return false;
        try {
            columnName(field);
            return true;
        } catch (DomainException error) {
            return false;
        }
    }

    private static String predicate(Measure measure, SemanticAnalysis.Filter filter) {
        if (filter == null) throw DomainException.invalid("请明确分母范围与分子附加条件");
        var field =
                named(measure.fields(), Checks.text(filter.field(), "筛选字段", 128), "筛选字段不属于该指标的数据集");
        if (!numericFilter(field)) throw DomainException.invalid("筛选字段必须是直接引用物理列的整数或小数");
        final var operator =
                switch (Checks.text(filter.operator(), "筛选运算符", 2)) {
                    case "EQ" -> " = ";
                    case "GT" -> " > ";
                    default -> throw DomainException.invalid("筛选运算符只支持等于或大于");
                };
        String raw = Checks.text(filter.value(), "筛选值", 32);
        if (!NUMERIC.matcher(raw).matches()
                || ("Integer".equals(field.get("datatype")) && raw.contains(".")))
            throw DomainException.invalid("筛选值必须是与字段类型匹配的数字");
        String value = new BigDecimal(raw).stripTrailingZeros().toPlainString();
        return physicalColumn(field) + operator + value;
    }

    static List<AgentMetric> agentOptions(Map<?, ?> model, String catalog, String schema) {
        var definition = object(model.get("definition"));
        var measures = objects(definition.get("metrics"));
        if (measures.size() > 32) throw DomainException.invalid("此模型指标过多，请使用按指标查询");
        List<AgentMetric> options = new ArrayList<>();
        for (var item : measures) {
            var metric = metric(item);
            if (metric.name().isBlank()
                    || metric.name().length() > 200
                    || measures.stream().filter(v -> metric.name().equals(v.get("name"))).count()
                            != 1) continue;
            Measure measure;
            try {
                measure = resolve(definition, item);
            } catch (DomainException error) {
                continue;
            }
            if (!catalog.equals(measure.source().catalog())
                    || !schema.isEmpty() && !schema.equals(measure.source().schema())) continue;
            var dimensions =
                    measure.fields().stream()
                            .filter(SemanticSql::groupable)
                            .map(field -> text(field.get("name")))
                            .distinct()
                            .limit(33)
                            .toList();
            if (dimensions.size() > 32) throw DomainException.invalid("此指标维度过多，请使用按指标查询");
            var synonyms =
                    metric.synonyms().stream()
                            .filter(value -> !value.isBlank() && value.length() <= 120)
                            .distinct()
                            .limit(8)
                            .toList();
            options.add(new AgentMetric(metric.name(), synonyms, dimensions));
        }
        return options;
    }

    private static boolean groupable(Map<?, ?> field) {
        String name = text(field.get("name"));
        if (name.isBlank() || name.length() > 128 || field.get("dimension") == null) return false;
        try {
            columnName(field);
            return true;
        } catch (DomainException error) {
            return false;
        }
    }

    private static Measure resolve(Map<?, ?> definition, Map<?, ?> measure) {
        var datasets = objects(definition.get("datasets"));
        String expression = expression(measure);
        var match = METRIC.matcher(expression);
        Map<?, ?> dataset;
        String aggregate;
        var distinct = DISTINCT_COUNT.matcher(expression);
        if (match.matches() || distinct.matches()) {
            boolean unique = !match.matches();
            var reference = unique ? distinct : match;
            int datasetGroup = unique ? 1 : 2;
            dataset = named(datasets, reference.group(datasetGroup), "指标引用的数据集不存在");
            var field =
                    named(
                            objects(dataset.get("fields")),
                            reference.group(datasetGroup + 1),
                            "指标引用的字段不存在");
            String operation =
                    unique ? "COUNT(DISTINCT " : match.group(1).toUpperCase(Locale.ROOT) + "(";
            aggregate = operation + physicalColumn(field) + ")";
        } else if (COUNT.matcher(expression).matches() && datasets.size() == 1) {
            dataset = datasets.getFirst();
            aggregate = "COUNT(*)";
        } else {
            throw DomainException.invalid("此指标还不能自动生成 SQL，请使用单数据集的简单聚合表达式");
        }
        return new Measure(
                metric(measure), source(dataset), aggregate, objects(dataset.get("fields")));
    }

    private record Measure(
            SemanticMetric metric, Source source, String aggregate, List<Map<?, ?>> fields) {}

    private static String normalize(String value) {
        return value.strip().replaceFirst("[？?。]+$", "").strip().toLowerCase(Locale.ROOT);
    }

    private static SemanticMetric metric(Map<?, ?> value) {
        var context = object(value.get("aiContext"));
        return new SemanticMetric(
                text(value.get("name")),
                text(value.get("description")),
                strings(context.get("synonyms")));
    }

    private static Source source(Map<?, ?> dataset) {
        var source = object(dataset.get("source"));
        List<String> namespace = strings(source.get("namespace"));
        String table = text(source.get("name"));
        if (namespace.size() != 2
                || namespace.stream().anyMatch(String::isBlank)
                || table.isBlank()) throw DomainException.invalid("模型数据集来源格式无效");
        return new Source(namespace.get(0), namespace.get(1), table);
    }

    private static String physicalColumn(Map<?, ?> field) {
        return CatalogPlanDialect.quote(columnName(field));
    }

    private static String columnName(Map<?, ?> field) {
        String column = expression(field);
        if (!FIELD.matcher(column).matches()) throw DomainException.invalid("聚合字段必须直接引用物理列");
        return column;
    }

    private static String expression(Map<?, ?> entity) {
        return objects(object(entity.get("expression")).get("dialects")).stream()
                .filter(dialect -> "ANSI_SQL".equals(dialect.get("dialect")))
                .map(dialect -> text(dialect.get("expression")).strip())
                .findFirst()
                .orElseThrow(() -> DomainException.invalid("未找到受支持的 ANSI_SQL 表达式"));
    }

    private static Map<?, ?> named(List<Map<?, ?>> entries, String name, String error) {
        return entries.stream()
                .filter(e -> name.equals(e.get("name")))
                .findFirst()
                .orElseThrow(() -> DomainException.invalid(error));
    }

    static Map<?, ?> object(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }

    static List<Map<?, ?>> objects(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<Map<?, ?>> result = new ArrayList<>();
        for (Object entry : list) if (entry instanceof Map<?, ?> map) result.add(map);
        return result;
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        return list.stream().filter(String.class::isInstance).map(String.class::cast).toList();
    }

    static String text(Object value) {
        return value instanceof String string ? string : "";
    }
}
