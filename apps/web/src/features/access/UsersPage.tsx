import { EnterpriseIdentities } from './EnterpriseIdentities';
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  App,
  Button,
  Checkbox,
  Form,
  Input,
  Modal,
  Popconfirm,
  Result,
  Space,
  Table,
  Tabs,
  Tag,
} from 'antd';
import { useAuth } from '../../app/auth';
import { date, ErrorNotice, Page, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { PublicUser, PageSlice, AuditEvent } from '../../services/types';
import styles from '../../styles/console.module.css';
import { Icon } from '../../components/Icon';

interface CreateUser {
  username: string;
  displayName: string;
  password: string;
  requirePasswordChange: boolean;
}
export default function UsersPage() {
  const auth = useAuth();
  const client = useQueryClient();
  const { message } = App.useApp();
  const [open, setOpen] = useState(false);
  const [editing, setEditing] = useState<PublicUser>();
  const [resetting, setResetting] = useState<PublicUser>();
  const [search, setSearch] = useState('');
  const [page, setPage] = useState(1);
  const [tab, setTab] = useState('users');
  const [auditPage, setAuditPage] = useState(1);
  const [form] = Form.useForm<CreateUser>();
  const [manageForm] = Form.useForm();
  const [resetForm] = Form.useForm();
  const administrator = Boolean(auth.session?.user.administrator);
  const query = useQuery({
    queryKey: ['users', search, page],
    enabled: administrator && tab === 'users',
    queryFn: ({ signal }) =>
      api<PageSlice<PublicUser>>(
        `/users?search=${encodeURIComponent(search)}&page=${page}&size=20`,
        { signal },
      ),
  });
  const audit = useQuery({
    queryKey: ['account-audit', auditPage],
    enabled: administrator && tab === 'audit',
    queryFn: ({ signal }) =>
      api<PageSlice<AuditEvent>>(`/users/audit?page=${auditPage}&size=20`, { signal }),
  });
  function refresh() {
    void client.invalidateQueries({ queryKey: ['users'] });
    void client.invalidateQueries({ queryKey: ['account-audit'] });
  }
  const create = useMutation({
    gcTime: 0,
    mutationFn: (body: CreateUser) => api('/users', { method: 'POST', body }),
    onSuccess: () => {
      setOpen(false);
      form.resetFields();
      create.reset();
      refresh();
      void message.success('账号已创建，请在成员与访问中分配工作空间');
    },
  });
  const manage = useMutation({
    mutationFn: (body: { displayName: string; enabled: boolean; administrator: boolean }) =>
      api<PublicUser>(`/users/${editing!.id}`, {
        method: 'PUT',
        body: { ...body, version: editing!.version },
      }),
    onSuccess: () => {
      setEditing(undefined);
      refresh();
      void auth.refreshSession();
      void message.success('账号设置已保存');
    },
  });
  const reset = useMutation({
    gcTime: 0,
    mutationFn: (body: { newPassword: string; requirePasswordChange: boolean }) =>
      api<PublicUser>(`/users/${resetting!.id}/password`, {
        method: 'POST',
        body: { ...body, version: resetting!.version },
      }),
    onSuccess: () => {
      resetForm.resetFields();
      setResetting(undefined);
      reset.reset();
      refresh();
      void message.success('密码已重置，旧登录会话已失效');
    },
  });
  const revoke = useMutation({
    mutationFn: (user: PublicUser) =>
      api<PublicUser>(`/users/${user.id}/revoke`, {
        method: 'POST',
        body: { version: user.version },
      }),
    onSuccess: (user) => {
      refresh();
      if (user.id === auth.session?.user.id) auth.clearSession();
      void message.success('既有登录会话已撤销');
    },
  });
  if (!administrator) return <Result status="403" title="需要平台管理员权限" />;
  return (
    <Page
      title="账号管理"
      subtitle="创建或停用平台账号，调整平台角色，管理企业身份绑定。"
      actions={
        <Space>
          <Button icon={<Icon name="refresh" size={17} />} onClick={refresh}>
            刷新
          </Button>
          {tab === 'users' && (
            <Button
              type="primary"
              icon={<Icon name="plus" size={17} />}
              onClick={() => {
                create.reset();
                form.resetFields();
                setOpen(true);
              }}
            >
              创建账号
            </Button>
          )}
        </Space>
      }
    >
      <Tabs
        activeKey={tab}
        onChange={setTab}
        items={[
          { key: 'users', label: '平台账号' },
          { key: 'identities', label: '企业身份' },
          { key: 'audit', label: '平台审计' },
        ]}
      />
      <ErrorNotice error={revoke.error} />
      {tab === 'identities' ? (
        <EnterpriseIdentities />
      ) : tab === 'users' ? (
        <Panel title="平台账号" flush>
          <div className={styles.toolbar}>
            <Input.Search
              aria-label="搜索账号"
              placeholder="搜索用户名或显示名称"
              allowClear
              style={{ width: 360 }}
              onSearch={(value) => {
                setSearch(value);
                setPage(1);
              }}
            />
            <span className={styles.muted}>共 {query.data?.total ?? 0} 个账号</span>
          </div>
          <ErrorNotice error={query.error} />
          <Table<PublicUser>
            rowKey="id"
            loading={query.isLoading}
            dataSource={query.data?.items}
            scroll={{ x: 950 }}
            pagination={{
              current: page,
              total: query.data?.total,
              pageSize: 20,
              showSizeChanger: false,
              hideOnSinglePage: true,
              onChange: setPage,
            }}
            columns={[
              { title: '显示名称', dataIndex: 'displayName', width: 230 },
              { title: '用户名', dataIndex: 'username', width: 230 },
              {
                title: '状态',
                width: 150,
                render: (_, row) => (
                  <Space wrap>
                    <Tag color={row.enabled ? 'green' : 'default'}>
                      {row.enabled ? '启用' : '停用'}
                    </Tag>
                    {row.mustChangePassword && <Tag color="gold">待改密</Tag>}
                  </Space>
                ),
              },
              {
                title: '平台角色',
                width: 120,
                render: (_, row) => (row.administrator ? '管理员' : '普通账号'),
              },
              {
                title: '操作',
                width: 280,
                render: (_, row) => (
                  <Space wrap>
                    <Button
                      type="link"
                      onClick={() => {
                        manage.reset();
                        manageForm.setFieldsValue(row);
                        setEditing(row);
                      }}
                    >
                      管理
                    </Button>
                    <Button
                      type="link"
                      disabled={
                        row.id === auth.session?.user.id || row.authenticationType === 'OIDC'
                      }
                      onClick={() => {
                        reset.reset();
                        resetForm.resetFields();
                        setResetting(row);
                      }}
                    >
                      重置密码
                    </Button>
                    <Popconfirm
                      title="撤销此账号的全部既有登录会话？"
                      description="会取消关联的查询与扫描；本人操作会退出当前页面。"
                      okText="确认撤销"
                      onConfirm={() => revoke.mutateAsync(row).catch(() => undefined)}
                    >
                      <Button
                        type="link"
                        danger
                        loading={revoke.isPending && revoke.variables?.id === row.id}
                      >
                        撤销会话
                      </Button>
                    </Popconfirm>
                  </Space>
                ),
              },
            ]}
          />
        </Panel>
      ) : (
        <Panel
          title="平台账号操作记录"
          description="查看账号创建、角色变更和会话撤销等平台操作。"
          flush
        >
          <ErrorNotice error={audit.error} />
          <Table<AuditEvent>
            scroll={{ x: 850 }}
            rowKey="id"
            loading={audit.isLoading}
            dataSource={audit.data?.items}
            pagination={{
              current: auditPage,
              total: audit.data?.total,
              pageSize: 20,
              onChange: setAuditPage,
              showSizeChanger: false,
              hideOnSinglePage: true,
            }}
            columns={[
              { title: '时间', dataIndex: 'occurredAt', render: date },
              { title: '操作人', dataIndex: 'actorName' },
              { title: '动作', dataIndex: 'action' },
              { title: '说明', dataIndex: 'summary' },
              { title: '目标账号', dataIndex: 'targetId', render: (value) => <code>{value}</code> },
            ]}
          />
        </Panel>
      )}
      <Modal
        title="创建平台账号"
        open={open}
        footer={null}
        onCancel={() => {
          setOpen(false);
          form.resetFields();
          create.reset();
        }}
        destroyOnHidden
      >
        <ErrorNotice error={create.error} />
        <Form
          form={form}
          layout="vertical"
          initialValues={{ requirePasswordChange: true }}
          requiredMark={false}
          onFinish={(value) => create.mutate(value)}
        >
          <Form.Item
            name="displayName"
            label="显示名称"
            rules={[{ required: true, max: 80, whitespace: true }]}
          >
            <Input />
          </Form.Item>
          <Form.Item
            name="username"
            label="用户名"
            rules={[
              {
                required: true,
                pattern: /^[a-z0-9][a-z0-9._-]{2,63}$/,
                message: '使用 3–64 位小写字母、数字、点、下划线或连字符',
              },
            ]}
          >
            <Input autoComplete="off" />
          </Form.Item>
          <Form.Item
            name="password"
            label="初始密码"
            rules={[{ required: true, min: 12, max: 128, message: '密码长度为 12–128 字符' }]}
          >
            <Input.Password autoComplete="new-password" />
          </Form.Item>
          <Form.Item name="requirePasswordChange" valuePropName="checked">
            <Checkbox>首次登录后必须修改密码</Checkbox>
          </Form.Item>
          <p className={styles.footnote}>账号创建后尚无工作空间访问权限，需要另行添加成员。</p>
          <Button type="primary" htmlType="submit" loading={create.isPending}>
            创建账号
          </Button>
        </Form>
      </Modal>
      <Modal
        title={`管理账号 · ${editing?.username ?? ''}`}
        open={!!editing}
        onCancel={() => setEditing(undefined)}
        onOk={() => manageForm.submit()}
        confirmLoading={manage.isPending}
        okText="保存账号设置"
        destroyOnHidden
      >
        <ErrorNotice error={manage.error} />
        <Form form={manageForm} layout="vertical" onFinish={(value) => manage.mutate(value)}>
          <Form.Item
            name="displayName"
            label="显示名称"
            rules={[{ required: true, max: 80, whitespace: true }]}
          >
            <Input />
          </Form.Item>
          <Form.Item name="enabled" valuePropName="checked">
            <Checkbox disabled={editing?.id === auth.session?.user.id}>启用账号</Checkbox>
          </Form.Item>
          <Form.Item name="administrator" valuePropName="checked">
            <Checkbox disabled={editing?.id === auth.session?.user.id}>平台管理员</Checkbox>
          </Form.Item>
          <p>
            修改账号状态或平台角色将撤销旧登录会话。本人停用或降级需由其他管理员执行；系统必须保留启用的管理员。
          </p>
        </Form>
      </Modal>
      <Modal
        title={`重置密码 · ${resetting?.username ?? ''}`}
        open={!!resetting}
        onCancel={() => {
          setResetting(undefined);
          resetForm.resetFields();
          reset.reset();
        }}
        onOk={() => resetForm.submit()}
        confirmLoading={reset.isPending}
        okText="重置密码并撤销会话"
        destroyOnHidden
      >
        <ErrorNotice error={reset.error} />
        <Form
          form={resetForm}
          layout="vertical"
          initialValues={{ requirePasswordChange: true }}
          onFinish={(value) => reset.mutate(value)}
        >
          <Form.Item
            name="newPassword"
            label="新初始密码"
            rules={[{ required: true, min: 12, max: 128, message: '请输入 12–128 字符的密码' }]}
          >
            <Input.Password autoComplete="new-password" />
          </Form.Item>
          <Form.Item name="requirePasswordChange" valuePropName="checked">
            <Checkbox>要求下次登录修改密码</Checkbox>
          </Form.Item>
          <p>旧登录令牌会失效。请通过你与账号持有者约定的安全方式交付新密码。</p>
        </Form>
      </Modal>
    </Page>
  );
}
