package io.catalogx.core.connections;

/**
 * Ciphertext only crosses the persistence port. Key material belongs to deployment configuration.
 */
public interface SecretBox {
    String encrypt(String context, String plaintext);

    String decrypt(String context, String ciphertext);
}
