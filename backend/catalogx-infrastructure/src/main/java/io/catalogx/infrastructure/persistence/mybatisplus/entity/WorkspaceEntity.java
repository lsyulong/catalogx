package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("cx_workspace")
public class WorkspaceEntity {
    private Long stagedObjects;

    public Long getStagedObjects() {
        return stagedObjects;
    }

    public void setStagedObjects(Long value) {
        stagedObjects = value;
    }

    @TableId(type = IdType.INPUT)
    private String id;

    private String slug;
    private String name;

    public String getId() {
        return id;
    }

    public void setId(String value) {
        id = value;
    }

    public String getSlug() {
        return slug;
    }

    public void setSlug(String value) {
        slug = value;
    }

    public String getName() {
        return name;
    }

    public void setName(String value) {
        name = value;
    }

    private Long ownershipVersion;

    public Long getOwnershipVersion() {
        return ownershipVersion;
    }

    public void setOwnershipVersion(Long value) {
        ownershipVersion = value;
    }
}
