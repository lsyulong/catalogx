package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import io.catalogx.infrastructure.persistence.mybatisplus.entity.UserEntity;

public interface UserMapper extends BaseMapper<UserEntity> {
    @org.apache.ibatis.annotations.Select("SELECT id FROM cx_account_lock WHERE id=1 FOR UPDATE")
    int lockAccounts();

    @org.apache.ibatis.annotations.Select(
            "SELECT count(*) FROM cx_membership m WHERE m.user_id=#{id} AND m.role='OWNER' AND NOT"
                + " EXISTS (SELECT 1 FROM cx_membership other JOIN cx_user u ON u.id=other.user_id"
                + " WHERE other.workspace_id=m.workspace_id AND other.role='OWNER' AND"
                + " other.user_id<>m.user_id AND u.enabled=TRUE)")
    long soleOwnerWorkspaces(@org.apache.ibatis.annotations.Param("id") String id);
}
