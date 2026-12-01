package io.catalogx.server.security;

import io.catalogx.core.Checks;

import java.net.URI;
import java.util.List;

public record OidcConfiguration(
        boolean enabled,
        String label,
        String issuer,
        String clientId,
        String clientSecret,
        String redirectUri,
        boolean autoProvision,
        boolean allowLoopbackHttp,
        List<GroupMapping> groupMappings) {
    public record GroupMapping(String group, String workspaceId, String role) {}

    public OidcConfiguration {
        groupMappings = List.copyOf(groupMappings);
        if (enabled) {
            endpoint(issuer, allowLoopbackHttp);
            endpoint(redirectUri, allowLoopbackHttp);
            if (clientId == null
                    || clientId.isBlank()
                    || clientId.length() > 255
                    || clientSecret == null
                    || clientSecret.length() > 4096
                    || !URI.create(redirectUri).getPath().equals("/api/v1/auth/oidc/callback"))
                throw new IllegalArgumentException("Invalid OIDC client configuration");
            if (groupMappings.size() > 100)
                throw new IllegalArgumentException("Too many OIDC group mappings");
            for (var mapping : groupMappings)
                if (mapping.group() == null
                        || mapping.group().isBlank()
                        || mapping.group().length() > 255
                        || !List.of("VIEWER", "EDITOR").contains(mapping.role()))
                    throw new IllegalArgumentException(
                            "OIDC mappings permit only explicit viewer/editor roles");
                else Checks.id(mapping.workspaceId());
        }
    }

    public static URI endpoint(String value, boolean loopback) {
        try {
            var uri = URI.create(value);
            if (uri.getHost() == null
                    || uri.getUserInfo() != null
                    || uri.getQuery() != null
                    || uri.getFragment() != null
                    || uri.getPort() > 65535
                    || !(uri.getScheme().equals("https")
                            || loopback
                                    && uri.getScheme().equals("http")
                                    && List.of("127.0.0.1", "localhost").contains(uri.getHost())))
                throw new IllegalArgumentException();
            return uri;
        } catch (RuntimeException error) {
            throw new IllegalArgumentException(
                    "OIDC endpoints require HTTPS; explicit test mode permits loopback HTTP");
        }
    }

    public String origin() {
        var uri = URI.create(redirectUri);
        return uri.getScheme() + "://" + uri.getRawAuthority();
    }

    public boolean secureCookies() {
        return URI.create(redirectUri).getScheme().equals("https");
    }

    @Override
    public String toString() {
        return "OidcConfiguration[enabled=" + enabled + ", credentials=REDACTED]";
    }
}
