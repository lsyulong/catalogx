package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_oidc_sid")
public class OidcSidEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        id = value;
    }

    private String issuer;

    public String getIssuer() {
        return issuer;
    }

    public void setIssuer(String value) {
        issuer = value;
    }

    private String sid;

    public String getSid() {
        return sid;
    }

    public void setSid(String value) {
        sid = value;
    }

    private String userId;

    public String getUserId() {
        return userId;
    }

    public void setUserId(String value) {
        userId = value;
    }

    private java.time.OffsetDateTime expiresAt;

    public java.time.OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(java.time.OffsetDateTime value) {
        expiresAt = value;
    }
}
