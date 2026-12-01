package io.catalogx.spi;

import java.util.List;

public final class LanceSearch {
    private LanceSearch() {}

    public static final int MAX_DIMENSION = 2048;
    public static final int MAX_HITS = 20;
    public static final int MAX_REQUEST_BYTES = 65536;
    public static final int MAX_REPLY_BYTES = 65536;

    public record Input(String column, String label, List<Float> vector, int limit) {
        public Input {
            if (!fieldName(column)
                    || !fieldName(label)
                    || vector == null
                    || vector.isEmpty()
                    || vector.size() > MAX_DIMENSION
                    || vector.stream().anyMatch(value -> value == null || !Float.isFinite(value))
                    || limit < 1
                    || limit > MAX_HITS)
                throw new IllegalArgumentException("Invalid Lance vector search input");
            vector = List.copyOf(vector);
        }

        @Override
        public String toString() {
            return "Input[vector=REDACTED]";
        }
    }

    public static boolean fieldName(String value) {
        return value != null
                && !value.equals("_distance")
                && value.matches("[\\p{L}_][\\p{L}\\p{N}_]{0,127}");
    }

    public record WorkerRequest(String location, Input input) {
        @Override
        public String toString() {
            return "WorkerRequest[payload=REDACTED]";
        }
    }

    public record VectorField(String name, int dimension) {}

    public record Describe(List<VectorField> vectors, List<String> labels) {}

    public record Hit(String label, double distance) {}

    public record Result(List<Hit> hits) {}
}
