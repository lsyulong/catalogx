package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_sync_change")
public class SyncChangeEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String runId;
    private String source;
    private String qualifiedName;
    private String name;
    private String kind;
    private String description;
    private String action;
    private String assetId;
    private String reason;
    private Long assetVersion;
    private Long observationVersion;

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

    public String getRunId() {
        return runId;
    }

    public void setRunId(String value) {
        runId = value;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String value) {
        source = value;
    }

    public String getQualifiedName() {
        return qualifiedName;
    }

    public void setQualifiedName(String value) {
        qualifiedName = value;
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

    public String getAction() {
        return action;
    }

    public void setAction(String value) {
        action = value;
    }

    public String getAssetId() {
        return assetId;
    }

    public void setAssetId(String value) {
        assetId = value;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String value) {
        reason = value;
    }

    public Long getAssetVersion() {
        return assetVersion;
    }

    public void setAssetVersion(Long value) {
        assetVersion = value;
    }

    public Long getObservationVersion() {
        return observationVersion;
    }

    public void setObservationVersion(Long value) {
        observationVersion = value;
    }
}
