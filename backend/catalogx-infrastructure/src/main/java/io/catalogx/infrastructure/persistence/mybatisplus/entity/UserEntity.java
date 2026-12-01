package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("cx_user")
public class UserEntity {
    private String authenticationType;

    public String getAuthenticationType() {
        return authenticationType;
    }

    public void setAuthenticationType(String value) {
        authenticationType = value;
    }

    @TableId(type = IdType.INPUT)
    private String id;

    private String username;
    private String displayName;
    private String passwordHash;
    private Boolean enabled;
    private Boolean administrator;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        id = value;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String value) {
        username = value;
    }

    public String getDisplayName() {
        return displayName;
    }

    public void setDisplayName(String value) {
        displayName = value;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String value) {
        passwordHash = value;
    }

    public Boolean getEnabled() {
        return enabled;
    }

    public void setEnabled(Boolean value) {
        enabled = value;
    }

    public Boolean getAdministrator() {
        return administrator;
    }

    public void setAdministrator(Boolean value) {
        administrator = value;
    }

    private Long version;
    private Long authVersion;
    private Boolean mustChangePassword;

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }

    public Long getAuthVersion() {
        return authVersion;
    }

    public void setAuthVersion(Long value) {
        authVersion = value;
    }

    public Boolean getMustChangePassword() {
        return mustChangePassword;
    }

    public void setMustChangePassword(Boolean value) {
        mustChangePassword = value;
    }
}
