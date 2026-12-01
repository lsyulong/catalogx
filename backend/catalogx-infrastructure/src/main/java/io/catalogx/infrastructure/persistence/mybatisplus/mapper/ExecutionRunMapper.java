package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import io.catalogx.core.execution.ExecutionRepository.ProfileRevision;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.ExecutionRunEntity;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface ExecutionRunMapper extends BaseMapper<ExecutionRunEntity> {
    @Select("SELECT 1 FROM pg_advisory_xact_lock(1129862999, 1)")
    int lockResultCapacity();

    @Select(
            "SELECT integrity_manifest_sha256 FROM cx_execution_run WHERE workspace_id ="
                    + " #{workspace} AND id = #{id} AND state = 'SUCCEEDED'")
    String resultManifestSha256(@Param("workspace") String workspace, @Param("id") String id);

    @Select(
            """
            <script>
            SELECT EXISTS (
                SELECT 1 FROM cx_user u
                JOIN cx_membership m ON m.user_id = u.id AND m.workspace_id = #{workspace}
                WHERE u.id = #{actor} AND u.enabled AND u.administrator
                  AND NOT u.must_change_password AND u.auth_version = #{authVersion}
                  AND m.role = 'OWNER'
            ) AND (
                SELECT count(*) FROM cx_execution_profile p
                JOIN cx_connection source ON source.id = p.catalog_connection_id
                    AND source.workspace_id = p.workspace_id
                    AND source.enabled AND NOT source.deleted
                    AND source.version = p.catalog_revision
                JOIN cx_connection engine ON engine.id = p.query_connection_id
                    AND engine.workspace_id = p.workspace_id
                    AND engine.enabled AND NOT engine.deleted
                    AND engine.version = p.query_revision
                WHERE p.workspace_id = #{workspace} AND p.state = 'READY'
                  AND (p.id, p.version) IN
                  <foreach collection="mounts" item="mount" open="(" separator="," close=")">
                      (#{mount.id}, #{mount.version})
                  </foreach>
            ) = #{expected}
            </script>
            """)
    boolean currentAuthority(
            @Param("workspace") String workspace,
            @Param("actor") String actor,
            @Param("authVersion") long authVersion,
            @Param("mounts") List<ProfileRevision> mounts,
            @Param("expected") int expected);
}
