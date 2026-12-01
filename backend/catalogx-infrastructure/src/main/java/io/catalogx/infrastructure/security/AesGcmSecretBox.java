package io.catalogx.infrastructure.security;

import io.catalogx.core.DomainException;
import io.catalogx.core.connections.SecretBox;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.*;

import javax.crypto.Cipher;
import javax.crypto.spec.*;

/** Versioned authenticated encryption; the master key is never stored beside the ciphertext. */
public final class AesGcmSecretBox implements SecretBox {
    private final byte[] key;
    private final SecureRandom random = new SecureRandom();

    public AesGcmSecretBox(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            key = null;
            return;
        }
        try {
            key = Base64.getDecoder().decode(encoded);
            if (key.length != 32) throw new IllegalArgumentException();
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Secret master key must be base64-encoded 32 bytes");
        }
    }

    private Cipher cipher(int mode, String context, byte[] nonce)
            throws java.security.GeneralSecurityException {
        if (key == null)
            throw new DomainException(503, "SECRET_KEY_UNAVAILABLE", "请先通过部署配置提供凭据主密钥");
        var cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }

    @Override
    public String encrypt(String context, String value) {
        try {
            byte[] nonce = new byte[12];
            random.nextBytes(nonce);
            byte[] data =
                    cipher(Cipher.ENCRYPT_MODE, context, nonce)
                            .doFinal(value.getBytes(StandardCharsets.UTF_8));
            return "v1."
                    + Base64.getEncoder().encodeToString(nonce)
                    + "."
                    + Base64.getEncoder().encodeToString(data);
        } catch (java.security.GeneralSecurityException error) {
            throw new DomainException(503, "SECRET_WRITE_FAILED", "无法安全保存凭据");
        }
    }

    @Override
    public String decrypt(String context, String value) {
        try {
            String[] parts = value.split("\\.", -1);
            if (parts.length != 3 || !parts[0].equals("v1")) throw new IllegalArgumentException();
            byte[] nonce = Base64.getDecoder().decode(parts[1]);
            if (nonce.length != 12) throw new IllegalArgumentException();
            return new String(
                    cipher(Cipher.DECRYPT_MODE, context, nonce)
                            .doFinal(Base64.getDecoder().decode(parts[2])),
                    StandardCharsets.UTF_8);
        } catch (java.security.GeneralSecurityException | IllegalArgumentException error) {
            throw new DomainException(503, "SECRET_READ_FAILED", "凭据校验失败，请检查密钥配置或重新轮换凭据");
        }
    }
}
