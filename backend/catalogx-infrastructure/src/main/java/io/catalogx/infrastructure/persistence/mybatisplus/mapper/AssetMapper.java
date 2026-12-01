package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import io.catalogx.infrastructure.persistence.mybatisplus.entity.AssetEntity;

import org.apache.ibatis.annotations.Param;

import java.time.OffsetDateTime;

public interface AssetMapper extends BaseMapper<AssetEntity> {
    int updateMetadata(
            @Param("workspace") String workspace,
            @Param("id") String id,
            @Param("version") long version,
            @Param("name") String name,
            @Param("description") String description,
            @Param("updatedAt") OffsetDateTime updatedAt);
}
