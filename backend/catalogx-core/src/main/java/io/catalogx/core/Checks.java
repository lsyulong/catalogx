package io.catalogx.core;

public final class Checks {
    private Checks() {}

    public static String text(String value, String label, int max) {
        if (value == null || value.isBlank() || value.length() > max)
            throw DomainException.invalid(label + "不能为空且不能超过 " + max + " 字符");
        return value.strip();
    }

    public static String optionalText(String value, int max) {
        if (value == null) return "";
        if (value.length() > max) throw DomainException.invalid("文本内容过长");
        return value.strip();
    }

    public static String id(String value) {
        if (value == null || !value.matches("[a-zA-Z0-9_-]{1,64}"))
            throw DomainException.invalid("无效的资源标识");
        return value;
    }

    public static String username(String value) {
        String normalized = text(value, "用户名", 64).toLowerCase(java.util.Locale.ROOT);
        if (!normalized.matches("[a-z0-9][a-z0-9._-]{2,63}"))
            throw DomainException.invalid("用户名需为 3–64 位字母、数字、点、下划线或连字符");
        return normalized;
    }
}
