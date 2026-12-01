import { useState } from 'react';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { Button, Checkbox, Input, Modal, Space } from 'antd';
import { api } from '../../services/api';
import { ErrorNotice } from '../../components/Page';
import { AnalysisLibrary } from './AnalysisLibrary';
import type { SavedAnalysis } from '../../services/types';

export function ManagedLibrary({
  workspaceId,
  sql,
  maxRows,
  disabled,
  onLoad,
}: {
  workspaceId: string;
  sql: string;
  maxRows: number;
  disabled: boolean;
  onLoad: (sql: string, maxRows: number) => void;
}) {
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const [saving, setSaving] = useState(false);
  const [name, setName] = useState('');
  const [loaded, setLoaded] = useState<SavedAnalysis>();
  const [copy, setCopy] = useState(true);
  const save = useMutation({
    mutationFn: () =>
      api<SavedAnalysis>(`/analyses/saved${loaded && !copy ? '/' + loaded.id : ''}`, {
        method: loaded && !copy ? 'PUT' : 'POST',
        workspace: workspaceId,
        body: { name, sql, maxRows, version: loaded && !copy ? loaded.version : undefined },
      }),
    onSuccess: (document) => {
      setLoaded(document);
      setSaving(false);
      void client.invalidateQueries({ queryKey: ['analysis-library', workspaceId] });
      void client.invalidateQueries({ queryKey: ['team-analyses', workspaceId] });
    },
  });
  return (
    <>
      <Space>
        <Button disabled={disabled} onClick={() => setOpen(true)}>
          载入分析
        </Button>
        <Button
          disabled={disabled || !sql.trim()}
          onClick={() => {
            save.reset();
            setName(loaded?.name ?? '');
            setCopy(!loaded);
            setSaving(true);
          }}
        >
          保存分析
        </Button>
      </Space>
      <AnalysisLibrary
        workspaceId={workspaceId}
        open={open}
        onClose={() => setOpen(false)}
        onLoad={(value) => {
          setLoaded(value.saved);
          onLoad(value.sql, Math.min(1000, Math.max(1, value.maxRows)));
          setOpen(false);
        }}
      />
      <Modal
        title="保存 SQL 分析"
        open={saving}
        onCancel={() => setSaving(false)}
        onOk={() => save.mutate()}
        confirmLoading={save.isPending}
        okButtonProps={{ disabled: !name.trim() || name.length > 120 }}
        destroyOnHidden
      >
        <ErrorNotice error={save.error} />
        <p>保存 SQL 和预览行数。载入后选择执行配置再运行。更新共享分析会同步更新团队看到的内容。</p>
        <Input
          aria-label="受控分析名称"
          value={name}
          maxLength={120}
          onChange={(event) => setName(event.target.value)}
        />
        {loaded && (
          <Checkbox checked={copy} onChange={(event) => setCopy(event.target.checked)}>
            保存为新的私有副本
          </Checkbox>
        )}
      </Modal>
    </>
  );
}
