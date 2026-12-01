package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_execution_profile")
public class ExecutionProfileEntity {
    private java.time.OffsetDateTime updatedAt;

    public java.time.OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(java.time.OffsetDateTime value) {
        updatedAt = value;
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

    private String name;

    public String getName() {
        return name;
    }

    public void setName(String value) {
        name = value;
    }

    private String catalogConnectionId;

    public String getCatalogConnectionId() {
        return catalogConnectionId;
    }

    public void setCatalogConnectionId(String value) {
        catalogConnectionId = value;
    }

    private String queryConnectionId;

    public String getQueryConnectionId() {
        return queryConnectionId;
    }

    public void setQueryConnectionId(String value) {
        queryConnectionId = value;
    }

    private String metalake;

    public String getMetalake() {
        return metalake;
    }

    public void setMetalake(String value) {
        metalake = value;
    }

    private String catalog;

    public String getCatalog() {
        return catalog;
    }

    public void setCatalog(String value) {
        catalog = value;
    }

    private String queryCatalog;

    public String getQueryCatalog() {
        return queryCatalog;
    }

    public void setQueryCatalog(String value) {
        queryCatalog = value;
    }

    private String plan;

    public String getPlan() {
        return plan;
    }

    public void setPlan(String value) {
        plan = value;
    }

    private String state;

    public String getState() {
        return state;
    }

    public void setState(String value) {
        state = value;
    }

    private String message;

    public String getMessage() {
        return message;
    }

    public void setMessage(String value) {
        message = value;
    }

    private Long version;

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }

    private Long catalogRevision;

    public Long getCatalogRevision() {
        return catalogRevision;
    }

    public void setCatalogRevision(Long value) {
        catalogRevision = value;
    }

    private Long queryRevision;

    public Long getQueryRevision() {
        return queryRevision;
    }

    public void setQueryRevision(Long value) {
        queryRevision = value;
    }

    private Boolean memberSqlEnabled;

    public Boolean getMemberSqlEnabled() {
        return memberSqlEnabled;
    }

    public void setMemberSqlEnabled(Boolean value) {
        memberSqlEnabled = value;
    }

    private String sourceProvider;

    public String getSourceProvider() {
        return sourceProvider;
    }

    public void setSourceProvider(String value) {
        sourceProvider = value;
    }

    private String sourceSchema;

    public String getSourceSchema() {
        return sourceSchema;
    }

    public void setSourceSchema(String value) {
        sourceSchema = value;
    }
}
