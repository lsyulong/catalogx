package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;
import cn.dev33.satoken.annotation.SaIgnore;
import cn.dev33.satoken.stp.StpUtil;

import io.catalogx.core.identity.AccountService;
import io.catalogx.core.identity.Actor;
import io.catalogx.core.workspace.Workspace;
import io.catalogx.core.workspace.WorkspaceService;
import io.catalogx.server.security.ClientAddress;
import io.catalogx.server.security.CurrentRequest;
import io.catalogx.server.security.LoginThrottle;

import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.Context;

import java.util.List;
import java.util.Map;

@Controller
@Mapping("/api/v1/auth")
@SaCheckLogin
public class AuthController {
    @Inject private AccountService accounts;
    @Inject private WorkspaceService workspaces;
    @Inject private CurrentRequest request;
    @Inject private LoginThrottle throttle;
    @Inject private ClientAddress clientAddress;

    @Post
    @Mapping("/login")
    @SaIgnore
    public LoginResponse login(Context context) {
        throttle.acquire(clientAddress.resolve(context.remoteIp(), context.header("X-Real-IP")));
        LoginRequest input = RequestBody.read(context, LoginRequest.class);
        var account = accounts.authenticate(input.username(), input.password());
        Actor actor = Actor.from(account);
        StpUtil.login(actor.id());
        StpUtil.getTokenSession().set(CurrentRequest.AUTH_VERSION, account.authVersion());
        return new LoginResponse(
                StpUtil.getTokenValue(),
                new Session(actor, workspaces.list(actor), account.mustChangePassword()));
    }

    @Get
    @Mapping("/me")
    public Session me() {
        Actor actor = request.actor();
        return new Session(actor, workspaces.list(actor), request.account().mustChangePassword());
    }

    @Post
    @Mapping("/logout")
    public Object logout() {
        StpUtil.logout();
        return Map.of("loggedOut", true);
    }

    @Get
    @Mapping("/profile")
    public AccountService.PublicUser profile() {
        return accounts.profile(request.actor());
    }

    @org.noear.solon.annotation.Put
    @Mapping("/profile")
    public AccountService.PublicUser rename(Context context) {
        var input = RequestBody.read(context, ProfileInput.class);
        return accounts.rename(request.actor(), input.version(), input.displayName());
    }

    @Post
    @Mapping("/password")
    public Object password(Context context) {
        var input = RequestBody.read(context, PasswordInput.class);
        accounts.password(request.actor(), input.currentPassword(), input.newPassword());
        StpUtil.logout();
        return Map.of("changed", true, "reauthenticate", true);
    }

    @Post
    @Mapping("/revoke")
    public Object revoke(Context context) {
        var input = RequestBody.read(context, VersionInput.class);
        var actor = request.actor();
        accounts.revoke(actor, actor.id(), input.version());
        StpUtil.logout();
        return Map.of("changed", true, "reauthenticate", true);
    }

    public record ProfileInput(String displayName, Long version) {}

    public record VersionInput(Long version) {}

    public record PasswordInput(String currentPassword, String newPassword) {
        @Override
        public String toString() {
            return "PasswordInput[REDACTED]";
        }
    }

    public record LoginRequest(String username, String password) {
        @Override
        public String toString() {
            return "LoginRequest[username=" + username + ", password=REDACTED]";
        }
    }

    public record Session(Actor user, List<Workspace> workspaces, boolean mustChangePassword) {}

    public record LoginResponse(String token, Session session) {}
}
