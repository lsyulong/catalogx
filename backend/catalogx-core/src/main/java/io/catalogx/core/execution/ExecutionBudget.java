package io.catalogx.core.execution;

/** Validated deployment budgets; never supplied directly by an untrusted query body. */
public record ExecutionBudget(
        int concurrency,
        int queue,
        int timeoutSeconds,
        int previewRows,
        long previewBytes,
        long exportRows,
        long exportBytes,
        int batchRows,
        int retentionHours,
        int diskArtifacts) {
    public ExecutionBudget {
        if (concurrency < 1
                || concurrency > 8
                || queue < 0
                || queue > 100
                || timeoutSeconds < 1
                || timeoutSeconds > 600
                || previewRows < 1
                || previewRows > 1000
                || previewBytes < 1024
                || previewBytes > 4L * 1024 * 1024
                || exportRows < 1
                || exportRows > 10_000_000
                || exportBytes < 1024
                || exportBytes > 1024L * 1024 * 1024
                || batchRows < 1
                || batchRows > 500
                || retentionHours < 1
                || retentionHours > 168
                || diskArtifacts < 1
                || diskArtifacts > 1000)
            throw new IllegalArgumentException("Invalid execution budget");
    }

    public static ExecutionBudget defaults() {
        return new ExecutionBudget(
                2, 8, 60, 1000, 1024 * 1024, 1_000_000, 128L * 1024 * 1024, 100, 24, 100);
    }
}
