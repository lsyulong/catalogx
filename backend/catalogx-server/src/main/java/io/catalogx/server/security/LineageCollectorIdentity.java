package io.catalogx.server.security;

import io.catalogx.core.CatalogRepository;
import io.catalogx.core.Checks;
import io.catalogx.core.DomainException;
import io.catalogx.core.identity.Actor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class LineageCollectorIdentity {
    private final String workspace;
    private final String owner;
    private final byte[] hash;

    public LineageCollectorIdentity(String workspace, String owner, String encodedHash) {
        if (workspace.isBlank() && owner.isBlank() && encodedHash.isBlank()) {
            this.workspace = "";
            this.owner = "";
            this.hash = new byte[0];
            return;
        }
        if (!encodedHash.matches("[a-fA-F0-9]{64}"))
            throw new IllegalArgumentException(
                    "Expected SHA-256 digest for the OpenLineage collector");
        this.workspace = Checks.id(workspace);
        this.owner = Checks.id(owner);
        this.hash = HexFormat.of().parseHex(encodedHash);
    }

    public record Principal(String workspace, Actor actor) {}

    public Principal authenticate(String header, CatalogRepository accounts) {
        if (hash.length == 0) throw DomainException.missing();
        if (header == null
                || !header.matches("(?i:Bearer) [a-zA-Z0-9_-]{32,128}")
                || !MessageDigest.isEqual(hash, sha256(header.substring(7))))
            throw new DomainException(401, "LINEAGE_COLLECTOR_UNAUTHORIZED", "采集身份验证失败");
        var account =
                accounts.userById(owner)
                        .filter(user -> user.enabled() && !user.mustChangePassword())
                        .orElseThrow(DomainException::denied);
        return new Principal(workspace, Actor.from(account));
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
