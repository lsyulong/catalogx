package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_execution_run")
public class ExecutionRunEntity {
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

    private String actorId;

    public String getActorId() {
        return actorId;
    }

    public void setActorId(String value) {
        actorId = value;
    }

    private String profileId;

    public String getProfileId() {
        return profileId;
    }

    public void setProfileId(String value) {
        profileId = value;
    }

    private Long profileVersion;

    public Long getProfileVersion() {
        return profileVersion;
    }

    public void setProfileVersion(Long value) {
        profileVersion = value;
    }

    private Long authVersion;

    public Long getAuthVersion() {
        return authVersion;
    }

    public void setAuthVersion(Long value) {
        authVersion = value;
    }

    private String sql;

    public String getSql() {
        return sql;
    }

    public void setSql(String value) {
        sql = value;
    }

    private String mode;

    public String getMode() {
        return mode;
    }

    public void setMode(String value) {
        mode = value;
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

    private java.time.OffsetDateTime createdAt;

    public java.time.OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.time.OffsetDateTime value) {
        createdAt = value;
    }

    private java.time.OffsetDateTime finishedAt;

    public java.time.OffsetDateTime getFinishedAt() {
        return finishedAt;
    }

    public void setFinishedAt(java.time.OffsetDateTime value) {
        finishedAt = value;
    }

    private java.time.OffsetDateTime expiresAt;

    public java.time.OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(java.time.OffsetDateTime value) {
        expiresAt = value;
    }

    private Long rowCount;

    public Long getRowCount() {
        return rowCount;
    }

    public void setRowCount(Long value) {
        rowCount = value;
    }

    private Long byteCount;

    public Long getByteCount() {
        return byteCount;
    }

    public void setByteCount(Long value) {
        byteCount = value;
    }

    private Long maxRows;

    public Long getMaxRows() {
        return maxRows;
    }

    public void setMaxRows(Long value) {
        maxRows = value;
    }

    private Boolean truncated;

    public Boolean getTruncated() {
        return truncated;
    }

    public void setTruncated(Boolean value) {
        truncated = value;
    }

    private String sha256;
    private String integrityManifestSha256;

    public String getIntegrityManifestSha256() {
        return integrityManifestSha256;
    }

    public void setIntegrityManifestSha256(String value) {
        integrityManifestSha256 = value;
    }

    public String getSha256() {
        return sha256;
    }

    public void setSha256(String value) {
        sha256 = value;
    }

    private Long version;

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }

    private String additionalProfileRevisions;

    public String getAdditionalProfileRevisions() {
        return additionalProfileRevisions;
    }

    public void setAdditionalProfileRevisions(String value) {
        additionalProfileRevisions = value;
    }

    private String semanticModel;

    public String getSemanticModel() {
        return semanticModel;
    }

    public void setSemanticModel(String value) {
        semanticModel = value;
    }

    private String semanticMetric;

    public String getSemanticMetric() {
        return semanticMetric;
    }

    public void setSemanticMetric(String value) {
        semanticMetric = value;
    }

    private String semanticDefinitionHash;
    private String semanticExpression;
    private String semanticScope;
    private String semanticSubset;

    public String getSemanticDefinitionHash() {
        return semanticDefinitionHash;
    }

    public void setSemanticDefinitionHash(String value) {
        semanticDefinitionHash = value;
    }

    public String getSemanticExpression() {
        return semanticExpression;
    }

    public void setSemanticExpression(String value) {
        semanticExpression = value;
    }

    public String getSemanticScope() {
        return semanticScope;
    }

    public void setSemanticScope(String value) {
        semanticScope = value;
    }

    public String getSemanticSubset() {
        return semanticSubset;
    }

    public void setSemanticSubset(String value) {
        semanticSubset = value;
    }

    private String semanticSource;

    public String getSemanticSource() {
        return semanticSource;
    }

    public void setSemanticSource(String value) {
        semanticSource = value;
    }

    private String semanticAssetId;

    public String getSemanticAssetId() {
        return semanticAssetId;
    }

    public void setSemanticAssetId(String value) {
        semanticAssetId = value;
    }

    private String semanticFingerprint;

    public String getSemanticFingerprint() {
        return semanticFingerprint;
    }

    public void setSemanticFingerprint(String value) {
        semanticFingerprint = value;
    }
}
