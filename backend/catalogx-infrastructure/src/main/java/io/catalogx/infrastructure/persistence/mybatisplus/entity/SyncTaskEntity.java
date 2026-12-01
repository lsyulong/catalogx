package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

import java.time.OffsetDateTime;

@TableName("cx_sync_task")
public class SyncTaskEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String name;
    private String metalake;
    private String catalog;
    private String schemaName;
    private String kinds;
    private String ownerId;
    private Integer intervalSeconds;
    private Boolean enabled;
    private Long version;
    private OffsetDateTime nextScanAt;

    @TableLogic(value = "false", delval = "true")
    private Boolean deleted;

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

    public String getName() {
        return name;
    }

    public void setName(String value) {
        name = value;
    }

    public String getMetalake() {
        return metalake;
    }

    public void setMetalake(String value) {
        metalake = value;
    }

    public String getCatalog() {
        return catalog;
    }

    public void setCatalog(String value) {
        catalog = value;
    }

    public String getSchemaName() {
        return schemaName;
    }

    public void setSchemaName(String value) {
        schemaName = value;
    }

    public String getKinds() {
        return kinds;
    }

    public void setKinds(String value) {
        kinds = value;
    }

    public String getOwnerId() {
        return ownerId;
    }

    public void setOwnerId(String value) {
        ownerId = value;
    }

    public Integer getIntervalSeconds() {
        return intervalSeconds;
    }

    public void setIntervalSeconds(Integer value) {
        intervalSeconds = value;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean value) {
        enabled = value;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }

    public OffsetDateTime getNextScanAt() {
        return nextScanAt;
    }

    public void setNextScanAt(OffsetDateTime value) {
        nextScanAt = value;
    }

    public Boolean getDeleted() {
        return deleted;
    }

    public void setDeleted(Boolean value) {
        deleted = value;
    }
}
