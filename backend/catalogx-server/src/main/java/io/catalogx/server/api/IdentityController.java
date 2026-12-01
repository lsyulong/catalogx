package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.assets.PageSlice;
import io.catalogx.core.identity.EnterpriseIdentityRepository;
import io.catalogx.server.security.*;

import org.noear.solon.annotation.*;
import org.noear.solon.core.handle.Context;

@Controller
@Mapping("/api/v1/identities")
@SaCheckLogin
public class IdentityController {
    @Inject private OidcLoginService oidc;
    @Inject private CurrentRequest request;

    @Get
    @Mapping("")
    public PageSlice<EnterpriseIdentityRepository.Identity> list(Integer page, Integer size) {
        return oidc.identities(request.actor(), page == null ? 1 : page, size == null ? 20 : size);
    }

    @Post
    @Mapping("")
    public EnterpriseIdentityRepository.Identity link(Context context) {
        var input = RequestBody.read(context, LinkInput.class);
        return oidc.link(request.actor(), input.subject(), input.userId(), input.version());
    }

    @Put
    @Mapping("/{id}")
    public EnterpriseIdentityRepository.Identity status(Context context, String id) {
        var input = RequestBody.read(context, StatusInput.class);
        return oidc.status(request.actor(), id, input.version(), input.enabled());
    }

    public record LinkInput(String subject, String userId, Long version) {}

    public record StatusInput(Boolean enabled, Long version) {}
}
