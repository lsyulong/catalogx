package io.catalogx.server.runtime.plans;

import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;

import java.net.URI;
import java.util.*;

public final class PostgreSqlCatalogPlan implements CatalogPlanDialect {
    private final Set<String> sourceHosts;
    private final boolean requireSourceTls;

    public PostgreSqlCatalogPlan(String sourceHosts, boolean requireSourceTls) {
        this.sourceHosts =
                Set.copyOf(
                        Arrays.stream(sourceHosts.split(","))
                                .map(String::strip)
                                .map(value -> value.toLowerCase(Locale.ROOT))
                                .filter(value -> !value.isEmpty())
                                .toList());
        this.requireSourceTls = requireSourceTls;
    }

    @Override
    public String provider() {
        return "jdbc-postgresql";
    }

    @Override
    public String readOnlyPlan(Map<?, ?> properties, String alias) {
        alias = identifier(alias, "查询别名");
        Object raw = properties.get("jdbc-url");
        if (!(raw instanceof String url) || !url.startsWith("jdbc:postgresql://"))
            throw DomainException.invalid("目录 JDBC URL 无效");
        URI uri;
        try {
            uri = URI.create(url.substring(5));
        } catch (IllegalArgumentException error) {
            throw DomainException.invalid("目录 JDBC URL 无效");
        }
        if (uri.getHost() == null
                || !sourceHosts.contains(uri.getHost().toLowerCase(Locale.ROOT))
                || uri.getUserInfo() != null
                || uri.getFragment() != null
                || uri.getPort() > 65535)
            throw DomainException.invalid("源主机不在部署白名单，或 URL 包含不支持的凭据/参数");
        String tls = "";
        if (uri.getRawQuery() != null) {
            if (!uri.getRawQuery()
                    .matches("sslmode=(disable|allow|prefer|require|verify-ca|verify-full)"))
                throw DomainException.invalid("源 URL 只允许显式 sslmode 参数；凭据与文件路径由执行环境管理");
            tls = uri.getRawQuery().substring(8);
        }
        if (requireSourceTls && !tls.equals("verify-full"))
            throw DomainException.invalid("当前生产部署要求 PostgreSQL 来源启用 sslmode=verify-full");
        String path = uri.getPath();
        String database =
                identifier(path == null || path.length() < 2 ? null : path.substring(1), "数据库名称");
        String user =
                identifier(
                        properties.get("jdbc-user") instanceof String value ? value : null,
                        "源只读用户名");
        if (!"org.postgresql.Driver".equals(properties.get("jdbc-driver")))
            throw DomainException.invalid("目录驱动不是 PostgreSQL JDBC 驱动");
        // No password is embedded in SQL: provisioning supplies the engine's restricted source
        // identity.
        String connectionString =
                "host="
                        + uri.getHost()
                        + " port="
                        + (uri.getPort() < 1 ? 5432 : uri.getPort())
                        + " dbname="
                        + database
                        + " user="
                        + user
                        + (tls.isEmpty() ? "" : " sslmode=" + tls);
        return "ATTACH '"
                + connectionString
                + "' AS \""
                + alias.replace("\"", "\"\"")
                + "\" (TYPE postgres, READ_ONLY)";
    }

    private static String identifier(String text, String label) {
        String value = Checks.text(text, label, 128);
        if (!value.matches("[A-Za-z_][A-Za-z0-9_.-]{0,127}"))
            throw DomainException.invalid(label + "须使用字母、数字、下划线、点或短横线");
        return value;
    }
}
