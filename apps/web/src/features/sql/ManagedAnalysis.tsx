import { ManagedLibrary } from './ManagedLibrary';
import { useSearchParams } from 'react-router-dom';
import { useEffect, useRef, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Button, InputNumber, Popconfirm, Select, Space } from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, executionStates, Page } from '../../components/Page';
import { api } from '../../services/api';
import { SqlEditor } from './SqlEditor';
import { ManagedRunResults } from './ManagedRunResults';
import { useManagedRun } from './useManagedRun';
import { ExecutionProfileDialog } from './ExecutionProfileDialog';
import type { components } from '../../services/generated/api';
type S = components['schemas'];
export function ManagedAnalysis({ initialAnalysis }: { initialAnalysis?: S['TeamAnalysis'] }) {
  const { workspace } = useAuth();
  const workspaceId = workspace!.id;
  const client = useQueryClient();
  const [selected, setSelected] = useState('');
  const [additional, setAdditional] = useState<string[]>([]);
  function selectProfile(id: string) {
    setSelected(id);
    setAdditional([]);
  }
  const [statement, setStatement] = useState(initialAnalysis?.sql ?? 'SELECT 1 AS ready');
  const [limit, setLimit] = useState(
    initialAnalysis ? Math.min(1000, Math.max(1, initialAnalysis.maxRows)) : 500,
  );
  const execution = useManagedRun(workspaceId, selected, additional, limit);
  const { submit, cancel, run, download, results, running, active } = execution;
  const [params] = useSearchParams();
  const asset = params.get('managedAsset');
  const requestedProfile = params.get('profile');
  const loaded = useRef('');
  const preview = useMutation({
    mutationFn: ({ assetId, profileId }: { assetId: string; profileId: string }) =>
      api<S['ManagedPreview']>('/execution/preview', {
        method: 'POST',
        workspace: workspaceId,
        body: { assetId, profileId },
      }),
    onSuccess: (value) => {
      selectProfile(value.profileId);
      setStatement(value.sql);
    },
  });
  useEffect(() => {
    const key = [workspaceId, asset, requestedProfile].join(':');
    if (!initialAnalysis && asset && requestedProfile && loaded.current !== key) {
      loaded.current = key;
      preview.mutate({ assetId: asset, profileId: requestedProfile });
    }
  }, [workspaceId, asset, requestedProfile, initialAnalysis]);
  const profiles = useQuery({
    queryKey: ['execution-profiles', workspaceId],
    queryFn: ({ signal }) =>
      api<S['ExecutionProfilePage']>('/execution/profiles?size=100', {
        workspace: workspaceId,
        signal,
      }),
  });
  const refreshProfiles = () => {
    void client.invalidateQueries({ queryKey: ['execution-profiles', workspaceId] });
  };
  const apply = useMutation({
    mutationFn: (profile: S['ExecutionProfile']) =>
      api(`/execution/profiles/${profile.id}/apply?version=${profile.version}`, {
        method: 'POST',
        workspace: workspaceId,
      }),
    onSettled: refreshProfiles,
  });
  const revoke = useMutation({
    mutationFn: (profile: S['ExecutionProfile']) =>
      api(`/execution/profiles/${profile.id}/revoke?version=${profile.version}`, {
        method: 'POST',
        workspace: workspaceId,
      }),
    onSuccess: () => {
      refreshProfiles();
      void client.invalidateQueries({ queryKey: ['managed-run', workspaceId] });
    },
  });
  const profile = profiles.data?.items.find((value) => value.id === selected);
  const additionalOptions =
    profiles.data?.items
      .filter(
        (value) =>
          value.id !== selected &&
          value.state === 'READY' &&
          value.queryConnectionId === profile?.queryConnectionId &&
          value.queryCatalog.toLowerCase() !== profile?.queryCatalog.toLowerCase(),
      )
      .map((value) => ({
        value: value.id,
        label: `${value.name} · ${value.queryCatalog}`,
      })) ?? [];
  const mountsAvailable = additional.every((id) =>
    additionalOptions.some((option) => option.value === id),
  );
  const readyToExecute = profile?.state === 'READY' && mountsAvailable;

  return (
    <Page
      embedded
      title={initialAnalysis?.name ?? '工作空间查询'}
      subtitle={
        initialAnalysis
          ? 'SQL 已载入草稿。选择执行配置后运行，保存时可创建自己的分析。'
          : '选择执行配置运行 SQL，查看结果或保存分析。'
      }
      actions={
        <Space>
          <ManagedLibrary
            key={asset ?? 'editor'}
            workspaceId={workspaceId}
            sql={statement}
            maxRows={limit}
            disabled={running}
            onLoad={(sql, rows) => {
              execution.reset();
              selectProfile('');
              setStatement(sql);
              setLimit(rows);
            }}
          />
          <ExecutionProfileDialog
            workspaceId={workspaceId}
            onCreated={(id) => {
              selectProfile(id);
              refreshProfiles();
            }}
          />
        </Space>
      }
    >
      <ErrorNotice
        error={
          preview.error ??
          profiles.error ??
          apply.error ??
          revoke.error ??
          submit.error ??
          run.error ??
          results.error ??
          cancel.error ??
          download.error
        }
      />
      <Alert type="info" title="查询能访问的数据取决于所选执行配置在来源数据库的权限。" showIcon />
      {!mountsAvailable && (
        <Alert type="warning" title="有联查配置已变更，请检查所选来源后再执行。" showIcon />
      )}
      <Space wrap>
        <Select
          aria-label="执行配置"
          style={{ width: 300 }}
          placeholder="选择已验证执行配置"
          value={selected || undefined}
          disabled={running}
          options={profiles.data?.items
            .filter((value) => value.state !== 'REVOKED')
            .map((value) => ({
              value: value.id,
              label: `${value.name} · ${executionStates[value.state] ?? value.state}`,
            }))}
          onChange={selectProfile}
        />
        {(additionalOptions.length > 0 || additional.length > 0) && (
          <Select
            aria-label="联查来源"
            placeholder="联查来源（可选）"
            mode="multiple"
            maxCount={3}
            value={additional}
            options={additionalOptions}
            onChange={setAdditional}
            style={{ width: 260 }}
            disabled={running || profile?.state !== 'READY'}
          />
        )}
        <InputNumber
          aria-label="预览行数"
          min={1}
          max={1000}
          value={limit}
          onChange={(value) => setLimit(value ?? 500)}
          disabled={running}
        />
        <Button
          disabled={running || !readyToExecute || !statement.trim()}
          onClick={() => submit.mutate({ sql: statement, mode: 'EXPORT' })}
        >
          异步导出结果
        </Button>
        <Button disabled={!active || cancel.isPending} onClick={() => cancel.mutate()}>
          取消请求
        </Button>
        <Button
          disabled={running || !readyToExecute || !statement.trim()}
          onClick={() => submit.mutate({ sql: 'EXPLAIN ' + statement, mode: 'PREVIEW' })}
        >
          查看执行计划
        </Button>
      </Space>
      <SqlEditor
        value={statement}
        onChange={setStatement}
        workspaceId={workspaceId}
        profileId={selected || undefined}
        disabled={running}
        canExecute={readyToExecute}
        onExecute={(sql) => {
          if (!running && readyToExecute && sql.trim()) submit.mutate({ sql, mode: 'PREVIEW' });
        }}
      />
      {profile && (
        <details>
          <summary>连接与执行设置 · {executionStates[profile.state] ?? profile.state}</summary>
          <pre style={{ whiteSpace: 'pre-wrap' }}>{profile.plan}</pre>
          <p>{profile.message || '尚未应用并验证。请先完成执行服务的源只读身份和扩展配置。'}</p>
          <Space>
            <Button
              loading={apply.isPending}
              disabled={running || profile.state === 'REVOKED' || profile.state === 'APPLYING'}
              onClick={() => apply.mutate(profile)}
            >
              应用并验证新会话
            </Button>
            <Popconfirm
              title="撤销配置并拒绝其任务和结果访问？"
              onConfirm={() => revoke.mutate(profile)}
            >
              <Button danger disabled={profile.state === 'REVOKED'}>
                撤销执行配置
              </Button>
            </Popconfirm>
          </Space>
        </details>
      )}
      <ManagedRunResults state={execution} workspaceId={workspaceId} />
    </Page>
  );
}
