package io.catalogx.core.identity;

public interface PasswordHasher {
    String hash(String password);

    boolean verify(String password, String encodedHash);
}
