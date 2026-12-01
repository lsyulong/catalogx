package io.catalogx.server.runtime.plans;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.core.DomainException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.*;

class PostgreSqlCatalogPlanTest {
    private final PostgreSqlCatalogPlan dialect = new PostgreSqlCatalogPlan(" db, replica ", false);

    private Map<String, Object> properties(String url) {
        return Map.of(
                "jdbc-url",
                url,
                "jdbc-user",
                "reader",
                "jdbc-driver",
                "org.postgresql.Driver",
                "jdbc-password",
                "never-embed-this-secret");
    }

    @Test
    void buildsReadOnlyPlanWithoutExposingCredential() {
        String plan =
                dialect.readOnlyPlan(properties("jdbc:postgresql://db:5433/warehouse"), "pg_lake");
        String expected =
                "ATTACH 'host=db port=5433 dbname=warehouse user=reader'"
                        + " AS \"pg_lake\" (TYPE postgres, READ_ONLY)";
        assertEquals(expected, plan);
        assertFalse(plan.contains("never-embed-this-secret"));
        assertEquals("jdbc-postgresql", dialect.provider());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "jdbc:postgresql://other/warehouse",
                "jdbc:postgresql://reader:secret@db/warehouse",
                "jdbc:postgresql://db/warehouse#fragment",
                "jdbc:postgresql://db:65536/warehouse",
                "jdbc:postgresql://db/warehouse?password=secret",
                "jdbc:postgresql://db/warehouse?sslmode=require&host=other",
                "jdbc:postgresql://db",
                "jdbc:postgresql://db/",
                "jdbc:postgresql://db/warehouse%27",
                "jdbc:mysql://db/warehouse"
            })
    void rejectsUnsafeOrMalformedSourceUrls(String url) {
        var error =
                assertThrows(
                        DomainException.class,
                        () -> dialect.readOnlyPlan(properties(url), "pg_lake"));
        assertEquals(400, error.status());
        assertFalse(error.getMessage().contains("never-embed-this-secret"));
    }

    @Test
    void enforcesConfiguredTlsAndDefaultPort() {
        var strict = new PostgreSqlCatalogPlan("db", true);
        assertThrows(
                DomainException.class,
                () -> strict.readOnlyPlan(properties("jdbc:postgresql://db/warehouse"), "pg_lake"));
        assertThrows(
                DomainException.class,
                () ->
                        strict.readOnlyPlan(
                                properties("jdbc:postgresql://db/warehouse?sslmode=require"),
                                "pg_lake"));
        assertTrue(
                strict.readOnlyPlan(
                                properties("jdbc:postgresql://db/warehouse?sslmode=verify-full"),
                                "pg_lake")
                        .contains("port=5432 dbname=warehouse user=reader sslmode=verify-full"));
    }

    @Test
    void rejectsUnsupportedDriverAndSqlFragmentsInIdentifiers() {
        Map<String, Object> wrongDriver =
                new HashMap<>(properties("jdbc:postgresql://db/warehouse"));
        wrongDriver.put("jdbc-driver", "other.Driver");
        assertThrows(DomainException.class, () -> dialect.readOnlyPlan(wrongDriver, "pg_lake"));
        assertThrows(
                DomainException.class,
                () ->
                        dialect.readOnlyPlan(
                                properties("jdbc:postgresql://db/warehouse"), "x'; SELECT 1"));
        wrongDriver.put("jdbc-driver", "org.postgresql.Driver");
        wrongDriver.put("jdbc-user", "reader password=secret");
        assertThrows(DomainException.class, () -> dialect.readOnlyPlan(wrongDriver, "pg_lake"));
    }
}
