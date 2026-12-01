package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_resource_grant")
public class ResourceGrantEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        id = value;
    }

    private String workspaceId;

    public String getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(String value) {
        workspaceId = value;
    }

    private String assetId;

    public String getAssetId() {
        return assetId;
    }

    public void setAssetId(String value) {
        assetId = value;
    }

    private String userId;

    public String getUserId() {
        return userId;
    }

    public void setUserId(String value) {
        userId = value;
    }

    private String action;

    public String getAction() {
        return action;
    }

    public void setAction(String value) {
        action = value;
    }

    private java.time.OffsetDateTime expiresAt;

    public java.time.OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(java.time.OffsetDateTime value) {
        expiresAt = value;
    }

    private Boolean revoked;

    public Boolean getRevoked() {
        return revoked;
    }

    public void setRevoked(Boolean value) {
        revoked = value;
    }

    private Long version;

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }
}
