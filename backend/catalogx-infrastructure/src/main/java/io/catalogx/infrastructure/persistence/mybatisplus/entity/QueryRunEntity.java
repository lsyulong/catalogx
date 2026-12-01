package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_query_run")
public class QueryRunEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String actorId;
    private String sql;
    private Integer maxRows;
    private String state;
    private java.time.OffsetDateTime startedAt;
    private java.time.OffsetDateTime finishedAt;
    private Integer rowCount;
    private Boolean truncated;
    private String message;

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

    public String getActorId() {
        return actorId;
    }

    public void setActorId(String value) {
        actorId = value;
    }

    public String getSql() {
        return sql;
    }

    public void setSql(String value) {
        sql = value;
    }

    public Integer getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(Integer value) {
        maxRows = value;
    }

    public String getState() {
        return state;
    }

    public void setState(String value) {
        state = value;
    }

    public java.time.OffsetDateTime getStartedAt() {
        return startedAt;
    }

    public void setStartedAt(java.time.OffsetDateTime value) {
        startedAt = value;
    }

    public java.time.OffsetDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(java.time.OffsetDateTime value) {
        finishedAt = value;
    }

    public Integer getRowCount() {
        return rowCount;
    }

    public void setRowCount(Integer value) {
        rowCount = value;
    }

    public Boolean getTruncated() {
        return truncated;
    }

    public void setTruncated(Boolean value) {
        truncated = value;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String value) {
        message = value;
    }
}
