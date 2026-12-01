package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.AccountService;
import io.catalogx.core.identity.Actor;
import io.catalogx.server.security.CurrentRequest;

import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Param;
import org.noear.solon.annotation.Post;
import org.noear.solon.core.handle.Context;

@Controller
@Mapping("/api/v1/users")
@SaCheckLogin
public class UserController {
    @Inject private AccountService accounts;
    @Inject private CurrentRequest request;

    @Get
    @Mapping("")
    public PageSlice<AccountService.PublicUser> list(
            @Param(defaultValue = "") String search,
            @Param(defaultValue = "1") int page,
            @Param(defaultValue = "20") int size) {
        return accounts.users(request.actor(), search, page, size);
    }

    @Post
    @Mapping("")
    public Actor create(Context context) {
        UserInput input = RequestBody.read(context, UserInput.class);
        context.status(201);
        return accounts.createUser(
                input.username(),
                input.displayName(),
                input.password(),
                Boolean.TRUE.equals(input.requirePasswordChange()),
                request.actor());
    }

    @org.noear.solon.annotation.Put
    @Mapping("/{id}")
    public AccountService.PublicUser manage(Context context, String id) {
        var input = RequestBody.read(context, ManageInput.class);
        return accounts.manage(
                request.actor(),
                id,
                input.version(),
                input.displayName(),
                input.enabled(),
                input.administrator());
    }

    @Post
    @Mapping("/{id}/password")
    public AccountService.PublicUser reset(Context context, String id) {
        var input = RequestBody.read(context, PasswordInput.class);
        return accounts.reset(
                request.actor(),
                id,
                input.version(),
                input.newPassword(),
                !Boolean.FALSE.equals(input.requirePasswordChange()));
    }

    @Post
    @Mapping("/{id}/revoke")
    public AccountService.PublicUser revoke(Context context, String id) {
        var input = RequestBody.read(context, AuthController.VersionInput.class);
        return accounts.revoke(request.actor(), id, input.version());
    }

    @Get
    @Mapping("/audit")
    public PageSlice<io.catalogx.core.audit.AuditEvent> audit(Integer page, Integer size) {
        return accounts.audit(request.actor(), page == null ? 1 : page, size == null ? 20 : size);
    }

    public record ManageInput(
            String displayName, Boolean enabled, Boolean administrator, Long version) {}

    public record PasswordInput(String newPassword, Boolean requirePasswordChange, Long version) {
        @Override
        public String toString() {
            return "ResetPasswordInput[REDACTED]";
        }
    }

    public record UserInput(
            String username, String displayName, String password, Boolean requirePasswordChange) {
        @Override
        public String toString() {
            return "UserInput[username=" + username + ", password=REDACTED]";
        }
    }
}
