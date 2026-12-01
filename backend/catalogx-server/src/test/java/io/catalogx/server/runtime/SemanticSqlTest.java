package io.catalogx.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.core.DomainException;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

class SemanticSqlTest {
    @Test
    void translatesMetricSynonymAndDimensionUsingDeclaredPhysicalColumns() {
        var plan = SemanticSql.compile(model("SUM(orders.revenue)", "amount"), " 营收？ ", "region");
        assertEquals("sales", plan.source().schema());
        assertEquals(
                "SELECT \"region\" AS dimension_value, SUM(\"amount\") AS \"total_revenue\" FROM"
                        + " \"orders\" GROUP BY \"region\" ORDER BY \"region\" LIMIT 100",
                plan.sql("\"orders\""));
    }

    @Test
    void rejectsQuestionsWithUnrecognizedFiltersAndNonDimensions() {
        assertThrows(
                DomainException.class,
                () -> SemanticSql.compile(model("SUM(orders.revenue)", "amount"), "上个月营收", ""));
        assertThrows(
                DomainException.class,
                () -> SemanticSql.compile(model("SUM(orders.revenue)", "amount"), "营收", "revenue"));
    }

    @Test
    void rejectsExpressionsOutsideTheAllowedAggregateGrammar() {
        assertThrows(
                DomainException.class,
                () -> SemanticSql.compile(model("SUM(orders.revenue + 1)", "amount"), "营收", ""));
        assertThrows(
                DomainException.class,
                () -> SemanticSql.compile(model("SUM(orders.revenue)", "amount * 2"), "营收", ""));
    }

    @Test
    void advertisesOnlyDimensionsAndMetricsThatTheActiveProfileCanExecute() {
        var model = model("SUM(orders.revenue)", "amount");
        assertTrue(SemanticSql.agentOptions(model, "other", "").isEmpty());
        assertTrue(SemanticSql.agentOptions(model, "catalog", "other").isEmpty());
        assertTrue(
                SemanticSql.agentOptions(model("SUM(orders.revenue + 1)", "amount"), "catalog", "")
                        .isEmpty());
        assertEquals(
                List.of(
                        new SemanticSql.AgentMetric(
                                "total_revenue", List.of("营收"), List.of("region"))),
                SemanticSql.agentOptions(model, "catalog", "sales"));
    }

    @Test
    void recognizesRegisteredNamesAndSynonymsWithoutMatchingPartialAsciiIdentifiers() {
        var option = new SemanticSql.AgentMetric("revenue", List.of("营收"), List.of("region"));
        assertTrue(option.mentionedIn("总营收是多少？"));
        assertTrue(option.mentionedIn("Show REVENUE."));
        assertFalse(option.mentionedIn("Show nonrevenue by region"));
        assertFalse(option.mentionedIn("按地区拆开看"));
    }

    @Test
    void compilesDistinctCountRatioAgainstOneDenominatorScope() {
        var ratio =
                new SemanticAnalysis.Ratio(
                        new SemanticAnalysis.Filter("region_code", "EQ", "201202"),
                        new SemanticAnalysis.Filter("revenue", "GT", "528.30"));
        var compiled =
                SemanticSql.compile(
                        model("COUNT(DISTINCT orders.revenue)", "amount"), "营收", "", ratio);
        assertEquals("COUNT(DISTINCT \"amount\")", compiled.aggregate());
        assertEquals("\"region_code\" = 201202", compiled.scope());
        assertEquals("\"amount\" > 528.3", compiled.subset());
        assertEquals(
                "WITH counts AS (SELECT COUNT(DISTINCT \"amount\") FILTER (WHERE \"amount\" >"
                    + " 528.3) AS numerator, COUNT(DISTINCT \"amount\") AS denominator FROM"
                    + " \"orders\" WHERE \"region_code\" = 201202) SELECT numerator, denominator,"
                    + " ROUND(numerator * 100.0 / NULLIF(denominator, 0), 2) AS percentage FROM"
                    + " counts",
                compiled.sql("\"orders\""));
        assertThrows(
                DomainException.class,
                () -> SemanticSql.compile(model("SUM(orders.revenue)", "amount"), "营收", "", ratio));
        assertThrows(
                DomainException.class,
                () ->
                        SemanticSql.compile(
                                model("COUNT(orders.revenue)", "amount"), "营收", "region", ratio));
        assertThrows(
                DomainException.class,
                () ->
                        SemanticSql.compile(
                                model("COUNT(orders.revenue)", "amount"),
                                "营收",
                                "",
                                new SemanticAnalysis.Ratio(
                                        new SemanticAnalysis.Filter(
                                                "region_code", "EQ", "201202.5"),
                                        ratio.subset())));
        assertThrows(
                DomainException.class,
                () ->
                        SemanticSql.compile(
                                model("COUNT(orders.revenue)", "amount"),
                                "营收",
                                "",
                                new SemanticAnalysis.Ratio(
                                        ratio.scope(),
                                        new SemanticAnalysis.Filter("region", "EQ", "1"))));
    }

    @Test
    void modelFingerprintTracksSemanticChangesIndependentlyOfMapKeyOrder() {
        var first = new java.util.LinkedHashMap<String, Object>();
        first.put("name", "count");
        first.put("definition", "active customers");
        var second = new java.util.LinkedHashMap<>(first.reversed());
        String hash = SemanticAnalysis.definitionHash(Map.of("definition", first));
        assertEquals(hash, SemanticAnalysis.definitionHash(Map.of("definition", second)));
        second.put("definition", "all customers");
        assertNotEquals(hash, SemanticAnalysis.definitionHash(Map.of("definition", second)));
    }

    private static Map<String, Object> model(String aggregate, String column) {
        return Map.of(
                "name",
                "commerce",
                "definition",
                Map.of(
                        "datasets",
                                List.of(
                                        Map.of(
                                                "name",
                                                "orders",
                                                "source",
                                                Map.of(
                                                        "namespace",
                                                        List.of("catalog", "sales"),
                                                        "name",
                                                        "orders"),
                                                "fields",
                                                List.of(
                                                        Map.of(
                                                                "name",
                                                                "revenue",
                                                                "datatype",
                                                                "Decimal",
                                                                "expression",
                                                                expression(column)),
                                                        Map.of(
                                                                "name", "region_code",
                                                                "datatype", "Integer",
                                                                "expression",
                                                                        expression("region_code")),
                                                        Map.of(
                                                                "name",
                                                                "region",
                                                                "expression",
                                                                expression("region"),
                                                                "dimension",
                                                                Map.of())))),
                        "metrics",
                                List.of(
                                        Map.of(
                                                "name",
                                                "total_revenue",
                                                "description",
                                                "订单金额合计",
                                                "aiContext",
                                                Map.of("synonyms", List.of("营收")),
                                                "expression",
                                                expression(aggregate)))));
    }

    private static Map<String, Object> expression(String sql) {
        return Map.of("dialects", List.of(Map.of("dialect", "ANSI_SQL", "expression", sql)));
    }
}
