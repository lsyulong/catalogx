import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { App, Button, Modal, Select } from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice } from '../../components/Page';
import { api } from '../../services/api';
import type { Member, Ownership } from '../../services/types';

export function OwnershipTransfer() {
  const auth = useAuth();
  const client = useQueryClient();
  const { message } = App.useApp();
  const [open, setOpen] = useState(false);
  const [target, setTarget] = useState<string>();
  const workspace = auth.workspace?.id;
  const ownership = useQuery({
    queryKey: ['ownership', workspace],
    enabled: open && !!workspace,
    queryFn: ({ signal }) => api<Ownership>('/workspaces/ownership', { workspace, signal }),
  });
  const members = useQuery({
    queryKey: ['ownership-members', workspace],
    enabled: open && !!workspace,
    queryFn: ({ signal }) => api<Member[]>('/members', { workspace, signal }),
  });
  const transfer = useMutation({
    mutationFn: () =>
      api<Ownership>('/workspaces/ownership', {
        method: 'PUT',
        workspace,
        body: { targetUserId: target, version: ownership.data?.version },
      }),
    onSuccess: async () => {
      setOpen(false);
      await auth.refreshSession();
      void client.invalidateQueries({ queryKey: ['members', workspace] });
      void client.invalidateQueries({ queryKey: ['ownership', workspace] });
      void client.invalidateQueries({ queryKey: ['audit', workspace] });
      void message.success('所有权已交接，你保留编辑者权限');
    },
  });
  return (
    <>
      <Button
        style={{ alignSelf: 'flex-start' }}
        onClick={() => {
          transfer.reset();
          setTarget(undefined);
          setOpen(true);
        }}
      >
        转移工作空间所有权
      </Button>
      <Modal
        title="转移工作空间所有权"
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => transfer.mutate()}
        okText="确认交接所有权"
        okButtonProps={{ disabled: !target || !ownership.data }}
        confirmLoading={transfer.isPending}
        destroyOnHidden
      >
        <ErrorNotice error={ownership.error ?? members.error ?? transfer.error} />
        <p>
          接收方必须是已启用并完成首次改密的现有成员。交接后你会成为编辑者，空间管理入口交给新的所有者。
        </p>
        <Select
          aria-label="新空间所有者"
          showSearch={{ optionFilterProp: 'label' }}
          placeholder="选择接收成员"
          style={{ width: '100%' }}
          value={target}
          onChange={setTarget}
          loading={members.isLoading}
          options={members.data
            ?.filter((m) => m.userId !== auth.session?.user.id && m.role !== 'OWNER')
            .map((m) => ({ value: m.userId, label: `${m.displayName} · ${m.username}` }))}
        />
      </Modal>
    </>
  );
}
