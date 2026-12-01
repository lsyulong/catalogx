import { useState } from 'react';
import { App, Button, Form, Input, Modal, Table, Tag } from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Page, Panel, roles } from '../../components/Page';
import { useMutation } from '@tanstack/react-query';
import { api } from '../../services/api';
import type { Workspace } from '../../services/types';
import { OwnershipTransfer } from '../access/OwnershipTransfer';

export default function WorkspacesPage() {
  const auth = useAuth();
  const { message } = App.useApp();
  const [open, setOpen] = useState(false);
  const [form] = Form.useForm<{ name: string; slug: string }>();
  const create = useMutation({
    mutationFn: (body: { name: string; slug: string }) =>
      api<Workspace>('/workspaces', { method: 'POST', body }),
    onSuccess: async (workspace) => {
      await auth.refreshSession();
      auth.chooseWorkspace(workspace.id);
      setOpen(false);
      form.resetFields();
      void message.success('工作空间已创建');
    },
  });
  return (
    <Page
      title="工作空间设置"
      subtitle="切换已加入的工作空间，查看你的成员角色。"
      actions={
        auth.session?.user.administrator && (
          <Button
            type="primary"
            onClick={() => {
              create.reset();
              setOpen(true);
            }}
          >
            新建工作空间
          </Button>
        )
      }
    >
      <Panel title="我的工作空间" description="查看成员角色，切换到需要使用的空间。" flush>
        <Table<Workspace>
          rowKey="id"
          dataSource={auth.session?.workspaces}
          scroll={{ x: 550 }}
          pagination={{ pageSize: 10, showSizeChanger: false, hideOnSinglePage: true }}
          columns={[
            { title: '工作空间', dataIndex: 'name' },
            { title: '标识', dataIndex: 'slug' },
            {
              title: '我的角色',
              dataIndex: 'role',
              render: (role: Workspace['role']) => roles[role],
            },
            {
              title: '操作',
              render: (_, item) =>
                item.id === auth.workspace?.id ? (
                  <Tag color="blue">当前空间</Tag>
                ) : (
                  <Button type="link" onClick={() => auth.chooseWorkspace(item.id)}>
                    切换到此空间
                  </Button>
                ),
            },
          ]}
        />
      </Panel>
      {auth.workspace?.role === 'OWNER' && (
        <Panel
          title="所有权交接"
          description="仅将当前空间移交给已核实的现有成员。交接后你将成为编辑者。"
        >
          <OwnershipTransfer key={auth.workspace.id} />
        </Panel>
      )}
      <Modal
        title="新建工作空间"
        open={open}
        footer={null}
        destroyOnHidden
        onCancel={() => {
          setOpen(false);
          form.resetFields();
        }}
      >
        <ErrorNotice error={create.error} />
        <Form form={form} layout="vertical" onFinish={(values) => create.mutate(values)}>
          <Form.Item name="name" label="工作空间名称" rules={[{ required: true, max: 100 }]}>
            <Input />
          </Form.Item>
          <Form.Item
            name="slug"
            label="工作空间标识"
            rules={[
              {
                required: true,
                pattern: /^[a-z][a-z0-9-]{1,47}$/,
                message: '使用 2–48 位小写字母、数字和连字符',
              },
            ]}
          >
            <Input />
          </Form.Item>
          <Button type="primary" htmlType="submit" loading={create.isPending}>
            创建工作空间
          </Button>
        </Form>
      </Modal>
    </Page>
  );
}
