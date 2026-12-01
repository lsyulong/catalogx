package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

import java.time.OffsetDateTime;

@TableName("cx_asset_observation")
public class AssetObservationEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String assetId;
    private String source;
    private String sourceScope;
    private String name;
    private String kind;
    private String description;
    private String state;
    private Long version;
    private OffsetDateTime observedAt;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        id = value;
    }

    public String getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(String value) {
        workspaceId = value;
    }

    public String getAssetId() {
        return assetId;
    }

    public void setAssetId(String value) {
        assetId = value;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String value) {
        source = value;
    }

    public String getSourceScope() {
        return sourceScope;
    }

    public void setSourceScope(String value) {
        sourceScope = value;
    }

    public String getName() {
        return name;
    }

    public void setName(String value) {
        name = value;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String value) {
        kind = value;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String value) {
        description = value;
    }

    public String getState() {
        return state;
    }

    public void setState(String value) {
        state = value;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }

    public OffsetDateTime getObservedAt() {
        return observedAt;
    }

    public void setObservedAt(OffsetDateTime value) {
        observedAt = value;
    }
}
