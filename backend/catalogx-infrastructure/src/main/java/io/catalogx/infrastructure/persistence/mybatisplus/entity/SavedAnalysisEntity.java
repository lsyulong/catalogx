package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_saved_analysis")
public class SavedAnalysisEntity {
    private String folder;
    private String tags;
    private Boolean shared;

    public String getFolder() {
        return folder;
    }

    public void setFolder(String value) {
        folder = value;
    }

    public String getTags() {
        return tags;
    }

    public void setTags(String value) {
        tags = value;
    }

    public Boolean getShared() {
        return shared;
    }

    public void setShared(Boolean value) {
        shared = value;
    }

    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String actorId;
    private String name;
    private String sql;
    private Integer maxRows;
    private Long version;
    private java.time.OffsetDateTime updatedAt;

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

    public String getName() {
        return name;
    }

    public void setName(String value) {
        name = value;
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

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }

    public java.time.OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(java.time.OffsetDateTime value) {
        updatedAt = value;
    }
}
