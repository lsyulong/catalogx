package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_access_request")
public class AccessRequestEntity {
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

    private String reason;

    public String getReason() {
        return reason;
    }

    public void setReason(String value) {
        reason = value;
    }

    private String state;

    public String getState() {
        return state;
    }

    public void setState(String value) {
        state = value;
    }

    private String decision;

    public String getDecision() {
        return decision;
    }

    public void setDecision(String value) {
        decision = value;
    }

    private java.time.OffsetDateTime expiresAt;

    public java.time.OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(java.time.OffsetDateTime value) {
        expiresAt = value;
    }

    private java.time.OffsetDateTime createdAt;

    public java.time.OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.time.OffsetDateTime value) {
        createdAt = value;
    }

    private Long version;

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }
}
