package io.catalogx.core.identity;

public record UserAccount(
        String id,
        String username,
        String displayName,
        String passwordHash,
        boolean enabled,
        boolean administrator,
        long version,
        long authVersion,
        boolean mustChangePassword,
        String authenticationType) {
    public UserAccount(
            String id,
            String username,
            String displayName,
            String passwordHash,
            boolean enabled,
            boolean administrator,
            long version,
            long authVersion,
            boolean mustChangePassword) {
        this(
                id,
                username,
                displayName,
                passwordHash,
                enabled,
                administrator,
                version,
                authVersion,
                mustChangePassword,
                "LOCAL");
    }

    public UserAccount(
            String id,
            String username,
            String displayName,
            String passwordHash,
            boolean enabled,
            boolean administrator) {
        this(id, username, displayName, passwordHash, enabled, administrator, 0, 0, false);
    }

    @Override
    public String toString() {
        return "UserAccount[id=" + id + ", username=" + username + ", passwordHash=REDACTED]";
    }
}
