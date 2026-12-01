import { ResourceAccess } from './ResourceAccess';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  App,
  Button,
  Form,
  Input,
  Modal,
  Popconfirm,
  Select,
  Space,
  Table,
  Tabs,
  Tag,
} from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Page, Panel, roles, WorkspaceRequired } from '../../components/Page';
import { api } from '../../services/api';
import type { Member, PublicUser, Role, PageSlice } from '../../services/types';
import styles from '../../styles/console.module.css';

export default function MembersPage() {
  const [params] = useSearchParams();
  const requestedAsset = params.get('asset');
  const initialAsset =
    requestedAsset && /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(requestedAsset)
      ? requestedAsset
      : undefined;
  const { session, workspace } = useAuth();
  const client = useQueryClient();
  const { message } = App.useApp();
  const owner = workspace?.role === 'OWNER';
  const [open, setOpen] = useState(false);
  const [userSearch, setUserSearch] = useState('');
  const [form] = Form.useForm<{ userId: string; role: Role }>();
  const members = useQuery({
    queryKey: ['members', workspace?.id],
    enabled: Boolean(owner),
    queryFn: ({ signal }) => api<Member[]>('/members', { workspace: workspace?.id, signal }),
  });
  const users = useQuery({
    queryKey: ['users', 'select', userSearch],
    enabled: Boolean(open && session?.user.administrator),
    queryFn: ({ signal }) =>
      api<PageSlice<PublicUser>>(`/users?search=${encodeURIComponent(userSearch)}&page=1&size=50`, {
        signal,
      }),
  });
  const save = useMutation({
    mutationFn: ({ userId, role }: { userId: string; role: Role }) =>
      api(`/members/${userId}`, { method: 'PUT', workspace: workspace?.id, body: { role } }),
    onSuccess: async () => {
      setOpen(false);
      form.resetFields();
      await client.invalidateQueries({ queryKey: ['members', workspace?.id] });
      await client.invalidateQueries({ queryKey: ['audit', workspace?.id] });
      void message.success('成员权限已更新');
    },
  });
  const remove = useMutation({
    mutationFn: (userId: string) =>
      api(`/members/${userId}`, { method: 'DELETE', workspace: workspace?.id }),
    onSuccess: async () => {
      await client.invalidateQueries({ queryKey: ['members', workspace?.id] });
      await client.invalidateQueries({ queryKey: ['audit', workspace?.id] });
      void message.success('成员已移除');
    },
    onError: (error) => {
      void message.error(error.message);
    },
  });
  function edit(member?: Member) {
    save.reset();
    form.resetFields();
    if (member) form.setFieldsValue({ userId: member.userId, role: member.role });
    setOpen(true);
  }
  return (
    <Page title="成员与访问" subtitle="管理空间成员，查看资源授权与访问申请。">
      <WorkspaceRequired>
        <Tabs
          defaultActiveKey={initialAsset ? 'resources' : owner ? 'members' : 'resources'}
          items={[
            ...(owner
              ? [
                  {
                    key: 'members',
                    label: '空间成员',
                    children: (
                      <Panel
                        title="空间成员"
                        description="所有者管理成员，编辑者维护资产并查看审计，只读成员浏览有权访问的资产。"
                        flush
                        actions={
                          <Button type="primary" onClick={() => edit()}>
                            添加成员
                          </Button>
                        }
                      >
                        <ErrorNotice error={members.error} />
                        <>
                          <Table<Member>
                            rowKey="userId"
                            dataSource={members.data}
                            loading={members.isLoading}
                            pagination={false}
                            scroll={{ x: 650 }}
                            columns={[
                              {
                                title: '成员',
                                render: (_, member) => (
                                  <div className={styles.nameCell}>
                                    <strong>{member.displayName}</strong>
                                    <small>{member.username}</small>
                                  </div>
                                ),
                              },
                              {
                                title: '角色',
                                dataIndex: 'role',
                                render: (role: Role) => (
                                  <Tag
                                    color={
                                      role === 'OWNER'
                                        ? 'blue'
                                        : role === 'EDITOR'
                                          ? 'green'
                                          : 'default'
                                    }
                                  >
                                    {roles[role]}
                                  </Tag>
                                ),
                              },
                              {
                                title: '操作',
                                width: 160,
                                render: (_, member) =>
                                  member.role === 'OWNER' ? (
                                    <span className={styles.muted}>工作空间所有者</span>
                                  ) : (
                                    <Space>
                                      <Button type="link" onClick={() => edit(member)}>
                                        修改角色
                                      </Button>
                                      <Popconfirm
                                        title="移除此成员的工作空间访问？"
                                        onConfirm={() =>
                                          remove.mutateAsync(member.userId).catch(() => undefined)
                                        }
                                      >
                                        <Button type="link" danger>
                                          移除
                                        </Button>
                                      </Popconfirm>
                                    </Space>
                                  ),
                              },
                            ]}
                          />
                        </>
                        <Modal
                          title="设置成员角色"
                          open={open}
                          footer={null}
                          onCancel={() => {
                            setOpen(false);
                            save.reset();
                          }}
                          destroyOnHidden
                        >
                          <ErrorNotice error={save.error} />
                          <ErrorNotice error={users.error} />
                          <Form
                            form={form}
                            layout="vertical"
                            initialValues={{ role: 'VIEWER' }}
                            onFinish={(values) => save.mutate(values)}
                          >
                            <Form.Item name="userId" label="平台账号" rules={[{ required: true }]}>
                              {session?.user.administrator ? (
                                <Select
                                  showSearch
                                  filterOption={false}
                                  onSearch={setUserSearch}
                                  loading={users.isLoading}
                                  placeholder="搜索并选择已有账号"
                                  options={users.data?.items.map((user) => ({
                                    value: user.id,
                                    label: `${user.displayName} · ${user.username}`,
                                  }))}
                                />
                              ) : (
                                <Input placeholder="输入已有账号的用户 ID" />
                              )}
                            </Form.Item>
                            <Form.Item
                              name="role"
                              label="工作空间角色"
                              rules={[{ required: true }]}
                            >
                              <Select
                                options={[
                                  { label: '只读成员', value: 'VIEWER' },
                                  { label: '编辑者', value: 'EDITOR' },
                                ]}
                              />
                            </Form.Item>
                            <Button htmlType="submit" type="primary" loading={save.isPending}>
                              保存成员权限
                            </Button>
                          </Form>
                        </Modal>
                      </Panel>
                    ),
                  },
                ]
              : []),
            {
              key: 'resources',
              label: '资源权限',
              children: <ResourceAccess initialAsset={initialAsset} />,
            },
          ]}
        />
        {!owner && (
          <Alert
            type="info"
            showIcon
            title="空间成员与角色由所有者管理。你可以在此查看授权和申请资源权限。"
          />
        )}
      </WorkspaceRequired>
    </Page>
  );
}
