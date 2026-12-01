package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import io.catalogx.infrastructure.persistence.mybatisplus.entity.MembershipEntity;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface MembershipMapper extends BaseMapper<MembershipEntity> {
    @Insert(
            "INSERT INTO cx_membership(id, workspace_id, user_id, role) VALUES(#{id}, #{workspace},"
                    + " #{user}, #{role}) ON CONFLICT(workspace_id, user_id) DO UPDATE SET role ="
                    + " EXCLUDED.role, auth_origin = 'LOCAL' WHERE cx_membership.role <> 'OWNER'")
    int put(
            @Param("id") String id,
            @Param("workspace") String workspace,
            @Param("user") String user,
            @Param("role") String role);
}
