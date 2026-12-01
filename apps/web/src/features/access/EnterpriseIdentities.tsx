import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Alert, Button, Empty, Form, Input, Modal, Popconfirm, Select, Table, Tag } from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
type S = components['schemas'];
export function EnterpriseIdentities() {
  const auth = useAuth();
  const client = useQueryClient();
  const [page, setPage] = useState(1);
  const [open, setOpen] = useState(false);
  const [search, setSearch] = useState('');
  const [selected, setSelected] = useState('');
  const list = useQuery({
    queryKey: ['enterprise-identities', page],
    enabled: Boolean(auth.session?.user.administrator),
    queryFn: ({ signal }) => api<S['ExternalIdentityPage']>(`/identities?page=${page}`, { signal }),
  });
  const config = useQuery({
    queryKey: ['oidc-configuration'],
    queryFn: ({ signal }) => api<S['OidcConfiguration']>('/auth/oidc/config', { signal }),
  });
  const users = useQuery({
    queryKey: ['users', 'identity-select', search],
    enabled: open,
    queryFn: ({ signal }) =>
      api<S['UserPage']>(`/users?search=${encodeURIComponent(search)}&size=50`, { signal }),
  });
  const refresh = () => {
    void client.invalidateQueries({ queryKey: ['enterprise-identities'] });
    void client.invalidateQueries({ queryKey: ['users'] });
  };
  const status = useMutation({
    mutationFn: (identity: S['ExternalIdentity']) =>
      api<S['ExternalIdentity']>(`/identities/${identity.id}`, {
        method: 'PUT',
        body: { enabled: !identity.enabled, version: identity.version },
      }),
    onSuccess: (identity) => {
      if (identity.userId === auth.session?.user.id) auth.clearSession();
      else refresh();
    },
  });
  const link = useMutation({
    mutationFn: (values: { subject: string }) =>
      api('/identities', {
        method: 'POST',
        body: {
          subject: values.subject,
          userId: selected,
          version: users.data?.items.find((u) => u.id === selected)?.version,
        },
      }),
    onSuccess: () => {
      setOpen(false);
      refresh();
    },
  });
  return (
    <Panel
      title="企业身份绑定"
      description="将已核实的企业身份关联到平台账号。"
      actions={
        <Button
          type="primary"
          disabled={!config.data?.enabled}
          onClick={() => {
            link.reset();
            setSelected('');
            setOpen(true);
          }}
        >
          绑定账号
        </Button>
      }
    >
      <ErrorNotice error={list.error ?? status.error ?? config.error} />
      {!config.isLoading && !config.error && !config.data?.enabled && (
        <Alert
          type="info"
          showIcon
          title="企业登录尚未配置"
          description="部署管理员完成身份源配置后，即可绑定企业账号。本地账号登录不受影响。"
        />
      )}
      {config.data?.enabled || Boolean(list.data?.items.length) ? (
        <>
          <Table
            rowKey="id"
            dataSource={list.data?.items}
            loading={list.isLoading}
            scroll={{ x: 900 }}
            locale={{
              emptyText: (
                <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无已绑定的企业身份" />
              ),
            }}
            pagination={{
              current: page,
              total: list.data?.total,
              pageSize: 20,
              onChange: setPage,
              showSizeChanger: false,
              hideOnSinglePage: true,
            }}
            columns={[
              { title: '身份源', dataIndex: 'issuer', ellipsis: true },
              { title: '身份标识（Subject）', dataIndex: 'subject', ellipsis: true },
              { title: '平台账号标识', dataIndex: 'userId', ellipsis: true },
              {
                title: '状态',
                render: (_, item: S['ExternalIdentity']) => (
                  <Tag>{item.enabled ? '启用' : '停用'}</Tag>
                ),
              },
              {
                title: '操作',
                render: (_, item: S['ExternalIdentity']) => (
                  <Popconfirm
                    title="变更绑定状态并撤销此账号的既有平台会话？"
                    onConfirm={() => status.mutate(item)}
                  >
                    <Button danger={item.enabled}>{item.enabled ? '停用绑定' : '启用绑定'}</Button>
                  </Popconfirm>
                ),
              },
            ]}
          />
          <p>
            绑定以身份源和 Subject
            为准，不按邮箱自动关联。新企业账号没有默认管理员权限；应保留本地应急管理员。
          </p>
        </>
      ) : null}
      <Modal
        title="绑定已核实的企业身份"
        open={open}
        onCancel={() => setOpen(false)}
        footer={null}
        destroyOnHidden
      >
        <ErrorNotice error={link.error ?? users.error} />
        <Form layout="vertical" onFinish={(values: { subject: string }) => link.mutate(values)}>
          <Form.Item label="平台账号" required>
            <Select
              showSearch
              value={selected || undefined}
              onSearch={setSearch}
              onChange={setSelected}
              filterOption={false}
              options={users.data?.items
                .filter((u) => !u.administrator)
                .map((u) => ({ value: u.id, label: `${u.displayName} · ${u.username}` }))}
            />
          </Form.Item>
          <Form.Item
            name="subject"
            label="身份源 Subject（须事先核实）"
            rules={[{ required: true, max: 255 }]}
          >
            <Input autoComplete="off" />
          </Form.Item>
          <Button type="primary" htmlType="submit" disabled={!selected} loading={link.isPending}>
            绑定并撤销旧会话
          </Button>
        </Form>
      </Modal>
    </Panel>
  );
}
