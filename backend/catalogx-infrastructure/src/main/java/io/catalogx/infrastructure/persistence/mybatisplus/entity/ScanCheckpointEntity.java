package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_scan_checkpoint")
public class ScanCheckpointEntity {
    private Long discovered;
    private Long processed;

    public Long getDiscovered() {
        return discovered;
    }

    public void setDiscovered(Long value) {
        discovered = value;
    }

    public Long getProcessed() {
        return processed;
    }

    public void setProcessed(Long value) {
        processed = value;
    }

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

    private String taskId;

    public String getTaskId() {
        return taskId;
    }

    public void setTaskId(String value) {
        taskId = value;
    }

    private String connectionId;

    public String getConnectionId() {
        return connectionId;
    }

    public void setConnectionId(String value) {
        connectionId = value;
    }

    private Long taskVersion;

    public Long getTaskVersion() {
        return taskVersion;
    }

    public void setTaskVersion(Long value) {
        taskVersion = value;
    }

    private Long settingsVersion;

    public Long getSettingsVersion() {
        return settingsVersion;
    }

    public void setSettingsVersion(Long value) {
        settingsVersion = value;
    }

    private Long connectionVersion;

    public Long getConnectionVersion() {
        return connectionVersion;
    }

    public void setConnectionVersion(Long value) {
        connectionVersion = value;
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

    private String executor;

    public String getExecutor() {
        return executor;
    }

    public void setExecutor(String value) {
        executor = value;
    }

    private String phase;

    public String getPhase() {
        return phase;
    }

    public void setPhase(String value) {
        phase = value;
    }
}
