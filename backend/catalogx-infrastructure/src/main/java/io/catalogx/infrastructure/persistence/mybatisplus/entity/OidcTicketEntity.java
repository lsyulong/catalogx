package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_oidc_ticket")
public class OidcTicketEntity {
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

    private String userId;

    public String getUserId() {
        return userId;
    }

    public void setUserId(String value) {
        userId = value;
    }

    private Long authVersion;

    public Long getAuthVersion() {
        return authVersion;
    }

    public void setAuthVersion(Long value) {
        authVersion = value;
    }

    private java.time.OffsetDateTime expiresAt;

    public java.time.OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(java.time.OffsetDateTime value) {
        expiresAt = value;
    }
}
