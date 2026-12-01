package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_scan_settings")
public class ScanSettingsEntity {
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

    private String connectionId;

    public String getConnectionId() {
        return connectionId;
    }

    public void setConnectionId(String value) {
        connectionId = value;
    }

    private Integer maxObjects;

    public Integer getMaxObjects() {
        return maxObjects;
    }

    public void setMaxObjects(Integer value) {
        maxObjects = value;
    }

    private Integer timeoutSeconds;

    public Integer getTimeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(Integer value) {
        timeoutSeconds = value;
    }

    private Long version;

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }
}
