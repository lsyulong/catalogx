import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Button, Input, Modal, Select, Table, Tag } from 'antd';
import { ErrorNotice } from '../../components/Page';
import { api } from '../../services/api';
import type { MetadataJournal, PageSlice } from '../../services/types';
import { operationTitle } from './operation-names';

export function CatalogJournal({
  workspaceId,
  enabled,
}: {
  workspaceId?: string;
  enabled: boolean;
}) {
  const [journalPage, setJournalPage] = useState(1);
  const [resolution, setResolution] = useState<MetadataJournal>();
  const [resolvedState, setResolvedState] = useState('SUCCEEDED');
  const [note, setNote] = useState('');
  const journal = useQuery({
    queryKey: ['metadata-journal', workspaceId, journalPage],
    enabled: enabled,
    queryFn: ({ signal }) =>
      api<PageSlice<MetadataJournal>>(`/catalog/journal?page=${journalPage}&size=20`, {
        workspace: workspaceId,
        signal,
      }),
  });
  const resolve = useMutation({
    mutationFn: () =>
      api(`/catalog/journal/${resolution!.id}/resolve`, {
        method: 'POST',
        workspace: workspaceId,
        body: { state: resolvedState, message: note },
      }),
    onSuccess: () => {
      setResolution(undefined);
      void journal.refetch();
    },
  });
  return (
    <>
      <ErrorNotice error={journal.error} />
      <Button style={{ marginBottom: 12 }} onClick={() => void journal.refetch()}>
        刷新记录
      </Button>
      <Table<MetadataJournal>
        rowKey="id"
        loading={journal.isLoading}
        dataSource={journal.data?.items}
        pagination={{
          current: journalPage,
          total: journal.data?.total,
          pageSize: 20,
          onChange: setJournalPage,
          hideOnSinglePage: true,
          showSizeChanger: false,
        }}
        columns={[
          { title: '操作', dataIndex: 'operationId', render: operationTitle },
          {
            title: '状态',
            dataIndex: 'state',
            render: (state) => (
              <Tag
                color={state === 'SUCCEEDED' ? 'green' : state === 'UNKNOWN' ? 'gold' : 'default'}
              >
                {
                  (
                    {
                      PENDING: '等待确认',
                      SUCCEEDED: '成功',
                      FAILED: '失败',
                      UNKNOWN: '结果待核对',
                    } as Record<string, string>
                  )[state]
                }
              </Tag>
            ),
          },
          {
            title: '提交时间',
            dataIndex: 'startedAt',
            render: (value) => new Date(value).toLocaleString(),
          },
          { title: '说明', dataIndex: 'message' },
          {
            title: '操作',
            render: (_, row) =>
              ['UNKNOWN', 'PENDING'].includes(row.state) ? (
                <Button
                  onClick={() => {
                    setResolution(row);
                    setNote('');
                    resolve.reset();
                  }}
                >
                  核对结果
                </Button>
              ) : (
                '—'
              ),
          },
        ]}
      />
      <Modal
        title="确认上游实际结果"
        open={Boolean(resolution)}
        footer={null}
        onCancel={() => setResolution(undefined)}
        destroyOnHidden
      >
        <p>请先在上游核对实际对象状态。提交不足 30 秒的待确认操作暂不能人工确认。</p>
        <Select
          aria-label="核对后状态"
          value={resolvedState}
          onChange={setResolvedState}
          options={[
            { label: '实际已成功', value: 'SUCCEEDED' },
            { label: '实际未成功', value: 'FAILED' },
          ]}
          style={{ width: '100%', marginBottom: 12 }}
        />
        <Input.TextArea
          aria-label="核对说明"
          value={note}
          maxLength={200}
          onChange={(event) => setNote(event.target.value)}
          placeholder="填写核对依据"
        />
        <ErrorNotice error={resolve.error} />
        <Button
          style={{ marginTop: 12 }}
          type="primary"
          disabled={note.trim().length < 3}
          loading={resolve.isPending}
          onClick={() => resolve.mutate()}
        >
          提交核对结果
        </Button>
      </Modal>
    </>
  );
}
