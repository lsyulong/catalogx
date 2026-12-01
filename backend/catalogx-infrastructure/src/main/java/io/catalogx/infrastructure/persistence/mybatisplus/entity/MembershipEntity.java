package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("cx_membership")
public class MembershipEntity {
    private String authOrigin;

    public String getAuthOrigin() {
        return authOrigin;
    }

    public void setAuthOrigin(String value) {
        authOrigin = value;
    }

    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String userId;
    private String role;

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

    public String getUserId() {
        return userId;
    }

    public void setUserId(String value) {
        userId = value;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String value) {
        role = value;
    }
}
