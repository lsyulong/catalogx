package io.catalogx.server.runtime.plans;

import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class MySqlCatalogPlan implements CatalogPlanDialect {
    private final Set<String> sourceHosts;
    private final boolean requireSourceTls;

    public MySqlCatalogPlan(String sourceHosts, boolean requireSourceTls) {
        this.sourceHosts =
                Arrays.stream(sourceHosts.split(","))
                        .map(String::strip)
                        .map(v -> v.toLowerCase(Locale.ROOT))
                        .filter(v -> !v.isEmpty())
                        .collect(Collectors.toUnmodifiableSet());
        this.requireSourceTls = requireSourceTls;
    }

    public String provider() {
        return "jdbc-mysql";
    }

    public String readOnlyPlan(Map<?, ?> properties, String alias) {
        throw DomainException.invalid("MySQL执行配置必须显式指定来源数据库");
    }

    @Override
    public String readOnlyPlan(Map<?, ?> properties, String alias, String sourceSchema) {
        alias = identifier(alias, "查询别名");
        String database = identifier(sourceSchema, "MySQL来源数据库");
        if (!(properties.get("jdbc-url") instanceof String url) || !url.startsWith("jdbc:mysql://"))
            throw DomainException.invalid("目录MySQL JDBC URL无效");
        URI uri;
        try {
            uri = URI.create(url.substring(5));
        } catch (IllegalArgumentException error) {
            throw DomainException.invalid("目录MySQL JDBC URL无效");
        }
        if (uri.getHost() == null
                || !sourceHosts.contains(uri.getHost().toLowerCase(Locale.ROOT))
                || uri.getUserInfo() != null
                || uri.getFragment() != null
                || uri.getPort() == 0
                || uri.getPort() > 65535)
            throw DomainException.invalid("源主机不在部署白名单，或URL包含不支持的凭据/参数");
        String path = uri.getRawPath();
        if (path != null && !path.isEmpty() && !path.equals("/") && !path.equals("/" + database))
            throw DomainException.invalid("MySQL来源数据库与目录JDBC URL范围不一致");
        if (!Set.of("com.mysql.cj.jdbc.Driver", "com.mysql.jdbc.Driver")
                .contains(String.valueOf(properties.get("jdbc-driver"))))
            throw DomainException.invalid("目录驱动不是MySQL JDBC驱动");
        String tls = "preferred";
        if (uri.getRawQuery() != null) {
            if (!uri.getRawQuery()
                    .matches("sslMode=(DISABLED|PREFERRED|REQUIRED|VERIFY_CA|VERIFY_IDENTITY)"))
                throw DomainException.invalid("源URL只允许显式sslMode参数；凭据与证书路径由执行环境管理");
            tls = uri.getRawQuery().substring(8).toLowerCase(Locale.ROOT);
        }
        if (requireSourceTls && !tls.equals("verify_identity"))
            throw DomainException.invalid("当前生产部署要求MySQL来源启用sslMode=VERIFY_IDENTITY");
        String user =
                identifier(properties.get("jdbc-user") instanceof String v ? v : null, "源只读用户名");
        return "ATTACH 'host="
                + uri.getHost()
                + " port="
                + (uri.getPort() < 0 ? 3306 : uri.getPort())
                + " database="
                + database
                + " user="
                + user
                + " ssl_mode="
                + tls
                + "' AS "
                + CatalogPlanDialect.quote(alias)
                + " (TYPE mysql, READ_ONLY)";
    }

    @Override
    public List<String> tablePath(String alias, String sourceSchema, String schema, String table) {
        if (!sourceSchema.equals(schema)) throw DomainException.invalid("此资产不属于执行配置限定的MySQL数据库");
        return List.of(alias, table);
    }

    private static String identifier(String text, String label) {
        String value = Checks.text(text, label, 128);
        if (!value.matches("[A-Za-z_][A-Za-z0-9_.-]{0,127}"))
            throw DomainException.invalid(label + "须使用字母、数字、下划线、点或短横线");
        return value;
    }
}
