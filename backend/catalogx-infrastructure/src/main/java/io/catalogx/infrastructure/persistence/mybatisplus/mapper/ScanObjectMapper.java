package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;

import io.catalogx.core.sync.StagedSyncRepository.Detail;
import io.catalogx.core.sync.StagedSyncRepository.Identifier;
import io.catalogx.infrastructure.persistence.mybatisplus.entity.ScanObjectEntity;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface ScanObjectMapper extends BaseMapper<ScanObjectEntity> {
    @Insert(
            """
            <script>
            INSERT INTO cx_scan_object(id, workspace_id, run_id, kind, name) VALUES
            <foreach collection="rows" item="row" separator=",">
                (#{row.id}, #{workspace}, #{run}, #{row.kind}, #{row.name})
            </foreach>
            </script>
            """)
    int insertInventory(
            @Param("workspace") String workspace,
            @Param("run") String run,
            @Param("rows") List<ScanObjectEntity> rows);

    @Update(
            """
            <script>
            UPDATE cx_scan_object s SET source = v.source, qualified_name = v.qualified_name,
                description = v.description, processed = true
            FROM (VALUES
            <foreach collection="batch" item="detail" separator=",">
                (#{detail.identifier.kind}, #{detail.identifier.name}, #{detail.value.source},
                    #{detail.value.qualifiedName}, #{detail.value.description})
            </foreach>
            ) AS v(kind, name, source, qualified_name, description)
            WHERE s.workspace_id = #{workspace} AND s.run_id = #{run}
                AND s.kind = v.kind AND s.name = v.name AND NOT s.processed
            </script>
            """)
    int writeDetails(
            @Param("workspace") String workspace,
            @Param("run") String run,
            @Param("batch") List<Detail> batch);

    @Update(
            """
            <script>
            UPDATE cx_scan_object s SET verified = true
            FROM (VALUES
            <foreach collection="names" item="name" separator=",">
                (#{name.kind}, #{name.name})
            </foreach>
            ) AS v(kind, name)
            WHERE s.workspace_id = #{workspace} AND s.run_id = #{run}
                AND s.kind = v.kind AND s.name = v.name AND NOT s.verified
            </script>
            """)
    int verify(
            @Param("workspace") String workspace,
            @Param("run") String run,
            @Param("names") List<Identifier> names);
}
