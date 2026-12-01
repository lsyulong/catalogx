package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_analysis_version")
public class AnalysisVersionEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        id = value;
    }

    private String analysisId;

    public String getAnalysisId() {
        return analysisId;
    }

    public void setAnalysisId(String value) {
        analysisId = value;
    }

    private String workspaceId;

    public String getWorkspaceId() {
        return workspaceId;
    }

    public void setWorkspaceId(String value) {
        workspaceId = value;
    }

    private String actorId;

    public String getActorId() {
        return actorId;
    }

    public void setActorId(String value) {
        actorId = value;
    }

    private String name;

    public String getName() {
        return name;
    }

    public void setName(String value) {
        name = value;
    }

    private String sql;

    public String getSql() {
        return sql;
    }

    public void setSql(String value) {
        sql = value;
    }

    private Integer maxRows;

    public Integer getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(Integer value) {
        maxRows = value;
    }

    private Long version;

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }

    private java.time.OffsetDateTime updatedAt;

    public java.time.OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(java.time.OffsetDateTime value) {
        updatedAt = value;
    }

    private String folder;

    public String getFolder() {
        return folder;
    }

    public void setFolder(String value) {
        folder = value;
    }

    private String tags;

    public String getTags() {
        return tags;
    }

    public void setTags(String value) {
        tags = value;
    }

    private Boolean shared;

    public Boolean getShared() {
        return shared;
    }

    public void setShared(Boolean value) {
        shared = value;
    }
}
