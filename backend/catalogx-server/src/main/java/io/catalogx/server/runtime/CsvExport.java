package io.catalogx.server.runtime;

import io.catalogx.spi.QueryProvider;

/** RFC 4180 escaping plus spreadsheet-formula protection, including column headings. */
final class CsvExport {
    private CsvExport() {}

    static String write(QueryProvider.QueryResult result) {
        StringBuilder output = new StringBuilder("\uFEFF");
        output.append(String.join(",", result.columns().stream().map(c -> cell(c.name())).toList()))
                .append("\r\n");
        for (var row : result.rows())
            output.append(String.join(",", row.stream().map(CsvExport::cell).toList()))
                    .append("\r\n");
        return output.toString();
    }

    private static String cell(String raw) {
        return io.catalogx.core.execution.CsvCell.quote(raw);
    }
}
