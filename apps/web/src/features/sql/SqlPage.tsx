import { ManagedAnalysis } from './ManagedAnalysis';
import { OpenedAnalysis } from './OpenedAnalysis';
import { SqlEditor } from './SqlEditor';
import { useEffect, useRef, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  App,
  Button,
  Checkbox,
  Drawer,
  Input,
  InputNumber,
  Modal,
  Result,
  Select,
  Space,
  Table,
  Tabs,
  Tag,
} from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Page } from '../../components/Page';
import { api, downloadCsv } from '../../services/api';
import type {
  Asset,
  PageSlice,
  QueryExecution,
  QueryResult,
  QuerySession,
  SavedAnalysis,
} from '../../services/types';
import { AnalysisLibrary } from './AnalysisLibrary';
import type { LoadedAnalysis } from './AnalysisLibrary';
import { CatalogBindings } from './CatalogBindings';
import { ResultChart } from './ResultChart';
import { newDraft, restoreDrafts } from './drafts';
import type { SqlDraft } from './drafts';
import styles from '../../styles/console.module.css';

const examples = [
  { label: '连接检查', value: 'SELECT 1 AS ready' },
  { label: '当前时间', value: 'SELECT current_timestamp AS server_time' },
  { label: '预览示例序列', value: 'SELECT * FROM range(20)' },
  {
    label: '演示订单分析（需演示数据）',
    value:
      'SELECT region, COUNT(*) AS order_count, SUM(amount) AS revenue\nFROM demo.sales.orders\nGROUP BY region\nORDER BY revenue DESC',
  },
];
const states: Record<QueryExecution['state'], string> = {
  RUNNING: '执行中',
  SUCCEEDED: '已完成',
  FAILED: '未完成',
  CANCELLED: '已取消',
  INTERRUPTED: '已中断',
};
export default function SqlPage() {
  const { session, workspace } = useAuth();
  const [params] = useSearchParams();
  if (!session?.user.administrator || workspace?.role !== 'OWNER')
    return <Result status="403" title="需要平台管理员及工作空间所有者权限" />;
  const analysisId = params.get('analysis');
  const scope = workspace.id + ':' + session.user.id;
  return (
    <Page title="SQL 查询" subtitle="用 SwanLake 执行 SQL，查看结果和查询历史。">
      <Tabs
        key={analysisId ? scope + ':' + analysisId : scope}
        defaultActiveKey={!analysisId && params.get('asset') ? 'default' : 'managed'}
        items={[
          {
            key: 'managed',
            label: '工作空间连接',
            children: analysisId ? (
              <OpenedAnalysis analysisId={analysisId} workspaceId={workspace.id} />
            ) : (
              <ManagedAnalysis />
            ),
          },
          {
            key: 'default',
            label: '部署默认连接',
            children: (
              <SqlPanel
                key={workspace.id + session.user.id}
                workspaceId={workspace.id}
                actorId={session.user.id}
              />
            ),
          },
        ]}
      />
    </Page>
  );
}
function SqlPanel({ workspaceId, actorId }: { workspaceId: string; actorId: string }) {
  const client = useQueryClient();
  const { message, modal } = App.useApp();
  const [url] = useSearchParams();
  const storageKey = `catalogx.drafts.${actorId}.${workspaceId}`;
  const [drafts, setDrafts] = useState<SqlDraft[]>(() =>
    restoreDrafts(sessionStorage.getItem(storageKey)),
  );
  const [active, setActive] = useState(drafts[0].key);
  const draft = drafts.find((item) => item.key === active) ?? drafts[0];
  const [library, setLibrary] = useState(false);
  const [bindings, setBindings] = useState(false);
  const [browser, setBrowser] = useState(false);
  const [assetSearch, setAssetSearch] = useState('');
  const [saving, setSaving] = useState(false);
  const [saveName, setSaveName] = useState('');
  const [saveNew, setSaveNew] = useState(false);
  const [visual, setVisual] = useState('table');
  const previewHandled = useRef('');
  const id = draft.queryId;
  const key = ['query', workspaceId, id];
  function patch(changes: Partial<SqlDraft>, target = draft.key) {
    setDrafts((old) => old.map((item) => (item.key === target ? { ...item, ...changes } : item)));
  }
  useEffect(() => {
    sessionStorage.setItem(storageKey, JSON.stringify(drafts));
  }, [drafts, storageKey]);
  const execution = useQuery({
    queryKey: key,
    enabled: Boolean(id),
    queryFn: ({ signal }) =>
      api<QueryExecution>(`/queries/${id}`, { workspace: workspaceId, signal }),
    refetchInterval: (query) =>
      !query.state.error && query.state.data?.state === 'RUNNING' ? 750 : false,
    retry: false,
  });
  const results = useQuery({
    queryKey: ['query-results', workspaceId, id, draft.page],
    enabled: Boolean(execution.data?.state === 'SUCCEEDED' && execution.data.resultAvailable),
    queryFn: ({ signal }) =>
      api<QueryResult>(`/queries/${id}/results?page=${draft.page}&size=50`, {
        workspace: workspaceId,
        signal,
      }),
    retry: false,
  });
  const session = useQuery({
    queryKey: ['query-session', workspaceId],
    queryFn: ({ signal }) =>
      api<QuerySession>('/queries/session', { workspace: workspaceId, signal }),
    retry: false,
  });
  const assets = useQuery({
    queryKey: ['sql-assets', workspaceId, assetSearch],
    enabled: browser,
    queryFn: ({ signal }) =>
      api<PageSlice<Asset>>(`/assets?search=${encodeURIComponent(assetSearch)}&page=1&size=100`, {
        workspace: workspaceId,
        signal,
      }),
  });
  const run = useMutation({
    mutationFn: (value: SqlDraft) =>
      api<QueryExecution>('/queries', {
        method: 'POST',
        workspace: workspaceId,
        body: { sql: value.sql, maxRows: value.maxRows },
      }),
    onSuccess: (value, variables) => {
      patch({ queryId: value.id, page: 1 }, variables.key);
      client.setQueryData(['query', workspaceId, value.id], value);
      void client.invalidateQueries({ queryKey: ['analysis-library', workspaceId] });
      void client.invalidateQueries({ queryKey: ['query-session', workspaceId] });
    },
  });
  const cancel = useMutation({
    mutationFn: () =>
      api<QueryExecution>(`/queries/${id}`, { method: 'DELETE', workspace: workspaceId }),
    onSuccess: (value) => {
      client.setQueryData(key, value);
      void client.invalidateQueries({ queryKey: ['analysis-library', workspaceId] });
    },
  });
  const release = useMutation({
    mutationFn: () =>
      api<QuerySession>('/queries/session', { method: 'DELETE', workspace: workspaceId }),
    onSuccess: (value) => client.setQueryData(['query-session', workspaceId], value),
  });
  const exportFile = useMutation({ mutationFn: () => downloadCsv(id, workspaceId) });
  const save = useMutation({
    mutationFn: ({ value, name, copy }: { value: SqlDraft; name: string; copy: boolean }) =>
      api<SavedAnalysis>(
        value.saved && !copy ? `/analyses/saved/${value.saved.id}` : '/analyses/saved',
        {
          method: value.saved && !copy ? 'PUT' : 'POST',
          workspace: workspaceId,
          body: { name, sql: value.sql, maxRows: value.maxRows, version: value.saved?.version },
        },
      ),
    onSuccess: (value, variables) => {
      patch({ title: value.name, saved: value }, variables.value.key);
      setSaving(false);
      void client.invalidateQueries({ queryKey: ['analysis-library', workspaceId] });
      void message.success('分析已保存');
    },
  });
  function load(value: LoadedAnalysis) {
    if (running) {
      void message.info('请先等待或取消当前查询');
      return;
    }
    if (drafts.length >= 8) {
      void message.info('最多同时打开 8 个分析标签，请先关闭一个');
      return;
    }
    const next = {
      ...newDraft(),
      sql: value.sql,
      maxRows: value.maxRows,
      title: value.name,
      saved: value.saved,
      queryId: value.runId ?? '',
    };
    setDrafts((old) => [...old, next]);
    setActive(next.key);
    setLibrary(false);
    setBrowser(false);
  }
  const preview = useMutation({
    mutationFn: (assetId: string) =>
      api<{ sql: string; source: string }>('/analyses/preview', {
        method: 'POST',
        workspace: workspaceId,
        body: { assetId, maxRows: 100 },
      }),
    onSuccess: (value) => load({ sql: value.sql, maxRows: 100, name: '资产预览' }),
  });
  const assetId = url.get('asset');
  useEffect(() => {
    if (assetId && previewHandled.current !== assetId) {
      previewHandled.current = assetId;
      preview.mutate(assetId);
    }
  }, [assetId]);
  const running = run.isPending || (!execution.isError && execution.data?.state === 'RUNNING');
  function tab(action: 'add' | 'remove', target?: string) {
    if (running) return;
    if (action === 'add') {
      if (drafts.length >= 8) return;
      const next = newDraft();
      setDrafts((old) => [...old, next]);
      setActive(next.key);
    } else {
      if (drafts.length === 1) return;
      const remaining = drafts.filter((item) => item.key !== target);
      setDrafts(remaining);
      if (active === target) setActive(remaining[0].key);
    }
  }
  return (
    <Page
      embedded
      title="默认连接查询"
      subtitle="使用部署默认服务执行查询，目录资产需先配置查询映射。"
      actions={
        <Space>
          <Button disabled={running} onClick={() => setBindings(true)}>
            查询映射
          </Button>
          <Button disabled={running} onClick={() => setBrowser(true)}>
            浏览数据
          </Button>
          <Button disabled={running} onClick={() => setLibrary(true)}>
            载入分析
          </Button>
        </Space>
      }
    >
      <Alert
        type="info"
        showIcon
        title="管理员分析工作区"
        description="查询使用平台服务身份，按账号与空间隔离会话。预览上限为 1000 行 / 1 MiB，调用时限 15 秒，临时结果保留 5 分钟。"
        style={{ marginBottom: 16 }}
      />
      <Tabs
        type="editable-card"
        activeKey={draft.key}
        onChange={(value) => {
          if (!running) {
            setActive(value);
            setVisual('table');
            run.reset();
            cancel.reset();
            exportFile.reset();
          }
        }}
        onEdit={(target, action) => tab(action, typeof target === 'string' ? target : undefined)}
        items={drafts.map((item) => ({
          key: item.key,
          label: item.title,
          closable: drafts.length > 1 && !running,
        }))}
        hideAdd={running || drafts.length >= 8}
      />
      <Space wrap style={{ marginBottom: 14 }}>
        <Select
          aria-label="示例查询"
          placeholder="选择示例查询"
          style={{ width: 250 }}
          disabled={running}
          options={examples.map(({ label }, index) => ({ label, value: index }))}
          onChange={(index) => patch({ sql: examples[index].value })}
        />
        <span>预览行数</span>
        <InputNumber
          aria-label="预览行数"
          min={1}
          max={1000}
          value={draft.maxRows}
          onChange={(value) => patch({ maxRows: value ?? 500 })}
          disabled={running}
        />
        <Button
          aria-label="取消查询"
          disabled={execution.data?.state !== 'RUNNING' || execution.isError}
          loading={cancel.isPending}
          onClick={() => cancel.mutate()}
        >
          取消查询
        </Button>
        <Button
          disabled={running || !draft.sql.trim()}
          onClick={() => {
            save.reset();
            setSaveName(draft.title);
            setSaveNew(false);
            setSaving(true);
          }}
        >
          保存分析
        </Button>
        <Button
          disabled={!execution.data?.resultAvailable || running}
          loading={exportFile.isPending}
          onClick={() => exportFile.mutate()}
        >
          导出 CSV
        </Button>
        <Tag>
          {session.data?.open ? (session.data.busy ? '会话执行中' : '会话已连接') : '会话未建立'}
        </Tag>
        <Button
          type="text"
          disabled={!session.data?.open || running}
          loading={release.isPending}
          onClick={() =>
            modal.confirm({
              title: '释放当前分析会话？',
              content: '临时对象与事务状态可能丢失。上游会话记录由引擎空闲清理回收。',
              onOk: () => release.mutateAsync(),
            })
          }
        >
          释放会话
        </Button>
      </Space>
      <SqlEditor
        value={draft.sql}
        onChange={(value) => patch({ sql: value })}
        workspaceId={workspaceId}
        disabled={running}
        onExecute={(statement) => {
          if (!running && statement.trim()) {
            cancel.reset();
            exportFile.reset();
            run.mutate({ ...draft, sql: statement });
          }
        }}
      />
      <ErrorNotice
        error={
          run.error ??
          execution.error ??
          results.error ??
          cancel.error ??
          exportFile.error ??
          preview.error ??
          release.error
        }
      />
      {execution.data && (
        <Space wrap style={{ marginBottom: 14 }}>
          <Tag
            color={
              execution.data.state === 'SUCCEEDED'
                ? 'green'
                : execution.data.state === 'RUNNING'
                  ? 'blue'
                  : 'default'
            }
          >
            {states[execution.data.state]}
          </Tag>
          <span>预览 {execution.data.rowCount} 行</span>
          {execution.data.message && <span>{execution.data.message}</span>}
          {execution.data.truncated && <Tag color="gold">已达到预览上限</Tag>}
          {execution.data.expiresAt && (
            <small>结果保留至 {new Date(execution.data.expiresAt).toLocaleTimeString()}</small>
          )}
        </Space>
      )}
      {execution.data?.state === 'SUCCEEDED' && !execution.data.resultAvailable && (
        <Alert
          type="warning"
          title="此查询的临时结果已过期或进程已重启"
          description="SQL 和历史记录仍然保留，可以重新执行。"
          style={{ marginBottom: 16 }}
        />
      )}
      {results.data && (
        <Tabs
          activeKey={visual}
          onChange={setVisual}
          items={[
            { key: 'table', label: '结果表' },
            { key: 'chart', label: '图表预览' },
          ]}
        />
      )}
      {visual === 'chart' && results.data ? (
        <ResultChart key={id + draft.page} result={results.data} />
      ) : (
        <div className={styles.tableCard}>
          <Table<(string | null)[]>
            size="small"
            scroll={{ x: 'max-content' }}
            loading={results.isFetching || running}
            rowKey={(_, index) => `${draft.page}-${index}`}
            dataSource={results.data?.data.items}
            pagination={{
              current: draft.page,
              total: results.data?.data.total,
              pageSize: 50,
              showSizeChanger: false,
              hideOnSinglePage: true,
              onChange: (page) => patch({ page }),
            }}
            columns={results.data?.columns.map((column, index) => ({
              title: (
                <span>
                  {column.name}
                  <small className={styles.muted} style={{ display: 'block' }}>
                    {column.type}
                  </small>
                </span>
              ),
              key: index,
              dataIndex: index,
              render: (value: string | null) =>
                value === null ? (
                  <span className={styles.muted}>NULL</span>
                ) : (
                  <span
                    style={{
                      whiteSpace: 'pre-wrap',
                      overflowWrap: 'anywhere',
                      maxWidth: 400,
                      display: 'inline-block',
                    }}
                  >
                    {value}
                  </span>
                ),
            }))}
            locale={{
              emptyText:
                execution.data?.state === 'SUCCEEDED'
                  ? '查询已完成，没有可显示的预览数据'
                  : execution.data?.state === 'FAILED'
                    ? '查询未完成，请检查 SQL 和服务连接'
                    : '执行查询后在这里查看结果',
            }}
          />
        </div>
      )}
      <AnalysisLibrary
        workspaceId={workspaceId}
        open={library}
        onClose={() => setLibrary(false)}
        onLoad={load}
      />
      <CatalogBindings
        workspaceId={workspaceId}
        open={bindings}
        onClose={() => setBindings(false)}
      />
      <Drawer title="已登记的数据表" width={740} open={browser} onClose={() => setBrowser(false)}>
        <p>仅为带有效来源和查询映射的表生成预览 SQL，不自动执行。</p>
        <Input.Search
          placeholder="搜索资产"
          onSearch={setAssetSearch}
          style={{ marginBottom: 16 }}
        />
        <ErrorNotice error={assets.error ?? preview.error} />
        <Table<Asset>
          rowKey="id"
          dataSource={assets.data?.items.filter((item) => item.kind === 'TABLE')}
          loading={assets.isLoading}
          pagination={{ pageSize: 10, hideOnSinglePage: true, showSizeChanger: false }}
          columns={[
            { title: '名称', dataIndex: 'name' },
            { title: '完整名称', dataIndex: 'qualifiedName' },
            {
              title: '操作',
              render: (_, item) => (
                <Button
                  disabled={!item.source || drafts.length >= 8}
                  loading={preview.isPending && preview.variables === item.id}
                  onClick={() => preview.mutate(item.id)}
                >
                  生成预览 SQL
                </Button>
              ),
            },
          ]}
        />
      </Drawer>
      <Modal
        title="保存分析"
        open={saving}
        onCancel={() => setSaving(false)}
        footer={null}
        destroyOnHidden
      >
        <Input
          aria-label="分析名称"
          value={saveName}
          maxLength={120}
          onChange={(event) => setSaveName(event.target.value)}
          placeholder="分析名称"
        />
        {draft.saved && (
          <Checkbox
            style={{ marginTop: 12 }}
            checked={saveNew}
            onChange={(event) => setSaveNew(event.target.checked)}
          >
            保存为新分析
          </Checkbox>
        )}
        <ErrorNotice error={save.error} />
        <Button
          type="primary"
          style={{ marginTop: 16 }}
          disabled={!saveName.trim()}
          loading={save.isPending}
          onClick={() => save.mutate({ value: draft, name: saveName, copy: saveNew })}
        >
          保存
        </Button>
      </Modal>
    </Page>
  );
}
