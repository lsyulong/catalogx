package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("cx_asset")
public class AssetEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String name;
    private String qualifiedName;
    private String kind;
    private String description;
    private String source;

    public String getSource() {
        return source;
    }

    public void setSource(String value) {
        source = value;
    }

    private Long version;

    @TableLogic(value = "false", delval = "true")
    private Boolean deleted;

    private java.time.OffsetDateTime createdAt;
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

    public String getName() {
        return name;
    }

    public void setName(String value) {
        name = value;
    }

    public String getQualifiedName() {
        return qualifiedName;
    }

    public void setQualifiedName(String value) {
        qualifiedName = value;
    }

    public String getKind() {
        return kind;
    }

    public void setKind(String value) {
        kind = value;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String value) {
        description = value;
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

    public java.time.OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(java.time.OffsetDateTime value) {
        createdAt = value;
    }

    public java.time.OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(java.time.OffsetDateTime value) {
        updatedAt = value;
    }
}
