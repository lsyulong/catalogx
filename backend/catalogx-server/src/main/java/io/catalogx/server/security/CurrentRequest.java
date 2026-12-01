package io.catalogx.server.security;

import cn.dev33.satoken.stp.StpUtil;

import io.catalogx.core.*;
import io.catalogx.core.identity.*;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

@Component
public class CurrentRequest {
    public static final String AUTH_VERSION = "catalogx.authVersion";
    @Inject private AccountService accounts;

    public UserAccount account() {
        Object value = StpUtil.getTokenSession().get(AUTH_VERSION);
        if (!(value instanceof Number version))
            throw new DomainException(401, "SESSION_REVOKED", "登录已失效，请重新登录");
        return accounts.authenticated(StpUtil.getLoginIdAsString(), version.longValue());
    }

    public Actor actor() {
        var user = account();
        String path = Context.current().path();
        if (user.mustChangePassword()
                && !java.util.Set.of(
                                "/api/v1/auth/me",
                                "/api/v1/auth/password",
                                "/api/v1/auth/logout",
                                "/api/v1/auth/revoke")
                        .contains(path)
                && !(path.equals("/api/v1/auth/profile")
                        && Context.current().method().equals("GET")))
            throw new DomainException(403, "PASSWORD_CHANGE_REQUIRED", "请先修改初始或重置密码");
        return Actor.from(user);
    }

    public long authVersion() {
        return account().authVersion();
    }

    public String workspace() {
        return Checks.id(Context.current().header("X-Workspace-Id"));
    }
}
