package io.catalogx.plugins.swanlake;

import io.catalogx.spi.QueryCancellation;

import java.time.Duration;

/**
 * Deployment-time SQL readiness probe; cold DuckDB extension loading is outside interactive
 * budgets.
 */
public final class SwanLakeWarmup {
    private SwanLakeWarmup() {}

    public static void main(String[] args) {
        if (args.length != 1)
            throw new IllegalArgumentException("Supply the configured Flight endpoint");
        try (var client = new FlightQueryClient(args[0])) {
            var result =
                    client.execute(
                            "SELECT 1 AS ready",
                            1,
                            Duration.ofSeconds(240),
                            new QueryCancellation());
            if (result.rows().size() != 1 || !"1".equals(result.rows().getFirst().getFirst()))
                throw new IllegalStateException("SQL readiness probe failed");
            System.out.println("SwanLake Flight SQL is ready.");
        }
    }
}
