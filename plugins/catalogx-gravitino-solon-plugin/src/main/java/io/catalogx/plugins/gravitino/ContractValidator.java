package io.catalogx.plugins.gravitino;

import io.catalogx.spi.ProviderCallException;

import java.util.*;

/**
 * Basic structural validation from the pinned upstream contract; Gravitino remains authoritative.
 */
final class ContractValidator {
    private ContractValidator() {}

    /** The console sends int64 fields as decimal strings to avoid JavaScript integer rounding. */
    static Object normalize(Map<String, Object> schema, Object value) {
        return normalize(schema, value, 0);
    }

    private static Object normalize(Map<String, Object> schema, Object value, int depth) {
        if (depth > 24) throw invalid("内容", "嵌套层级过深");
        if (value == null) return null;
        for (String union : List.of("oneOf", "anyOf"))
            if (schema.get(union) instanceof List<?> branches) {
                for (Object branch : branches) {
                    try {
                        var normalized = normalize(map(branch), value, depth + 1);
                        validate(map(branch), normalized);
                        return normalized;
                    } catch (ProviderCallException ignored) {
                    }
                }
            }
        if ("integer".equals(schema.get("type"))
                && "int64".equals(schema.get("format"))
                && value instanceof String text) {
            if (!text.matches("-?[0-9]{1,19}")) throw invalid("内容", "须为 64 位整数");
            try {
                return Long.valueOf(text);
            } catch (NumberFormatException error) {
                throw invalid("内容", "超出 64 位整数范围");
            }
        }
        if (value instanceof Map<?, ?> object) {
            Map<String, Object> properties = map(schema.get("properties"));
            Map<String, Object> normalized = new LinkedHashMap<>();
            object.forEach(
                    (key, child) ->
                            normalized.put(
                                    key.toString(),
                                    normalize(
                                            map(
                                                    properties.containsKey(key)
                                                            ? properties.get(key)
                                                            : schema.get("additionalProperties")),
                                            child,
                                            depth + 1)));
            return normalized;
        }
        if (value instanceof List<?> items)
            return items.stream()
                    .map(child -> normalize(map(schema.get("items")), child, depth + 1))
                    .toList();
        return value;
    }

    static void validate(Map<String, Object> schema, Object value) {
        validate(schema, value, "内容", 0);
    }

    private static void validate(Map<String, Object> schema, Object value, String path, int depth) {
        if (depth > 24) throw invalid(path, "嵌套层级过深");
        if (value == null) {
            if (Boolean.TRUE.equals(schema.get("nullable")) || schema.isEmpty()) return;
            throw invalid(path, "不能为空");
        }
        for (String union : List.of("oneOf", "anyOf")) {
            if (schema.get(union) instanceof List<?> branches) {
                boolean accepted = false;
                for (Object branch : branches) {
                    try {
                        validate(map(branch), value, path, depth + 1);
                        accepted = true;
                        break;
                    } catch (ProviderCallException ignored) {
                    }
                }
                if (!accepted) throw invalid(path, "不符合可选配置类型");
            }
        }
        String type =
                Objects.toString(
                        schema.get("type"), schema.containsKey("properties") ? "object" : "");
        switch (type) {
            case "object" -> {
                if (!(value instanceof Map<?, ?> object)) throw invalid(path, "须为对象");
                Map<String, Object> properties = map(schema.get("properties"));
                if (schema.get("required") instanceof List<?> required)
                    for (Object key : required)
                        if (!object.containsKey(key) || object.get(key) == null)
                            throw invalid(path + "." + key, "为必填项");
                for (var entry : object.entrySet()) {
                    Object child = properties.get(entry.getKey());
                    if (child != null)
                        validate(
                                map(child),
                                entry.getValue(),
                                path + "." + entry.getKey(),
                                depth + 1);
                    else if (Boolean.FALSE.equals(schema.get("additionalProperties")))
                        throw invalid(path, "包含未定义字段");
                    else if (schema.get("additionalProperties") instanceof Map<?, ?> extra)
                        validate(
                                map(extra),
                                entry.getValue(),
                                path + "." + entry.getKey(),
                                depth + 1);
                }
            }
            case "array" -> {
                if (!(value instanceof List<?> items)) throw invalid(path, "须为列表");
                if (items.size() < number(schema, "minItems", 0)
                        || items.size() > number(schema, "maxItems", 1000))
                    throw invalid(path, "列表长度无效");
                for (Object item : items)
                    validate(map(schema.get("items")), item, path + "[]", depth + 1);
            }
            case "string" -> {
                if (!(value instanceof String text)) throw invalid(path, "须为文本");
                if (text.length() < number(schema, "minLength", 0)
                        || text.length() > number(schema, "maxLength", 32768))
                    throw invalid(path, "文本长度无效");
                if (schema.get("pattern") instanceof String pattern
                        && !java.util.regex.Pattern.compile(pattern).matcher(text).find())
                    throw invalid(path, "文本格式无效");
            }
            case "integer", "number" -> {
                if (!(value instanceof Number n) || !Double.isFinite(n.doubleValue()))
                    throw invalid(path, "须为有效数字");
                if ("int64".equals(schema.get("format"))) {
                    try {
                        new java.math.BigDecimal(n.toString()).longValueExact();
                    } catch (ArithmeticException | NumberFormatException error) {
                        throw invalid(path, "须在 64 位整数范围内");
                    }
                }
                if (type.equals("integer") && n.doubleValue() != Math.rint(n.doubleValue()))
                    throw invalid(path, "须为整数");
                if (n.doubleValue() < number(schema, "minimum", -Double.MAX_VALUE)
                        || n.doubleValue() > number(schema, "maximum", Double.MAX_VALUE))
                    throw invalid(path, "数字范围无效");
            }
            case "boolean" -> {
                if (!(value instanceof Boolean)) throw invalid(path, "须为布尔值");
            }
            default -> {}
        }
        if (schema.get("enum") instanceof List<?> allowed && !allowed.contains(value))
            throw invalid(path, "不在可选范围内");
    }

    private static double number(Map<String, Object> schema, String key, double fallback) {
        return schema.get(key) instanceof Number n ? n.doubleValue() : fallback;
    }

    private static Map<String, Object> map(Object value) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (value instanceof Map<?, ?> entries)
            entries.forEach((key, child) -> result.put(key.toString(), child));
        return result;
    }

    private static ProviderCallException invalid(String path, String detail) {
        return new ProviderCallException(400, false, path + detail);
    }
}
