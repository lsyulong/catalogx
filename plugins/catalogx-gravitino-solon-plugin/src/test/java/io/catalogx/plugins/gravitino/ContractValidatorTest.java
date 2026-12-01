package io.catalogx.plugins.gravitino;

import static org.junit.jupiter.api.Assertions.*;

import io.catalogx.spi.ProviderCallException;

import org.junit.jupiter.api.Test;

import java.util.*;

class ContractValidatorTest {
    @Test
    void nestedInt64StringsAreEncodedAsExactNumbersAndOverflowIsRejected() {
        Map<String, Object> integer = Map.of("type", "integer", "format", "int64");
        Map<String, Object> schema =
                Map.of(
                        "type",
                        "object",
                        "properties",
                        Map.of(
                                "versions",
                                Map.of("type", "array", "items", integer),
                                "comment",
                                Map.of("type", "string")));
        Object normalized =
                ContractValidator.normalize(
                        schema,
                        Map.of("versions", List.of("9223372036854775807"), "comment", "00042"));
        ContractValidator.validate(schema, normalized);
        assertEquals(Map.of("versions", List.of(Long.MAX_VALUE), "comment", "00042"), normalized);
        assertThrows(
                ProviderCallException.class,
                () -> ContractValidator.normalize(integer, "9223372036854775808"));
        assertThrows(
                ProviderCallException.class, () -> ContractValidator.normalize(integer, "12.5"));
    }
}
