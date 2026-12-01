package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_asset_profile")
public class AssetProfileEntity {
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

    private String tags;

    public String getTags() {
        return tags;
    }

    public void setTags(String value) {
        tags = value;
    }

    private String ownerId;

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String value) {
        ownerId = value;
    }

    private Boolean restricted;

    public Boolean getRestricted() {
        return restricted;
    }

    public void setRestricted(Boolean value) {
        restricted = value;
    }

    private String status;

    public String getStatus() {
        return status;
    }

    public void setStatus(String value) {
        status = value;
    }

    private String metadata;

    public String getMetadata() {
        return metadata;
    }

    public void setMetadata(String value) {
        metadata = value;
    }

    private String searchText;

    public String getSearchText() {
        return searchText;
    }

    public void setSearchText(String value) {
        searchText = value;
    }

    private java.time.OffsetDateTime observedAt;

    public java.time.OffsetDateTime getObservedAt() {
        return observedAt;
    }

    public void setObservedAt(java.time.OffsetDateTime value) {
        observedAt = value;
    }

    private Long version;

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }
}
