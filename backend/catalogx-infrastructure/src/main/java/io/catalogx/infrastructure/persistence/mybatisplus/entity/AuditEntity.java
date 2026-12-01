package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("cx_audit")
public class AuditEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String actorId;
    private String actorName;
    private String action;
    private String targetId;
    private String summary;
    private java.time.OffsetDateTime occurredAt;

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

    public String getActorName() {
        return actorName;
    }

    public void setActorName(String value) {
        actorName = value;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String value) {
        action = value;
    }

    public String getTargetId() {
        return targetId;
    }

    public void setTargetId(String value) {
        targetId = value;
    }

    public String getSummary() {
        return summary;
    }

    public void setSummary(String value) {
        summary = value;
    }

    public java.time.OffsetDateTime getOccurredAt() {
        return occurredAt;
    }

    public void setOccurredAt(java.time.OffsetDateTime value) {
        occurredAt = value;
    }
}
