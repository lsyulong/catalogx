package io.catalogx.server.runtime;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.spi.QueryProvider;

import org.junit.jupiter.api.Test;

import java.util.*;

class CsvExportTest {
    @Test
    void protectsFormulaHeadersAndCellsWithoutBreakingCsvQuoting() {
        var result =
                new QueryProvider.QueryResult(
                        List.of(
                                new QueryProvider.Column("=header", "text"),
                                new QueryProvider.Column("value", "text")),
                        List.of(List.of("  =1+1", "a,\"b\"\nc"), Arrays.asList(null, "@cmd")),
                        false);
        String csv = CsvExport.write(result);
        assertTrue(csv.startsWith("\uFEFF\"'=header\",\"value\"\r\n"));
        assertTrue(csv.contains("\"'  =1+1\",\"a,\"\"b\"\"\nc\"\r\n"));
        assertTrue(csv.endsWith("\"\",\"'@cmd\"\r\n"));
    }
}
