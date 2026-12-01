package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_scan_object")
public class ScanObjectEntity {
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

    private String runId;

    public String getRunId() {
        return runId;
    }

    public void setRunId(String value) {
        runId = value;
    }

    private String kind;

    public String getKind() {
        return kind;
    }

    public void setKind(String value) {
        kind = value;
    }

    private String name;

    public String getName() {
        return name;
    }

    public void setName(String value) {
        name = value;
    }

    private String source;

    public String getSource() {
        return source;
    }

    public void setSource(String value) {
        source = value;
    }

    private String qualifiedName;

    public String getQualifiedName() {
        return qualifiedName;
    }

    public void setQualifiedName(String value) {
        qualifiedName = value;
    }

    private String description;

    public String getDescription() {
        return description;
    }

    public void setDescription(String value) {
        description = value;
    }

    private Boolean processed;

    public Boolean getProcessed() {
        return processed;
    }

    public void setProcessed(Boolean value) {
        processed = value;
    }

    private Boolean verified;

    public Boolean getVerified() {
        return verified;
    }

    public void setVerified(Boolean value) {
        verified = value;
    }
}
