import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Button, Drawer, Input, Space, Table, Tabs, Tag, Typography } from 'antd';
import { api } from '../../services/api';
import type { PageSlice, QueryRun, SavedAnalysis } from '../../services/types';
import { ErrorNotice } from '../../components/Page';

export interface LoadedAnalysis {
  sql: string;
  maxRows: number;
  name: string;
  saved?: SavedAnalysis;
  runId?: string;
}
export function AnalysisLibrary({
  workspaceId,
  open,
  onClose,
  onLoad,
}: {
  workspaceId: string;
  open: boolean;
  onClose: () => void;
  onLoad: (value: LoadedAnalysis) => void;
}) {
  const [mode, setMode] = useState('saved');
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(1);
  const query = useQuery({
    queryKey: ['analysis-library', workspaceId, mode, search, page],
    enabled: open,
    queryFn: ({ signal }) =>
      api<PageSlice<QueryRun | SavedAnalysis>>(
        `/analyses/${mode === 'saved' ? 'saved' : 'history'}?search=${encodeURIComponent(search)}&page=${page}&size=20`,
        { workspace: workspaceId, signal },
      ),
  });
  return (
    <Drawer title="载入分析" width={920} open={open} onClose={onClose} destroyOnHidden>
      <Tabs
        activeKey={mode}
        onChange={(value) => {
          setMode(value);
          setSearch('');
          setPage(1);
        }}
        items={[
          { key: 'saved', label: '保存的分析' },
          { key: 'history', label: '我的查询历史' },
        ]}
      />
      <Input.Search
        aria-label="搜索分析"
        placeholder={mode === 'saved' ? '按分析名称搜索' : '按 SQL 内容搜索'}
        allowClear
        onSearch={(value) => {
          setSearch(value);
          setPage(1);
        }}
        style={{ marginBottom: 16 }}
      />
      <ErrorNotice error={query.error} />
      <Table<QueryRun | SavedAnalysis>
        rowKey="id"
        dataSource={query.data?.items}
        loading={query.isLoading}
        pagination={{
          current: page,
          total: query.data?.total,
          pageSize: 20,
          onChange: setPage,
          showSizeChanger: false,
          hideOnSinglePage: true,
        }}
        columns={[
          {
            title: mode === 'saved' ? '名称' : '状态',
            render: (_, item) =>
              'name' in item ? (
                item.name
              ) : (
                <Tag>
                  {
                    (
                      {
                        RUNNING: '执行中',
                        SUCCEEDED: '成功',
                        FAILED: '失败',
                        CANCELLED: '已取消',
                        INTERRUPTED: '已中断',
                      } as Record<string, string>
                    )[item.state]
                  }
                </Tag>
              ),
          },
          {
            title: 'SQL',
            render: (_, item) => (
              <Typography.Paragraph
                style={{ maxWidth: 360, marginBottom: 0, fontFamily: 'Consolas, monospace' }}
                ellipsis={{ rows: 2, expandable: true }}
              >
                {item.sql}
              </Typography.Paragraph>
            ),
          },
          {
            title: '时间',
            render: (_, item) =>
              new Date('updatedAt' in item ? item.updatedAt : item.startedAt).toLocaleString(),
          },
          {
            title: '操作',
            width: 210,
            render: (_, item) => (
              <Space wrap>
                <Button
                  type="link"
                  onClick={() =>
                    onLoad({
                      sql: item.sql,
                      maxRows: item.maxRows,
                      name: 'name' in item ? item.name : '历史查询',
                      saved: 'name' in item ? item : undefined,
                    })
                  }
                >
                  载入 SQL
                </Button>
                {'state' in item && item.state === 'SUCCEEDED' && (
                  <Button
                    type="link"
                    onClick={() =>
                      onLoad({
                        sql: item.sql,
                        maxRows: item.maxRows,
                        name: '历史结果',
                        runId: item.id,
                      })
                    }
                  >
                    查看预览
                  </Button>
                )}
              </Space>
            ),
          },
        ]}
      />
    </Drawer>
  );
}
