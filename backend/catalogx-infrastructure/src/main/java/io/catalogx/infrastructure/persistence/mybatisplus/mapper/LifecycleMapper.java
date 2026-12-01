package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import org.apache.ibatis.annotations.*;

import java.time.OffsetDateTime;

public interface LifecycleMapper {
    @Delete(
            "DELETE FROM cx_query_run WHERE id IN(SELECT id FROM cx_query_run WHERE"
                    + " state<>'RUNNING' AND finished_at<#{cutoff} ORDER BY finished_at,id LIMIT"
                    + " #{batch})")
    int queries(@Param("cutoff") OffsetDateTime cutoff, @Param("batch") int batch);

    @Delete(
            "DELETE FROM cx_execution_run WHERE id IN(SELECT id FROM cx_execution_run WHERE state"
                    + " IN ('FAILED','CANCELLED','INTERRUPTED','EXPIRED') AND finished_at<#{cutoff}"
                    + " ORDER BY finished_at,id LIMIT #{batch})")
    int managed(@Param("cutoff") OffsetDateTime cutoff, @Param("batch") int batch);

    @Delete(
            "DELETE FROM cx_upstream_operation WHERE id IN(SELECT id FROM cx_upstream_operation"
                    + " WHERE state IN ('SUCCEEDED','FAILED') AND finished_at<#{cutoff} ORDER BY"
                    + " finished_at,id LIMIT #{batch})")
    int operations(@Param("cutoff") OffsetDateTime cutoff, @Param("batch") int batch);

    @Delete(
            "DELETE FROM cx_analysis_version WHERE id IN(SELECT id FROM(SELECT id,row_number()"
                    + " OVER(PARTITION BY analysis_id ORDER BY version DESC) AS position FROM"
                    + " cx_analysis_version) versions WHERE position>100 LIMIT #{batch})")
    int versions(@Param("batch") int batch);

    @Delete(
            "DELETE FROM cx_audit WHERE id IN(SELECT id FROM cx_audit WHERE occurred_at<#{cutoff}"
                    + " ORDER BY occurred_at,id LIMIT #{batch})")
    int audit(@Param("cutoff") OffsetDateTime cutoff, @Param("batch") int batch);

    @Delete(
            "DELETE FROM cx_execution_profile p WHERE p.state='REVOKED' AND p.updated_at<#{cutoff}"
                    + " AND NOT EXISTS(SELECT 1 FROM cx_execution_run r WHERE r.profile_id=p.id)")
    int profiles(@Param("cutoff") OffsetDateTime cutoff);

    @Delete("DELETE FROM cx_oidc_state WHERE expires_at<now()")
    int states();

    @Delete("DELETE FROM cx_oidc_ticket WHERE expires_at<now()")
    int tickets();

    @Delete("DELETE FROM cx_oidc_sid WHERE expires_at<now()")
    int sessions();

    @Delete("DELETE FROM cx_oidc_logout_replay WHERE expires_at<now()")
    int replays();

    @Delete("DELETE FROM cx_login_window WHERE expires_at<now()")
    int throttles();

    @Delete(
            "DELETE FROM cx_openlineage_run WHERE (workspace_id,run_id) IN"
                    + " (SELECT workspace_id,run_id FROM cx_openlineage_run WHERE expires_at<now()"
                    + " ORDER BY expires_at LIMIT #{batch} FOR UPDATE SKIP LOCKED)")
    int lineageRuns(@Param("batch") int batch);
}
