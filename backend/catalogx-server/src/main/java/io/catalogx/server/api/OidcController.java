package io.catalogx.server.api;

import cn.dev33.satoken.annotation.*;
import cn.dev33.satoken.stp.StpUtil;

import io.catalogx.core.identity.*;
import io.catalogx.core.workspace.WorkspaceService;
import io.catalogx.server.security.*;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

import java.util.Map;

@Controller
@Mapping("/api/v1/auth/oidc")
public class OidcController {
    @Inject private OidcLoginService oidc;
    @Inject private WorkspaceService workspaces;
    @Inject private LoginThrottle throttle;
    @Inject private ClientAddress addresses;

    @Get
    @Mapping("/config")
    @SaIgnore
    public Object configuration() {
        return Map.of(
                "enabled", oidc.configuration().enabled(), "label", oidc.configuration().label());
    }

    @Get
    @Mapping("/start")
    @SaIgnore
    public void start(Context context) {
        throttle.acquire(addresses.resolve(context.remoteIp(), context.header("X-Real-IP")));
        var start = oidc.start();
        cookie(context, "cx_oidc_browser", start.browser(), 300);
        cookie(context, "cx_oidc_ticket", "", 0);
        context.redirect(start.authorizationUrl());
    }

    @Get
    @Mapping("/callback")
    @SaIgnore
    public void callback(Context context, String state, String code, String error) {
        try {
            String ticket =
                    oidc.callback(
                            state, error == null ? code : null, value(context, "cx_oidc_browser"));
            cookie(context, "cx_oidc_ticket", ticket, 30);
            context.redirect("/login?sso=complete");
        } catch (io.catalogx.core.DomainException failure) {
            System.getLogger(getClass().getName())
                    .log(System.Logger.Level.WARNING, "OIDC callback rejected: " + failure.code());
            cookie(context, "cx_oidc_browser", "", 0);
            cookie(context, "cx_oidc_ticket", "", 0);
            context.redirect("/login?sso=failed");
        }
    }

    @Post
    @Mapping("/session")
    @SaIgnore
    public AuthController.LoginResponse session(Context context) {
        var user =
                oidc.consume(
                        value(context, "cx_oidc_ticket"),
                        value(context, "cx_oidc_browser"),
                        context.header("Origin"));
        cookie(context, "cx_oidc_ticket", "", 0);
        cookie(context, "cx_oidc_browser", "", 0);
        StpUtil.login(user.id());
        StpUtil.getTokenSession().set(CurrentRequest.AUTH_VERSION, user.authVersion());
        var actor = Actor.from(user);
        return new AuthController.LoginResponse(
                StpUtil.getTokenValue(),
                new AuthController.Session(
                        actor, workspaces.list(actor), user.mustChangePassword()));
    }

    @Post
    @Mapping("/backchannel")
    @SaIgnore
    public Object logout(Context context) throws java.io.IOException {
        if (context.contentType() == null
                || !context.contentType().startsWith("application/x-www-form-urlencoded"))
            throw io.catalogx.core.DomainException.invalid("退出事件需使用表单编码");
        String body = context.body();
        String[] pair = body == null ? new String[0] : body.split("=", 2);
        if (pair.length != 2 || !pair[0].equals("logout_token") || pair[1].contains("&"))
            throw io.catalogx.core.DomainException.invalid("退出事件只接受 logout_token");
        String token;
        try {
            token = java.net.URLDecoder.decode(pair[1], java.nio.charset.StandardCharsets.UTF_8);
        } catch (IllegalArgumentException error) {
            throw io.catalogx.core.DomainException.invalid("退出令牌编码无效");
        }
        oidc.logout(token);
        return Map.of("recorded", true);
    }

    private static String value(Context context, String name) {
        String value = context.cookie(name);
        if (value != null
                && value.length() >= 2
                && value.charAt(0) == '"'
                && value.charAt(value.length() - 1) == '"')
            return value.substring(1, value.length() - 1);
        return value;
    }

    private void cookie(Context context, String name, String value, int age) {
        context.headerAdd(
                "Set-Cookie",
                name
                        + "="
                        + value
                        + "; Path=/api/v1/auth/oidc; Max-Age="
                        + age
                        + "; HttpOnly; SameSite=Lax"
                        + (oidc.configuration().enabled() && oidc.configuration().secureCookies()
                                ? "; Secure"
                                : ""));
    }
}
