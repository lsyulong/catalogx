package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_oidc_state")
public class OidcStateEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        id = value;
    }

    private String browserHash;

    public String getBrowserHash() {
        return browserHash;
    }

    public void setBrowserHash(String value) {
        browserHash = value;
    }

    private String nonce;

    public String getNonce() {
        return nonce;
    }

    public void setNonce(String value) {
        nonce = value;
    }

    private String encryptedVerifier;

    public String getEncryptedVerifier() {
        return encryptedVerifier;
    }

    public void setEncryptedVerifier(String value) {
        encryptedVerifier = value;
    }

    private java.time.OffsetDateTime createdAt;

    public java.time.OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.time.OffsetDateTime value) {
        createdAt = value;
    }

    private java.time.OffsetDateTime expiresAt;

    public java.time.OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(java.time.OffsetDateTime value) {
        expiresAt = value;
    }
}
