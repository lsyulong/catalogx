package io.catalogx.core;

/** A safe, client-facing business failure. Internal SQL/credentials never belong in its message. */
public final class DomainException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    private final int status;
    private final String code;

    public DomainException(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public static DomainException invalid(String message) {
        return new DomainException(400, "INVALID_REQUEST", message);
    }

    public static DomainException denied() {
        return new DomainException(403, "ACCESS_DENIED", "没有执行此操作的权限");
    }

    public static DomainException missing() {
        return new DomainException(404, "NOT_FOUND", "资源不存在或不可访问");
    }

    public static DomainException conflict() {
        return new DomainException(409, "CONFLICT", "数据已被修改或名称重复，请刷新后重试");
    }
}
