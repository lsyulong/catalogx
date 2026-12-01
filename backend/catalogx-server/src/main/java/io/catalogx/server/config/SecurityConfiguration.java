package io.catalogx.server.config;

import cn.dev33.satoken.exception.NotLoginException;
import cn.dev33.satoken.exception.NotPermissionException;
import cn.dev33.satoken.solon.integration.SaTokenInterceptor;

import io.catalogx.core.DomainException;
import io.catalogx.server.security.ClientAddress;
import io.catalogx.server.security.LoginThrottle;

import org.noear.solon.Solon;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.core.handle.Filter;

import java.time.Clock;
import java.util.UUID;

@Configuration
public class SecurityConfiguration {
    @Bean
    public ClientAddress clientAddress() {
        return new ClientAddress(Solon.cfg().get("catalogx.security.trustedProxyCidrs", ""));
    }

    @Bean
    public LoginThrottle loginThrottle(
            io.catalogx.core.identity.EnterpriseIdentityRepository repository) {
        return new LoginThrottle(
                Clock.systemUTC(),
                60,
                Solon.cfg().getBool("catalogx.security.sharedLoginThrottle", true)
                        ? repository
                        : null);
    }

    @Bean
    public io.catalogx.server.security.OidcConfiguration oidcConfiguration() {
        var cfg = Solon.cfg();
        java.util.List<io.catalogx.server.security.OidcConfiguration.GroupMapping> mappings;
        try {
            mappings =
                    new com.fasterxml.jackson.databind.ObjectMapper()
                            .readValue(
                                    cfg.get("catalogx.oidc.groupMappings", "[]"),
                                    new com.fasterxml.jackson.core.type.TypeReference<
                                            java.util.List<
                                                    io.catalogx.server.security.OidcConfiguration
                                                            .GroupMapping>>() {});
        } catch (Exception error) {
            throw new IllegalArgumentException("Invalid OIDC group mappings");
        }
        return new io.catalogx.server.security.OidcConfiguration(
                cfg.getBool("catalogx.oidc.enabled", false),
                cfg.get("catalogx.oidc.label", "企业身份登录"),
                cfg.get("catalogx.oidc.issuer", ""),
                cfg.get("catalogx.oidc.clientId", ""),
                cfg.get("catalogx.oidc.clientSecret", ""),
                cfg.get("catalogx.oidc.redirectUri", ""),
                cfg.getBool("catalogx.oidc.autoProvision", true),
                cfg.getBool("catalogx.oidc.allowLoopbackHttp", false),
                mappings);
    }

    @Bean
    public io.catalogx.server.security.OidcClient oidcClient(
            io.catalogx.server.security.OidcConfiguration configuration) {
        return new io.catalogx.server.security.OidcClient(configuration);
    }

    @Bean
    public io.catalogx.server.security.OidcLoginService oidcLogin(
            io.catalogx.server.security.OidcConfiguration configuration,
            io.catalogx.server.security.OidcClient client,
            io.catalogx.core.identity.EnterpriseIdentityRepository repository,
            io.catalogx.core.connections.SecretBox secrets,
            io.catalogx.core.identity.AccountService accounts,
            io.catalogx.core.CatalogRepository catalog,
            io.catalogx.core.access.AccessService access,
            io.catalogx.core.identity.AccountSessions sessions) {
        return new io.catalogx.server.security.OidcLoginService(
                configuration, client, repository, secrets, accounts, catalog, access, sessions);
    }

    @Bean(index = -100)
    public SaTokenInterceptor authentication() {
        return new SaTokenInterceptor().addInclude("/api/**");
    }

    @Bean
    public io.catalogx.server.operations.RuntimeMetrics runtimeMetrics() {
        return new io.catalogx.server.operations.RuntimeMetrics();
    }

    @Bean(index = -2000)
    public Filter errorMapping(io.catalogx.server.operations.RuntimeMetrics metrics) {
        return (context, chain) -> {
            long requestStarted = System.nanoTime();
            String requestId = UUID.randomUUID().toString();
            context.headerSet("X-Request-ID", requestId);
            context.headerSet("X-Content-Type-Options", "nosniff");
            context.headerSet("Cache-Control", "no-store");
            try {
                // Buffer the bounded JSON body before authorization. A rejected POST must not
                // leave unread bytes corrupting the next request on the same HTTP connection.
                if (context.path().startsWith("/api/")
                        && java.util.Set.of("POST", "PUT", "PATCH").contains(context.method())) {
                    String body = context.body();
                    if (body != null && body.length() > 32768)
                        throw DomainException.invalid("请求内容过大");
                }
                chain.doFilter(context);
            } catch (Throwable error) {
                int status = 500;
                String code = "INTERNAL_ERROR";
                String message = "操作未完成，请联系管理员并提供请求编号";
                for (Throwable cause = error; cause != null; cause = cause.getCause()) {
                    if (cause instanceof DomainException failure) {
                        status = failure.status();
                        code = failure.code();
                        message = failure.getMessage();
                        break;
                    }
                    if (cause instanceof NotLoginException) {
                        status = 401;
                        code = "NOT_AUTHENTICATED";
                        message = "请登录后继续";
                        break;
                    }
                    if (cause instanceof NotPermissionException) {
                        status = 403;
                        code = "ACCESS_DENIED";
                        message = "没有执行此操作的权限";
                        break;
                    }
                    if (cause instanceof NumberFormatException) {
                        status = 400;
                        code = "INVALID_REQUEST";
                        message = "请求中的数字参数格式无效";
                        break;
                    }
                }
                if (status == 500)
                    System.getLogger(SecurityConfiguration.class.getName())
                            .log(System.Logger.Level.ERROR, "Request failed: " + requestId, error);
                context.status(status);
                context.headerSet("Connection", "close");
                context.render(new ApiError(code, message, requestId));
            } finally {
                metrics.request(
                        context.path(),
                        context.method(),
                        context.status(),
                        System.nanoTime() - requestStarted);
            }
        };
    }

    public record ApiError(String code, String message, String requestId) {}
}
