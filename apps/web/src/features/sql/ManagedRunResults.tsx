import { Button, Empty, Space, Table, Tabs, Tag } from 'antd';
import { executionStates } from '../../components/Page';
import { ManagedRunHistory } from './ManagedRunHistory';
import { ResultChart } from './ResultChart';
import type { useManagedRun } from './useManagedRun';

export function ManagedRunResults({
  state,
  workspaceId,
}: {
  state: ReturnType<typeof useManagedRun>;
  workspaceId: string;
}) {
  const { id, page, setPage, selectRun, run, results, download, running, active } = state;
  return (
    <>
      {run.data && (
        <Space wrap>
          <Tag>{executionStates[run.data.state] ?? run.data.state}</Tag>
          <span>
            {run.data.rowCount} 行 · {run.data.byteCount} 字节
          </span>
          <span>{run.data.message}</span>
          {run.data.truncated && <Tag color="gold">结果已达到预算</Tag>}
          <span>
            {run.data.expiresAt ? `保留至 ${new Date(run.data.expiresAt).toLocaleString()}` : ''}
          </span>
          {run.data.mode === 'EXPORT' && (
            <Button
              disabled={!run.data.resultAvailable}
              loading={download.isPending}
              onClick={() => download.mutate()}
            >
              下载 CSV
            </Button>
          )}
        </Space>
      )}

      <Tabs
        items={[
          {
            key: 'results',
            label: '预览结果',
            children: (
              <Table
                rowKey={(_, index) => String(index)}
                scroll={{ x: true }}
                loading={results.isLoading || running}
                locale={{
                  emptyText: (
                    <Empty
                      image={Empty.PRESENTED_IMAGE_SIMPLE}
                      description={
                        id ? '当前任务没有可预览的结果' : '选择执行配置并运行 SQL 查看结果'
                      }
                    />
                  ),
                }}
                dataSource={results.data?.data.items}
                columns={results.data?.columns.map((column, index) => ({
                  title: column.name,
                  key: String(index),
                  render: (_, row: (string | null)[]) =>
                    row[index] === null ? (
                      <Tag>NULL</Tag>
                    ) : (
                      <span style={{ whiteSpace: 'pre-wrap' }}>{row[index]}</span>
                    ),
                }))}
                pagination={{
                  current: page,
                  total: results.data?.data.total,
                  pageSize: 50,
                  onChange: setPage,
                  hideOnSinglePage: true,
                  showSizeChanger: false,
                }}
              />
            ),
          },
          {
            key: 'chart',
            label: '可视化分析',
            children: results.data ? (
              <ResultChart key={`${id}:${page}`} result={results.data} />
            ) : (
              <Empty description="运行预览查询后，可选择维度和数值绘制图表" />
            ),
          },
          {
            key: 'history',
            label: '查询历史与结果',
            forceRender: true,
            children: (
              <ManagedRunHistory
                workspaceId={workspaceId}
                id={id}
                running={running}
                active={active}
                onSelect={selectRun}
              />
            ),
          },
        ]}
      />
    </>
  );
}
