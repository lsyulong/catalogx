package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.OffsetDateTime;

public interface OpenLineageRunMapper {
    @Insert(
            "INSERT INTO cx_openlineage_run"
                + " (workspace_id,run_id,job_namespace,job_name,started_at,expires_at,datasets)"
                + " VALUES(#{workspace},#{run},#{namespace},#{job},#{observed},now()+interval '7"
                + " days',#{datasets}) ON CONFLICT(workspace_id,run_id) DO NOTHING")
    int remember(
            @Param("workspace") String workspace,
            @Param("run") String run,
            @Param("namespace") String namespace,
            @Param("job") String job,
            @Param("observed") OffsetDateTime observed,
            @Param("datasets") String datasets);

    @Select(
            "SELECT datasets FROM cx_openlineage_run WHERE workspace_id=#{workspace}"
                    + " AND run_id=#{run} AND job_namespace=#{namespace} AND job_name=#{job}"
                    + " AND started_at<=#{completed} AND expires_at>now()")
    String started(
            @Param("workspace") String workspace,
            @Param("run") String run,
            @Param("namespace") String namespace,
            @Param("job") String job,
            @Param("completed") OffsetDateTime completed);
}
