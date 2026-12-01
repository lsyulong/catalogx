package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

import java.time.OffsetDateTime;

@TableName("cx_sync_run")
public class SyncRunEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String taskId;
    private String actorId;
    private String state;
    private String message;
    private OffsetDateTime startedAt;
    private OffsetDateTime finishedAt;
    private OffsetDateTime leaseUntil;
    private Integer total;
    private Integer newCount;
    private Integer updatedCount;
    private Integer missingCount;
    private Integer conflictCount;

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

    public String getTaskId() {
        return taskId;
    }

    public void setTaskId(String value) {
        taskId = value;
    }

    public String getActorId() {
        return actorId;
    }

    public void setActorId(String value) {
        actorId = value;
    }

    public String getState() {
        return state;
    }

    public void setState(String value) {
        state = value;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String value) {
        message = value;
    }

    public OffsetDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(OffsetDateTime value) {
        startedAt = value;
    }

    public OffsetDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(OffsetDateTime value) {
        finishedAt = value;
    }

    public OffsetDateTime getLeaseUntil() {
        return leaseUntil;
    }

    public void setLeaseUntil(OffsetDateTime value) {
        leaseUntil = value;
    }

    public Integer getTotal() {
        return total;
    }

    public void setTotal(Integer value) {
        total = value;
    }

    public Integer getNewCount() {
        return newCount;
    }

    public void setNewCount(Integer value) {
        newCount = value;
    }

    public Integer getUpdatedCount() {
        return updatedCount;
    }

    public void setUpdatedCount(Integer value) {
        updatedCount = value;
    }

    public Integer getMissingCount() {
        return missingCount;
    }

    public void setMissingCount(Integer value) {
        missingCount = value;
    }

    public Integer getConflictCount() {
        return conflictCount;
    }

    public void setConflictCount(Integer value) {
        conflictCount = value;
    }
}
