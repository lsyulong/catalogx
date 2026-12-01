package io.catalogx.infrastructure.persistence.mybatisplus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("cx_query_catalog_binding")
public class CatalogBindingEntity {
    @TableId(type = IdType.INPUT)
    private String id;

    private String workspaceId;
    private String metalake;
    private String catalog;
    private String queryCatalog;
    private Long version;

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

    public String getMetalake() {
        return metalake;
    }

    public void setMetalake(String value) {
        metalake = value;
    }

    public String getCatalog() {
        return catalog;
    }

    public void setCatalog(String value) {
        catalog = value;
    }

    public String getQueryCatalog() {
        return queryCatalog;
    }

    public void setQueryCatalog(String value) {
        queryCatalog = value;
    }

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long value) {
        version = value;
    }
}
