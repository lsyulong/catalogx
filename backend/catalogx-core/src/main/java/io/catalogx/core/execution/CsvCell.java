package io.catalogx.core.execution;

public final class CsvCell {
    private CsvCell() {}

    public static String quote(String raw) {
        String text = raw == null ? "" : raw;
        String start = text.stripLeading();
        if (!start.isEmpty()
                && ("=+-@".indexOf(start.charAt(0)) >= 0
                        || text.charAt(0) == '\t'
                        || text.charAt(0) == '\r')) text = "'" + text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
