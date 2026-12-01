package io.catalogx.server.operations;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;
import org.noear.solon.core.Props;

class OperationsPolicyTest {
    @Test
    void productionRejectsMissingKeyAndUnsecuredDatabaseBeforeBeanLoading() {
        var checks = new ProductionChecks();
        var p = new Props();
        p.setProperty("catalogx.environment", "production");
        p.setProperty("catalogx.publicUrl", "https://catalogx.example.test");
        assertThrows(IllegalArgumentException.class, () -> checks.validate(p));
        p.setProperty(
                "catalogx.secrets.masterKey",
                java.util.Base64.getEncoder().encodeToString(new byte[32]));
        p.setProperty("catalogx.database.password", "synthetic-test-only");
        p.setProperty("catalogx.database.url", "jdbc:postgresql://db/catalogx");
        assertThrows(IllegalArgumentException.class, () -> checks.validate(p));
        p.setProperty("catalogx.database.url", "jdbc:postgresql://db/catalogx?sslmode=verify-full");
        assertDoesNotThrow(() -> checks.validate(p));
        p.setProperty("catalogx.oidc.allowLoopbackHttp", "true");
        assertThrows(IllegalArgumentException.class, () -> checks.validate(p));
    }

    @Test
    void metricLabelsRemainBoundedAndNeverIncludeUserUrlsOrSql() {
        var metrics = new RuntimeMetrics();
        for (int i = 0; i < 1000; i++)
            metrics.request(
                    "/api/v1/assets/secret-" + i + "?sql=SELECT+private",
                    "CUSTOM-" + i,
                    503,
                    1000000);
        var text = metrics.prometheus();
        assertFalse(text.contains("secret"));
        assertFalse(text.contains("private"));
        assertFalse(text.contains("CUSTOM-"));
        assertTrue(text.contains("status_family=\"5xx\"} 1000"));
        assertThrows(IllegalArgumentException.class, () -> metrics.work("QUERY", "arbitrary"));
    }
}
