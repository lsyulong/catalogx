package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_lineage_edge")
public class LineageEdgeEntity {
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

    private String eventId;

    public String getEventId() {
        return eventId;
    }

    public void setEventId(String value) {
        eventId = value;
    }

    private String sourceId;

    public String getSourceId() {
        return sourceId;
    }

    public void setSourceId(String value) {
        sourceId = value;
    }

    private String targetId;

    public String getTargetId() {
        return targetId;
    }

    public void setTargetId(String value) {
        targetId = value;
    }

    private String source;

    public String getSource() {
        return source;
    }

    public void setSource(String value) {
        source = value;
    }

    private String columnLinks;

    public String getColumnLinks() {
        return columnLinks;
    }

    public void setColumnLinks(String value) {
        columnLinks = value;
    }

    private java.time.OffsetDateTime observedAt;

    public java.time.OffsetDateTime getObservedAt() {
        return observedAt;
    }

    public void setObservedAt(java.time.OffsetDateTime value) {
        observedAt = value;
    }
}
