import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Button, Result, Table, Tag } from 'antd';
import { useAuth } from '../../app/auth';
import { date, ErrorNotice, Page, Panel, WorkspaceRequired } from '../../components/Page';
import type { AuditEvent } from '../../services/types';
import { auditQuery } from './queries';

export default function AuditPage() {
  const { workspace } = useAuth();
  const [page, setPage] = useState(1);
  const allowed = Boolean(workspace && workspace.role !== 'VIEWER');
  const query = useQuery(auditQuery(workspace?.id, page, 20, allowed));
  return (
    <Page
      title="审计日志"
      subtitle="查阅当前空间的资产、成员、配置和任务操作。"
      actions={allowed && <Button onClick={() => void query.refetch()}>刷新</Button>}
    >
      <WorkspaceRequired>
        {!allowed ? (
          <Result status="403" title="需要编辑者或所有者权限" />
        ) : (
          <>
            <ErrorNotice error={query.error} />
            <Panel title="工作空间操作记录" flush>
              <Table<AuditEvent>
                rowKey="id"
                dataSource={query.data?.items}
                loading={query.isLoading}
                scroll={{ x: 750 }}
                pagination={{
                  current: page,
                  total: query.data?.total,
                  pageSize: 20,
                  showSizeChanger: false,
                  hideOnSinglePage: true,
                  onChange: setPage,
                }}
                columns={[
                  { title: '操作时间', dataIndex: 'occurredAt', width: 190, render: date },
                  { title: '操作人', dataIndex: 'actorName', width: 130 },
                  {
                    title: '操作类型',
                    dataIndex: 'action',
                    width: 200,
                    render: (action) => <Tag>{action}</Tag>,
                  },
                  { title: '操作内容', dataIndex: 'summary' },
                ]}
              />
            </Panel>
          </>
        )}
      </WorkspaceRequired>
    </Page>
  );
}
