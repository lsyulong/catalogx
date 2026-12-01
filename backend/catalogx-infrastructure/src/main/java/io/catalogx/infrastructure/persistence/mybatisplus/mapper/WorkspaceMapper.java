package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import io.catalogx.infrastructure.persistence.mybatisplus.entity.WorkspaceEntity;

import org.apache.ibatis.annotations.Select;

public interface WorkspaceMapper extends BaseMapper<WorkspaceEntity> {
    @Select("SELECT 1 FROM pg_advisory_xact_lock(hashtextextended(#{workspace}, 1129862999))")
    int lockWrites(String workspace);
}
