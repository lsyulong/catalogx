package io.catalogx.server.api;

import cn.dev33.satoken.annotation.SaCheckLogin;

import io.catalogx.core.DomainException;
import io.catalogx.core.access.AccessService;
import io.catalogx.server.security.CurrentRequest;
import io.catalogx.spi.CatalogProvider;
import io.catalogx.spi.ProviderDescriptor;
import io.catalogx.spi.ProviderException;
import io.catalogx.spi.ProviderHealth;
import io.catalogx.spi.ProviderRegistry;

import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.annotation.Post;

import java.util.List;

@Controller
@Mapping("/api/v1/providers")
@SaCheckLogin
public class ProviderController {
    @Inject private ProviderRegistry providers;
    @Inject private AccessService access;
    @Inject private CurrentRequest request;

    @Get
    @Mapping("")
    public List<ProviderDescriptor> list() {
        request.actor();
        return providers.descriptors();
    }

    @Post
    @Mapping("/{id}/probe")
    public ProviderHealth probe(String id) {
        access.requireAdministrator(request.actor());
        return providers.find(id).orElseThrow(DomainException::missing).probe();
    }

    @Get
    @Mapping("/{id}/catalogs")
    public List<CatalogProvider.CatalogReference> catalogs(String id, String metalake) {
        access.requireAdministrator(request.actor());
        var provider = providers.find(id).orElseThrow(DomainException::missing);
        if (!(provider instanceof CatalogProvider catalog))
            throw DomainException.invalid("此服务不提供目录发现");
        try {
            return catalog.listCatalogs(metalake);
        } catch (ProviderException error) {
            throw new DomainException(503, "PROVIDER_UNAVAILABLE", error.getMessage());
        }
    }
}
