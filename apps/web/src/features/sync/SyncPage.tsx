import { ScanSettings, ScanProgress } from './StagedScan';
import { useState } from 'react';
import { Link } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  App,
  Button,
  Checkbox,
  Descriptions,
  Drawer,
  Form,
  Input,
  InputNumber,
  Modal,
  Popconfirm,
  Result,
  Select,
  Space,
  Table,
  Tabs,
  Tag,
} from 'antd';
import { useAuth } from '../../app/auth';
import { date, ErrorNotice, KindTag, kinds, Page } from '../../components/Page';
import { api } from '../../services/api';
import type { PageSlice, SyncTask, SyncTaskInput, SyncRun, SyncChange } from '../../services/types';

const states: Record<SyncRun['state'], string> = {
  SCANNING: '扫描中',
  READY: '待确认',
  APPLIED: '已确认',
  FAILED: '失败',
  CANCELLED: '已取消',
  INTERRUPTED: '已中断',
};
const actions: Record<SyncChange['action'], string> = {
  NEW: '新增登记',
  UPDATED: '来源更新',
  UNCHANGED: '无变化',
  MISSING: '来源缺失',
  CONFLICT: '同名冲突',
};
export default function SyncPage() {
  const { session, workspace } = useAuth();
  if (!session?.user.administrator || workspace?.role !== 'OWNER')
    return <Result status="403" title="需要平台管理员及工作空间所有者权限" />;
  return <SyncPanel workspaceId={workspace.id} />;
}
function SyncPanel({ workspaceId }: { workspaceId: string }) {
  const client = useQueryClient();
  const { message } = App.useApp();
  const [mode, setMode] = useState('tasks');
  const [page, setPage] = useState(1);
  const [runPage, setRunPage] = useState(1);
  const [editing, setEditing] = useState<SyncTask | null | undefined>();
  const [selected, setSelected] = useState<string>();
  const [form] = Form.useForm<SyncTaskInput>();
  const tasks = useQuery({
    queryKey: ['sync-tasks', workspaceId, page],
    queryFn: ({ signal }) =>
      api<PageSlice<SyncTask>>(`/sync/tasks?page=${page}&size=20`, {
        workspace: workspaceId,
        signal,
      }),
  });
  const runs = useQuery({
    queryKey: ['sync-runs', workspaceId, runPage],
    queryFn: ({ signal }) =>
      api<PageSlice<SyncRun>>(`/sync/runs?page=${runPage}&size=20`, {
        workspace: workspaceId,
        signal,
      }),
    refetchInterval: (query) =>
      query.state.data?.items.some((r) => r.state === 'SCANNING') ? 1500 : false,
  });
  function refresh() {
    void client.invalidateQueries({ queryKey: ['sync-tasks', workspaceId] });
    void client.invalidateQueries({ queryKey: ['sync-runs', workspaceId] });
    void client.invalidateQueries({ queryKey: ['audit', workspaceId] });
  }
  const save = useMutation({
    mutationFn: (value: SyncTaskInput) =>
      api<SyncTask>(editing ? `/sync/tasks/${editing.id}` : '/sync/tasks', {
        method: editing ? 'PUT' : 'POST',
        workspace: workspaceId,
        body: { ...value, version: editing?.version },
      }),
    onSuccess: () => {
      setEditing(undefined);
      refresh();
      void message.success('同步任务已保存');
    },
  });
  const start = useMutation({
    mutationFn: (id: string) =>
      api<SyncRun>(`/sync/tasks/${id}/runs`, { method: 'POST', workspace: workspaceId }),
    onSuccess: (value) => {
      setSelected(value.id);
      refresh();
    },
  });
  const remove = useMutation({
    mutationFn: (task: SyncTask) =>
      api(`/sync/tasks/${task.id}?version=${task.version}`, {
        method: 'DELETE',
        workspace: workspaceId,
      }),
    onSuccess: refresh,
  });
  function edit(value: SyncTask | null) {
    save.reset();
    form.resetFields();
    form.setFieldsValue(
      value ?? {
        name: '',
        metalake: 'catalogx',
        catalog: '',
        schema: '',
        kinds: ['TABLE'],
        intervalSeconds: 0,
        enabled: true,
      },
    );
    setEditing(value);
  }
  return (
    <Page
      title="数据源同步"
      subtitle="扫描来源 Schema，确认变更后更新工作空间的登记和来源状态。"
      actions={
        <Space>
          <Button onClick={refresh}>刷新</Button>
          <Button type="primary" onClick={() => edit(null)}>
            新建同步任务
          </Button>
        </Space>
      }
    >
      <details className="workflow-help">
        <summary>同步规则与扫描限制</summary>
        <p>
          每个任务面向一个 Schema，标准扫描最多 500 项、120
          秒。定时扫描只生成差异，确认后才更新来源状态并登记新增资产；本地业务描述会保留，来源缺失不会删除已登记资产。更大目录可配置分批扫描。
        </p>
      </details>
      <ErrorNotice error={tasks.error ?? runs.error ?? start.error ?? remove.error} />
      <Tabs
        activeKey={mode}
        onChange={setMode}
        items={[
          { key: 'tasks', label: '同步任务' },
          { key: 'runs', label: '执行历史' },
        ]}
      />
      {mode === 'tasks' ? (
        <Table<SyncTask>
          rowKey="id"
          loading={tasks.isLoading}
          dataSource={tasks.data?.items}
          pagination={{
            current: page,
            total: tasks.data?.total,
            pageSize: 20,
            onChange: setPage,
            showSizeChanger: false,
            hideOnSinglePage: true,
          }}
          scroll={{ x: 980 }}
          columns={[
            { title: '任务', dataIndex: 'name' },
            {
              title: '扫描范围',
              render: (_, row) => (
                <code>
                  {row.metalake}.{row.catalog}.{row.schema}
                </code>
              ),
            },
            {
              title: '资产类型',
              render: (_, row) => row.kinds.map((kind) => <KindTag key={kind} kind={kind} />),
            },
            {
              title: '计划',
              render: (_, row) => (
                <>
                  {!row.enabled ? (
                    <Tag>已停用</Tag>
                  ) : row.intervalSeconds ? (
                    <>
                      <Tag color="blue">
                        每{' '}
                        {row.intervalSeconds % 60 === 0
                          ? `${row.intervalSeconds / 60} 分钟`
                          : `${row.intervalSeconds} 秒`}
                      </Tag>
                      <small>{date(row.nextScanAt)}</small>
                    </>
                  ) : (
                    <Tag>仅手动</Tag>
                  )}
                </>
              ),
            },
            {
              title: '操作',
              render: (_, row) => (
                <Space>
                  <Button
                    type="link"
                    disabled={!row.enabled}
                    loading={start.isPending && start.variables === row.id}
                    onClick={() => start.mutate(row.id)}
                  >
                    扫描差异
                  </Button>
                  <ScanSettings workspaceId={workspaceId} taskId={row.id} />
                  <Button type="link" onClick={() => edit(row)}>
                    编辑
                  </Button>
                  <Popconfirm
                    title="删除此同步任务？"
                    description="执行记录会保留；有未完成运行时不能删除。"
                    onConfirm={() => remove.mutateAsync(row).catch(() => undefined)}
                  >
                    <Button type="link" danger>
                      删除
                    </Button>
                  </Popconfirm>
                </Space>
              ),
            },
          ]}
        />
      ) : (
        <Table<SyncRun>
          scroll={{ x: 1000 }}
          rowKey="id"
          loading={runs.isLoading}
          dataSource={runs.data?.items}
          pagination={{
            current: runPage,
            total: runs.data?.total,
            pageSize: 20,
            onChange: setRunPage,
            showSizeChanger: false,
            hideOnSinglePage: true,
          }}
          columns={[
            { title: '开始时间', dataIndex: 'startedAt', render: date },
            {
              title: '状态',
              render: (_, row) => (
                <Tag
                  color={
                    row.state === 'READY'
                      ? 'gold'
                      : row.state === 'APPLIED'
                        ? 'green'
                        : row.state === 'FAILED'
                          ? 'red'
                          : undefined
                  }
                >
                  {states[row.state]}
                </Tag>
              ),
            },
            {
              title: '差异',
              render: (_, row) =>
                `新增 ${row.newCount} · 更新 ${row.updatedCount} · 缺失 ${row.missingCount} · 冲突 ${row.conflictCount}`,
            },
            { title: '说明', dataIndex: 'message' },
            {
              title: '操作',
              render: (_, row) => (
                <Button type="link" onClick={() => setSelected(row.id)}>
                  查看差异
                </Button>
              ),
            },
          ]}
        />
      )}
      <Modal
        okText="保存任务"
        title={editing ? '编辑同步任务' : '新建同步任务'}
        open={editing !== undefined}
        onCancel={() => setEditing(undefined)}
        onOk={() => form.submit()}
        confirmLoading={save.isPending}
        destroyOnHidden
      >
        <ErrorNotice error={save.error} />
        <Form form={form} layout="vertical" onFinish={(value) => save.mutate(value)}>
          <Form.Item
            name="name"
            label="任务名称"
            rules={[{ required: true, max: 120, whitespace: true }]}
          >
            <Input />
          </Form.Item>
          {(['metalake', 'catalog', 'schema'] as const).map((name) => (
            <Form.Item
              key={name}
              name={name}
              label={name === 'catalog' ? '数据目录' : name === 'schema' ? 'Schema' : 'Metalake'}
              rules={[{ required: true, max: 128, whitespace: true }]}
            >
              <Input />
            </Form.Item>
          ))}
          <Form.Item
            name="kinds"
            label="资产类型"
            rules={[{ required: true, type: 'array', min: 1 }]}
          >
            <Select
              mode="multiple"
              options={['TABLE', 'FILESET', 'TOPIC', 'MODEL'].map((value) => ({
                value,
                label: kinds[value],
              }))}
            />
          </Form.Item>
          <Form.Item
            name="intervalSeconds"
            label="扫描周期（秒，0 为仅手动；定时最短 300 秒）"
            rules={[
              { required: true },
              {
                validator: (_, value) =>
                  value === 0 || (Number.isInteger(value) && value >= 300 && value <= 86400)
                    ? Promise.resolve()
                    : Promise.reject(new Error('请输入 0 或 300–86400 的整数')),
              },
            ]}
          >
            <InputNumber min={0} max={86400} precision={0} style={{ width: '100%' }} />
          </Form.Item>
          <Form.Item name="enabled" valuePropName="checked">
            <Checkbox>启用此任务</Checkbox>
          </Form.Item>
          <p>
            保存修改后，自动扫描使用当前操作账号。执行期间会持续核对管理员身份及空间所有者权限；失效时停止并暂停自动任务。
          </p>
        </Form>
      </Modal>
      {selected && (
        <RunDetails
          key={selected}
          workspaceId={workspaceId}
          id={selected}
          onClose={() => {
            setSelected(undefined);
            refresh();
          }}
          onChange={refresh}
        />
      )}
    </Page>
  );
}
function RunDetails({
  workspaceId,
  id,
  onClose,
  onChange,
}: {
  workspaceId: string;
  id: string;
  onClose: () => void;
  onChange: () => void;
}) {
  const client = useQueryClient();
  const [page, setPage] = useState(1);
  const [filter, setFilter] = useState<SyncChange['action']>();
  const run = useQuery({
    queryKey: ['sync-run', workspaceId, id],
    queryFn: ({ signal }) => api<SyncRun>(`/sync/runs/${id}`, { workspace: workspaceId, signal }),
    refetchInterval: (q) => (q.state.data?.state === 'SCANNING' ? 1000 : false),
    retry: false,
  });
  const changes = useQuery({
    queryKey: ['sync-changes', workspaceId, id, page, filter],
    enabled: !!run.data && run.data.state !== 'SCANNING',
    queryFn: ({ signal }) =>
      api<PageSlice<SyncChange>>(
        `/sync/runs/${id}/changes?page=${page}&size=20${filter ? `&action=${filter}` : ''}`,
        {
          workspace: workspaceId,
          signal,
        },
      ),
  });
  const mutate = useMutation({
    mutationFn: (operation: 'apply' | 'cancel') =>
      api<SyncRun>(`/sync/runs/${id}/${operation}`, { method: 'POST', workspace: workspaceId }),
    onSuccess: (value) => {
      client.setQueryData(['sync-run', workspaceId, id], value);
      void client.invalidateQueries({ queryKey: ['assets', workspaceId] });
      void client.invalidateQueries({ queryKey: ['sql-assets', workspaceId] });
      void client.invalidateQueries({ queryKey: ['observation', workspaceId] });
      onChange();
    },
  });
  return (
    <Drawer title="扫描与差异确认" open onClose={onClose} width={1080}>
      <ErrorNotice error={run.error ?? changes.error ?? mutate.error} />
      {run.data && (
        <>
          <ScanProgress
            workspaceId={workspaceId}
            runId={id}
            state={run.data.state}
            onChange={() => {
              void run.refetch();
              onChange();
            }}
          />
          <Descriptions
            column={2}
            items={[
              { key: 'id', label: '运行编号', children: <code>{id}</code> },
              { key: 'state', label: '状态', children: states[run.data.state] },
              { key: 'start', label: '扫描开始', children: date(run.data.startedAt) },
              {
                key: 'count',
                label: '统计',
                children: `新增 ${run.data.newCount} / 更新 ${run.data.updatedCount} / 缺失 ${run.data.missingCount} / 冲突 ${run.data.conflictCount}`,
              },
            ]}
          />
          {run.data.message && (
            <Alert type="warning" title={run.data.message} style={{ marginBottom: 16 }} />
          )}
          {run.data.conflictCount > 0 && (
            <Alert
              type="error"
              title="存在同名来源冲突"
              description="请在资产目录检查同名登记，或在上游调整名称。处理后丢弃此差异，重新扫描；有冲突的计划不能确认。"
              style={{ marginBottom: 16 }}
            />
          )}
          <Space style={{ margin: '16px 0' }}>
            <Popconfirm
              title="确认这些差异？"
              okText="确认同步"
              description="本次会登记新增对象并记录来源状态。已有资产和业务描述会保留。"
              onConfirm={() => mutate.mutateAsync('apply').catch(() => undefined)}
            >
              <Button
                type="primary"
                disabled={run.data.state !== 'READY' || run.data.conflictCount > 0}
                loading={mutate.isPending}
              >
                确认登记与更新
              </Button>
            </Popconfirm>
            <Popconfirm
              title="取消扫描或丢弃此差异？"
              onConfirm={() => mutate.mutateAsync('cancel').catch(() => undefined)}
            >
              <Button
                danger
                disabled={!['SCANNING', 'READY'].includes(run.data.state)}
                loading={mutate.isPending}
              >
                取消 / 丢弃
              </Button>
            </Popconfirm>
            <Button
              onClick={() => {
                void run.refetch();
                void changes.refetch();
              }}
            >
              刷新
            </Button>
          </Space>
          <Table<SyncChange>
            rowKey="id"
            loading={run.data.state === 'SCANNING' || changes.isLoading}
            dataSource={changes.data?.items}
            scroll={{ x: 900 }}
            pagination={{
              current: page,
              total: changes.data?.total,
              pageSize: 20,
              onChange: setPage,
              showSizeChanger: false,
              hideOnSinglePage: true,
            }}
            title={() => (
              <Space>
                差异类型筛选
                <Select
                  allowClear
                  placeholder="全部差异"
                  value={filter}
                  style={{ width: 150 }}
                  onChange={(value) => {
                    setFilter(value);
                    setPage(1);
                  }}
                  options={Object.entries(actions).map(([value, label]) => ({ value, label }))}
                />
              </Space>
            )}
            columns={[
              {
                title: '差异',
                render: (_, row) => (
                  <Tag
                    color={
                      row.action === 'CONFLICT'
                        ? 'red'
                        : row.action === 'MISSING'
                          ? 'gold'
                          : row.action === 'NEW'
                            ? 'green'
                            : 'blue'
                    }
                  >
                    {actions[row.action]}
                  </Tag>
                ),
              },
              { title: '资产', dataIndex: 'name' },
              { title: '类型', render: (_, row) => <KindTag kind={row.kind} /> },
              {
                title: '名称与来源',
                render: (_, row) => (
                  <>
                    <div>
                      <Link to={`/assets?search=${encodeURIComponent(row.qualifiedName)}`}>
                        {row.qualifiedName}
                      </Link>
                    </div>
                    <small style={{ overflowWrap: 'anywhere' }}>{row.source}</small>
                  </>
                ),
              },
              { title: '上游描述', dataIndex: 'description', ellipsis: true },
              { title: '说明', dataIndex: 'reason', width: 220 },
            ]}
          />
        </>
      )}
    </Drawer>
  );
}
