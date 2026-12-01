package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_connection")
public class ConnectionEntity {
    private String scopeMetalake;
    private String scopeCatalog;

    public String getScopeMetalake() {
        return scopeMetalake;
    }

    public void setScopeMetalake(String value) {
        scopeMetalake = value;
    }

    public String getScopeCatalog() {
        return scopeCatalog;
    }

    public void setScopeCatalog(String value) {
        scopeCatalog = value;
    }

    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String name;
    private String provider;
    private String endpoint;
    private String auxiliaryEndpoint;
    private String encryptedCredential;
    private Boolean enabled;
    private Long credentialRevision;
    private Long version;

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

    public String getProvider() {
        return provider;
    }

    public void setProvider(String value) {
        provider = value;
    }

    public String getEndpoint() {
        return endpoint;
    }

    public void setEndpoint(String value) {
        endpoint = value;
    }

    public String getAuxiliaryEndpoint() {
        return auxiliaryEndpoint;
    }

    public void setAuxiliaryEndpoint(String value) {
        auxiliaryEndpoint = value;
    }

    public String getEncryptedCredential() {
        return encryptedCredential;
    }

    public void setEncryptedCredential(String value) {
        encryptedCredential = value;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean value) {
        enabled = value;
    }

    public Long getCredentialRevision() {
        return credentialRevision;
    }

    public void setCredentialRevision(Long value) {
        credentialRevision = value;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }

    public Boolean getDeleted() {
        return deleted;
    }

    public void setDeleted(Boolean value) {
        deleted = value;
    }
}
