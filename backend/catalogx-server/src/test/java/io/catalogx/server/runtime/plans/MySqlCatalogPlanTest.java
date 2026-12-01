package io.catalogx.server.runtime.plans;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.core.DomainException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.Map;

class MySqlCatalogPlanTest {
    private final MySqlCatalogPlan dialect = new MySqlCatalogPlan(" db, replica ", false);

    private Map<String, Object> properties(String url) {
        return Map.of(
                "jdbc-url",
                url,
                "jdbc-user",
                "reader",
                "jdbc-driver",
                "com.mysql.cj.jdbc.Driver",
                "jdbc-password",
                "must-not-enter-plan");
    }

    @Test
    void generatesDatabaseScopedReadOnlyPlanWithoutPassword() {
        String plan =
                dialect.readOnlyPlan(
                        properties("jdbc:mysql://db:3307/sales?sslMode=REQUIRED"),
                        "mysql_lake",
                        "sales");
        assertEquals(
                "ATTACH 'host=db port=3307 database=sales user=reader ssl_mode=required' AS"
                        + " \"mysql_lake\" (TYPE mysql, READ_ONLY)",
                plan);
        assertFalse(plan.contains("must-not-enter-plan"));
        assertEquals("jdbc-mysql", dialect.provider());
        assertTrue(
                dialect.readOnlyPlan(properties("jdbc:mysql://db/"), "m", "sales")
                        .contains("port=3306 database=sales"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "jdbc:mysql://other/sales",
                "jdbc:mysql://user:secret@db/sales",
                "jdbc:mysql://db:0/sales",
                "jdbc:mysql://db:65536/sales",
                "jdbc:mysql://db/sales#part",
                "jdbc:mysql://db/other",
                "jdbc:mysql://db/sales%27",
                "jdbc:mysql://db/sales?password=secret",
                "jdbc:mysql://db/sales?sslMode=REQUIRED&host=other",
                "jdbc:mysql://db/sales?sslMode=REQUIRED&sslCa=/tmp/cert",
                "jdbc:postgresql://db/sales"
            })
    void rejectsUntrustedOrAmbiguousSource(String url) {
        var error =
                assertThrows(
                        DomainException.class,
                        () -> dialect.readOnlyPlan(properties(url), "m", "sales"));
        assertEquals(400, error.status());
        assertFalse(error.getMessage().contains("secret"));
    }

    @Test
    void requiresExplicitDatabaseAndAllowsOnlyKnownDriverAndSafeIdentifiers() {
        assertThrows(
                DomainException.class,
                () -> dialect.readOnlyPlan(properties("jdbc:mysql://db"), "m"));
        assertThrows(
                DomainException.class,
                () -> dialect.readOnlyPlan(properties("jdbc:mysql://db"), "m", ""));
        assertThrows(
                DomainException.class,
                () -> dialect.readOnlyPlan(properties("jdbc:mysql://db"), "m", "sales password=x"));
        assertThrows(
                DomainException.class,
                () -> dialect.readOnlyPlan(properties("jdbc:mysql://db"), "x'; SELECT 1", "sales"));
        var changed = new HashMap<>(properties("jdbc:mysql://db"));
        changed.put("jdbc-driver", "other.Driver");
        assertThrows(DomainException.class, () -> dialect.readOnlyPlan(changed, "m", "sales"));
        changed.put("jdbc-driver", "com.mysql.jdbc.Driver");
        assertTrue(dialect.readOnlyPlan(changed, "m", "sales").contains("READ_ONLY"));
        changed.put("jdbc-user", "reader password=x");
        assertThrows(DomainException.class, () -> dialect.readOnlyPlan(changed, "m", "sales"));
    }

    @Test
    void enforcesTlsIdentityVerificationInStrictDeployment() {
        var strict = new MySqlCatalogPlan("db", true);
        for (String mode :
                new String[] {"", "?sslMode=PREFERRED", "?sslMode=REQUIRED", "?sslMode=VERIFY_CA"})
            assertThrows(
                    DomainException.class,
                    () ->
                            strict.readOnlyPlan(
                                    properties("jdbc:mysql://db/sales" + mode), "m", "sales"));
        assertTrue(
                strict.readOnlyPlan(
                                properties("jdbc:mysql://db/sales?sslMode=VERIFY_IDENTITY"),
                                "m",
                                "sales")
                        .contains("ssl_mode=verify_identity"));
    }

    @Test
    void previewCannotEscapeTheConfiguredDatabaseAndQuotesTableNames() {
        assertEquals(
                "\"m\".\"order\"\"table\"",
                dialect.previewTable("m", "sales", "sales", "order\"table"));
        assertThrows(
                DomainException.class, () -> dialect.previewTable("m", "sales", "other", "orders"));
    }
}
