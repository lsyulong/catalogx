import { useQuery } from '@tanstack/react-query';
import { Button, Descriptions, Space, Table, Tag } from 'antd';
import { ErrorNotice, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';

type Checkpoint = components['schemas']['EngineCheckpoint'];
const checkpointStates: Record<Checkpoint['state'], { label: string; color: string }> = {
  SCHEDULED: { label: '等待调度', color: 'default' },
  WAITING_FOR_LOCK: { label: '等待其他实例释放锁', color: 'gold' },
  RUNNING: { label: '执行中', color: 'processing' },
  SUCCEEDED: { label: '执行成功', color: 'success' },
  FAILED: { label: '执行失败', color: 'error' },
};
const checkpointDate = new Intl.DateTimeFormat('zh-CN', {
  dateStyle: 'short',
  timeStyle: 'medium',
});

export function QueryEnginePanel() {
  const query = useQuery({
    queryKey: ['operations', 'query-engine'],
    queryFn: ({ signal }) =>
      api<components['schemas']['EngineSnapshot']>('/operations/query-engine', { signal }),
    refetchInterval: 15000,
    retry: false,
  });
  const data = query.data;
  return (
    <Panel
      title="SwanLake 运行指标"
      description="默认查询服务的会话、耗时和趋势计数。"
      actions={
        <Button loading={query.isFetching} onClick={() => void query.refetch()}>
          刷新指标
        </Button>
      }
    >
      <Space orientation="vertical" style={{ width: '100%' }}>
        <ErrorNotice error={query.error} />
        {data && (
          <Descriptions
            column={{ xs: 1, sm: 2 }}
            items={[
              {
                key: 'uptime',
                label: '运行时长',
                children: `${Math.floor(data.uptimeMs / 1000)} 秒`,
              },
              { key: 'sessions', label: '活跃会话', children: data.activeSessions },
              { key: 'queries', label: '累计查询', children: data.queries },
              { key: 'errors', label: '累计错误', children: data.errors },
              { key: 'slow', label: '慢查询数', children: data.slowQueries },
              {
                key: 'latency',
                label: '查询 P95 / P99',
                children: `${data.p95Ms} / ${data.p99Ms} 毫秒`,
              },
            ]}
          />
        )}
        {data?.checkpoints && (
          <Table<Checkpoint>
            title={() => <strong>DuckLake 检查点</strong>}
            scroll={{ x: 620 }}
            size="small"
            rowKey="database"
            dataSource={data.checkpoints}
            pagination={{ pageSize: 10, hideOnSinglePage: true }}
            locale={{ emptyText: '查询服务尚未配置检查点任务' }}
            columns={[
              { title: 'DuckLake 数据库', dataIndex: 'database' },
              {
                title: '调度状态',
                dataIndex: 'state',
                render: (_, row) => {
                  const state = checkpointStates[row.state];
                  return <Tag color={state.color}>{state.label}</Tag>;
                },
              },
              {
                title: '当前实例最近成功时间',
                dataIndex: 'lastSuccessAtMs',
                render: (_, row) =>
                  row.lastSuccessAtMs == null ? '—' : checkpointDate.format(row.lastSuccessAtMs),
              },
            ]}
          />
        )}
      </Space>
    </Panel>
  );
}
