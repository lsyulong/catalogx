package io.catalogx.infrastructure.persistence.mybatisplus.mapper;

import org.apache.ibatis.annotations.*;

/** Set-based diff/apply: directory size must not become a List in the control-plane heap. */
public interface StageOperationsMapper {
    @Insert(
            """
INSERT INTO cx_sync_change(id,workspace_id,run_id,source,qualified_name,name,kind,description,action,asset_id,asset_version,observation_version,reason)
SELECT gen_random_uuid()::text,s.workspace_id,s.run_id,s.source,s.qualified_name,s.name,s.kind,s.description,
  CASE WHEN a.id IS NULL THEN 'NEW' WHEN a.source<>s.source OR a.kind<>s.kind THEN 'CONFLICT'
    WHEN o.id IS NULL OR o.asset_id<>a.id OR o.name<>s.name OR o.description<>s.description OR o.state<>'PRESENT' THEN 'UPDATED' ELSE 'UNCHANGED' END,
  a.id,a.version,o.version,CASE WHEN a.id IS NOT NULL AND (a.source<>s.source OR a.kind<>s.kind) THEN '同名资产属于其他来源，请重新核对' ELSE '' END
FROM cx_scan_object s LEFT JOIN cx_asset a ON a.workspace_id=s.workspace_id AND a.qualified_name=s.qualified_name AND NOT a.deleted
LEFT JOIN cx_asset_observation o ON o.workspace_id=s.workspace_id AND o.source=s.source
WHERE s.workspace_id=#{workspace} AND s.run_id=#{run}
""")
    int diff(@Param("workspace") String workspace, @Param("run") String run);

    @Insert(
            """
INSERT INTO cx_sync_change(id,workspace_id,run_id,source,qualified_name,name,kind,description,action,asset_id,asset_version,observation_version,reason)
SELECT gen_random_uuid()::text,o.workspace_id,#{run},o.source,a.qualified_name,o.name,o.kind,o.description,'MISSING',a.id,a.version,o.version,'完整清单核对未发现；仅更新来源观测，不删除资产'
FROM cx_asset_observation o JOIN cx_asset a ON a.id=o.asset_id AND a.workspace_id=o.workspace_id AND NOT a.deleted
JOIN cx_sync_run r ON r.id=#{run} AND r.workspace_id=o.workspace_id JOIN cx_sync_task t ON t.id=r.task_id AND t.workspace_id=r.workspace_id
WHERE o.workspace_id=#{workspace} AND o.source_scope=#{scope} AND o.kind=ANY(string_to_array(t.kinds,','))
  AND NOT EXISTS(SELECT 1 FROM cx_scan_object s WHERE s.run_id=#{run} AND s.workspace_id=o.workspace_id AND s.source=o.source)
""")
    int missing(
            @Param("workspace") String workspace,
            @Param("run") String run,
            @Param("scope") String scope);

    @Select(
            """
SELECT count(*) FROM(SELECT a.id FROM cx_asset a JOIN cx_sync_change c ON c.asset_id=a.id AND c.workspace_id=a.workspace_id WHERE c.workspace_id=#{workspace} AND c.run_id=#{run} ORDER BY a.id FOR UPDATE OF a) locked
""")
    long lockAssets(@Param("workspace") String workspace, @Param("run") String run);

    @Select(
            """
SELECT count(*) FROM(SELECT o.id FROM cx_asset_observation o JOIN cx_sync_change c ON c.source=o.source AND c.workspace_id=o.workspace_id WHERE c.workspace_id=#{workspace} AND c.run_id=#{run} ORDER BY o.id FOR UPDATE OF o) locked
""")
    long lockObservations(@Param("workspace") String workspace, @Param("run") String run);

    @Select(
            """
SELECT count(*) FROM cx_sync_change c LEFT JOIN cx_asset a ON a.workspace_id=c.workspace_id AND a.id=c.asset_id AND NOT a.deleted
LEFT JOIN cx_asset_observation o ON o.workspace_id=c.workspace_id AND o.source=c.source
WHERE c.workspace_id=#{workspace} AND c.run_id=#{run} AND (
  (c.asset_id IS NOT NULL AND (a.id IS NULL OR a.version<>c.asset_version OR a.source<>c.source OR a.kind<>c.kind)) OR
  (c.asset_id IS NULL AND EXISTS(SELECT 1 FROM cx_asset n WHERE n.workspace_id=c.workspace_id AND n.qualified_name=c.qualified_name AND NOT n.deleted)) OR
  (c.observation_version IS NULL AND o.id IS NOT NULL) OR
  (c.observation_version IS NOT NULL AND (o.id IS NULL OR o.version<>c.observation_version)))
""")
    long stale(@Param("workspace") String workspace, @Param("run") String run);

    @Insert(
            """
INSERT INTO cx_asset(id,workspace_id,name,qualified_name,kind,description,source,version,deleted,created_at,updated_at)
SELECT gen_random_uuid()::text,c.workspace_id,c.name,c.qualified_name,c.kind,c.description,c.source,0,false,now(),now()
FROM cx_sync_change c WHERE c.workspace_id=#{workspace} AND c.run_id=#{run} AND c.action='NEW' AND c.asset_id IS NULL
""")
    int createAssets(@Param("workspace") String workspace, @Param("run") String run);

    @Insert(
            """
INSERT INTO cx_asset_observation(id,workspace_id,asset_id,source,source_scope,name,kind,description,state,version,observed_at)
SELECT gen_random_uuid()::text,c.workspace_id,a.id,c.source,#{scope},c.name,c.kind,c.description,
  CASE WHEN c.action='MISSING' THEN 'MISSING' ELSE 'PRESENT' END,COALESCE(c.observation_version+1,0),r.finished_at
FROM cx_sync_change c JOIN cx_asset a ON a.workspace_id=c.workspace_id AND a.qualified_name=c.qualified_name AND a.source=c.source AND a.kind=c.kind AND NOT a.deleted
JOIN cx_sync_run r ON r.id=c.run_id AND r.workspace_id=c.workspace_id
WHERE c.workspace_id=#{workspace} AND c.run_id=#{run}
ON CONFLICT(workspace_id,source) DO UPDATE SET name=excluded.name,kind=excluded.kind,description=excluded.description,state=excluded.state,version=excluded.version,observed_at=excluded.observed_at
WHERE cx_asset_observation.version=excluded.version-1 AND cx_asset_observation.asset_id=excluded.asset_id
""")
    int observations(
            @Param("workspace") String workspace,
            @Param("run") String run,
            @Param("scope") String scope);
}
