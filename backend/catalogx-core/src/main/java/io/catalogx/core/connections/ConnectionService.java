package io.catalogx.core.connections;

import io.catalogx.core.*;
import io.catalogx.core.access.AccessService;
import io.catalogx.core.assets.*;
import io.catalogx.core.identity.Actor;
import io.catalogx.spi.ConnectionType;
import io.catalogx.spi.ProviderRegistry;

import java.net.URI;
import java.util.*;

public final class ConnectionService {
    private final ConnectionRepository repository;
    private final SecretBox secrets;
    private final AccessService access;
    private final ProviderRegistry providers;
    private final Set<String> allowedHosts;
    private final boolean requireTls;

    public ConnectionService(
            ConnectionRepository repository,
            SecretBox secrets,
            AccessService access,
            ProviderRegistry providers,
            String allowedHosts) {
        this(repository, secrets, access, providers, allowedHosts, false);
    }

    public ConnectionService(
            ConnectionRepository repository,
            SecretBox secrets,
            AccessService access,
            ProviderRegistry providers,
            String allowedHosts,
            boolean requireTls) {
        this.requireTls = requireTls;
        this.repository = repository;
        this.secrets = secrets;
        this.access = access;
        this.providers = providers;
        this.allowedHosts =
                Set.copyOf(
                        Arrays.stream(allowedHosts.split(","))
                                .map(String::strip)
                                .map(v -> v.toLowerCase(Locale.ROOT))
                                .filter(v -> !v.isEmpty())
                                .toList());
    }

    public void authorize(Actor actor, String workspace) {
        access.requireAdministrator(actor);
        access.requireOwner(actor, workspace);
    }

    public PageSlice<ConnectionRepository.Connection> list(
            Actor actor, String workspace, int page, int size) {
        authorize(actor, workspace);
        AssetService.requirePage(page, size);
        return repository.list(workspace, page, size);
    }

    public List<ConnectionType> types(Actor actor, String workspace) {
        authorize(actor, workspace);
        return providers.connectionTypes();
    }

    public ConnectionRepository.Stored stored(Actor actor, String workspace, String id) {
        authorize(actor, workspace);
        var stored =
                repository.find(workspace, Checks.id(id)).orElseThrow(DomainException::missing);
        var type =
                providers
                        .connectionType(stored.connection().provider())
                        .orElseThrow(
                                () -> new DomainException(503, "PLUGIN_UNAVAILABLE", "连接插件未加载"));
        endpoint(
                stored.connection().endpoint(),
                type.protocol() == ConnectionType.Protocol.FLIGHT,
                false);
        endpoint(stored.connection().auxiliaryEndpoint(), false, true);
        return stored;
    }

    private String endpoint(String text, boolean flight, boolean optional) {
        if (optional && (text == null || text.isBlank())) return "";
        String value = Checks.text(text, "连接地址", 500);
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException error) {
            throw DomainException.invalid("连接地址无效");
        }
        if (uri.getHost() == null
                || uri.getPort() > 65535
                || uri.getUserInfo() != null
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || !allowedHosts.contains(uri.getHost().toLowerCase(Locale.ROOT))
                || !(flight ? Set.of("grpc", "grpc+tcp", "grpc+tls") : Set.of("http", "https"))
                        .contains(uri.getScheme())
                || (flight
                        && (uri.getPort() < 1
                                || uri.getPath() != null && !uri.getPath().isEmpty())))
            throw DomainException.invalid("地址须使用允许的协议和部署配置允许的主机，且不能包含凭据、查询串或片段");
        if (requireTls && !(flight ? "grpc+tls" : "https").equals(uri.getScheme()))
            throw DomainException.invalid("当前生产部署要求来源服务使用 TLS");
        return uri.toString();
    }

    public ConnectionRepository.Connection save(
            Actor actor,
            String workspace,
            String id,
            Long version,
            String name,
            String provider,
            String endpoint,
            String auxiliary,
            String scopeMetalake,
            String scopeCatalog,
            Boolean enabled,
            String credential,
            boolean clear) {
        authorize(actor, workspace);
        if (provider == null || enabled == null) throw DomainException.invalid("请提供支持的连接类型与启用状态");
        var type =
                providers
                        .connectionType(provider)
                        .orElseThrow(() -> DomainException.invalid("此连接类型未安装"));
        boolean flight = type.protocol() == ConnectionType.Protocol.FLIGHT;
        String address = endpoint(endpoint, flight, false),
                extra = endpoint(auxiliary, false, true);
        if (!type.auxiliaryEndpoint() && !extra.isEmpty())
            throw DomainException.invalid("此连接类型不支持额外状态地址");
        var old =
                id == null
                        ? null
                        : repository
                                .find(workspace, Checks.id(id))
                                .orElseThrow(DomainException::missing);
        if (old != null && (version == null || version < 0))
            throw DomainException.invalid("请提供连接版本号");
        if (old != null && !old.connection().provider().equals(provider))
            throw DomainException.invalid("连接类型不可修改");
        if (clear && credential != null) throw DomainException.invalid("不能同时替换和清除凭据");
        if (old != null
                && old.connection().credentialConfigured()
                && credential == null
                && !clear
                && (!old.connection().endpoint().equals(address)
                        || !old.connection().auxiliaryEndpoint().equals(extra)))
            throw DomainException.invalid("修改连接地址时必须替换或清除原凭据");
        boolean replace = credential != null || clear;
        long revision = old == null ? 0 : old.connection().credentialRevision();
        if (replace) revision++;
        String actualId = id == null ? UUID.randomUUID().toString() : id;
        String encrypted = "";
        if (credential != null) {
            if (credential.isBlank()
                    || credential.length() > 4096
                    || credential.chars().anyMatch(Character::isISOControl))
                throw DomainException.invalid("凭据格式或长度无效");
            encrypted = secrets.encrypt(context(workspace, actualId, revision), credential);
        }
        if (scope(scopeMetalake).equals("*") != scope(scopeCatalog).equals("*"))
            throw DomainException.invalid("全局管理范围必须同时将 Metalake 与 Catalog 显式设置为 *");
        return repository.save(
                workspace,
                actor,
                actualId,
                old == null ? null : version,
                Checks.text(name, "连接名称", 120),
                provider,
                address,
                extra,
                scope(scopeMetalake),
                scope(scopeCatalog),
                enabled,
                encrypted,
                replace,
                revision);
    }

    public String credential(ConnectionRepository.Stored stored) {
        return stored.connection().credentialConfigured()
                ? secrets.decrypt(
                        context(
                                stored.connection().workspaceId(),
                                stored.connection().id(),
                                stored.connection().credentialRevision()),
                        stored.encryptedCredential())
                : "";
    }

    private static String scope(String value) {
        return value == null || value.isBlank() ? "" : Checks.text(value, "目录范围", 128);
    }

    private static String context(String workspace, String id, long revision) {
        return workspace + ":" + id + ":" + revision;
    }

    public void delete(Actor actor, String workspace, String id, Long version) {
        authorize(actor, workspace);
        if (version == null || version < 0) throw DomainException.invalid("请提供连接版本号");
        repository.delete(workspace, actor, Checks.id(id), version);
    }
}
