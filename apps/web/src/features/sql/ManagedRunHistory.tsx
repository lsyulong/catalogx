import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Button, Select, Space, Table } from 'antd';
import { executionStates } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
import styles from '../../styles/console.module.css';

type S = components['schemas'];
interface Props {
  workspaceId: string;
  id: string;
  running: boolean;
  active: boolean;
  onSelect: (id: string) => void;
}

export function ManagedRunHistory({ workspaceId, id, running, active, onSelect }: Props) {
  const [historyPage, setHistoryPage] = useState(1);
  const [historyState, setHistoryState] = useState<string>();
  const [since, setSince] = useState<string>();
  const history = useQuery({
    queryKey: ['managed-history', workspaceId, historyPage, historyState, since],
    queryFn: ({ signal }) =>
      api<S['ManagedRunPage']>(
        `/execution/runs?page=${historyPage}${historyState ? '&state=' + encodeURIComponent(historyState) : ''}${since ? '&since=' + encodeURIComponent(since) : ''}`,
        { workspace: workspaceId, signal },
      ),
    refetchInterval: active ? 2000 : false,
  });
  return (
    <div className={styles.stack}>
      <Space wrap>
        <Select
          aria-label="历史任务状态"
          placeholder="所有任务状态"
          allowClear
          value={historyState}
          style={{ width: 180 }}
          options={[
            'QUEUED',
            'RUNNING',
            'SUCCEEDED',
            'FAILED',
            'CANCELLED',
            'INTERRUPTED',
            'EXPIRED',
          ].map((value) => ({ value, label: executionStates[value] ?? value }))}
          onChange={(value) => {
            setHistoryState(value);
            setHistoryPage(1);
          }}
        />
        <Select
          aria-label="历史时间范围"
          placeholder="全部时间"
          allowClear
          style={{ width: 160 }}
          options={[
            { value: 1, label: '最近一天' },
            { value: 7, label: '最近一周' },
            { value: 30, label: '最近一月' },
          ]}
          onChange={(value) => {
            setSince(value ? new Date(Date.now() - value * 86400000).toISOString() : undefined);
            setHistoryPage(1);
          }}
        />
      </Space>
      <Table
        rowKey="id"
        dataSource={history.data?.items}
        pagination={{
          current: historyPage,
          total: history.data?.total,
          pageSize: 20,
          onChange: setHistoryPage,
          hideOnSinglePage: true,
          showSizeChanger: false,
        }}
        columns={[
          { title: '提交时间', dataIndex: 'createdAt' },
          {
            title: '状态',
            dataIndex: 'state',
            render: (state: string) => executionStates[state] ?? state,
          },
          { title: '模式', dataIndex: 'mode' },
          { title: '行数', dataIndex: 'rowCount' },
          { title: '字节', dataIndex: 'byteCount' },
          {
            title: '总耗时',
            render: (_, item: S['ManagedRun']) =>
              item.finishedAt
                ? `${Math.max(0, Date.parse(item.finishedAt) - Date.parse(item.createdAt))} ms`
                : '—',
          },
          {
            title: '操作',
            render: (_, item: S['ManagedRun']) => (
              <Button disabled={running && id !== item.id} onClick={() => onSelect(item.id)}>
                查看
              </Button>
            ),
          },
        ]}
      />
    </div>
  );
}
