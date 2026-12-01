import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  Alert,
  Button,
  Form,
  Input,
  Modal,
  Popconfirm,
  Select,
  Space,
  Switch,
  Table,
  Tag,
} from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
type Connection = components['schemas']['Connection'];
type ConnectionType = components['schemas']['ConnectionType'];
type InputModel = components['schemas']['ConnectionInput'];
type Probe = components['schemas']['ConnectionProbe'];
export function Connections() {
  const { workspace, session } = useAuth();
  const client = useQueryClient();
  const [editing, setEditing] = useState<Connection | 'new' | null>(null);
  const [page, setPage] = useState(1);
  const [probes, setProbes] = useState<Record<string, Probe>>({});
  const [form] = Form.useForm<InputModel>();
  const allowed = Boolean(workspace?.role === 'OWNER' && session?.user.administrator);
  const types = useQuery({
    queryKey: ['connection-types', workspace?.id],
    enabled: allowed,
    queryFn: ({ signal }) =>
      api<ConnectionType[]>('/connections/types', { workspace: workspace!.id, signal }),
  });
  const options = types.data ?? [];
  const provider = Form.useWatch('provider', form);
  const selectedType = options.find((option) => option.id === provider);
  const query = useQuery({
    queryKey: ['connections', workspace?.id, page],
    enabled: allowed,
    queryFn: ({ signal }) =>
      api<components['schemas']['ConnectionPage']>(`/connections?page=${page}&size=10`, {
        workspace: workspace!.id,
        signal,
      }),
  });
  const save = useMutation({
    gcTime: 0,
    mutationFn: (values: InputModel) =>
      api<Connection>(`/connections${editing && editing !== 'new' ? `/${editing.id}` : ''}`, {
        workspace: workspace!.id,
        method: editing === 'new' ? 'POST' : 'PUT',
        body: {
          ...values,
          credential: values.credential || undefined,
          version: editing && editing !== 'new' ? editing.version : undefined,
        },
      }),
    onSuccess: () => {
      save.reset();
      setEditing(null);
      form.resetFields();
      setProbes({});
      void client.invalidateQueries({ queryKey: ['connections', workspace?.id] });
    },
  });
  const remove = useMutation({
    mutationFn: (item: Connection) =>
      api(`/connections/${item.id}?version=${item.version}`, {
        method: 'DELETE',
        workspace: workspace!.id,
      }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['connections', workspace?.id] });
    },
  });
  const probe = useMutation({
    mutationFn: (id: string) =>
      api<Probe>(`/connections/${id}/probe`, { method: 'POST', workspace: workspace!.id }),
    onSuccess: (result, id) => setProbes((old) => ({ ...old, [id]: result })),
  });
  function open(item: Connection | 'new') {
    form.resetFields();
    save.reset();
    form.setFieldsValue(
      item === 'new'
        ? { enabled: true, provider: options[0]?.id }
        : { ...item, credential: undefined, clearCredential: false },
    );
    setEditing(item);
  }
  if (!allowed) return null;
  return (
    <Panel
      title="工作空间连接"
      description="配置当前空间使用的目录与查询服务。"
      actions={
        <Button type="primary" disabled={!options.length} onClick={() => open('new')}>
          新建连接
        </Button>
      }
    >
      <ErrorNotice error={query.error ?? types.error ?? remove.error ?? probe.error} />
      <Table
        scroll={{ x: 1000 }}
        rowKey="id"
        dataSource={query.data?.items}
        loading={query.isLoading}
        pagination={{
          current: page,
          pageSize: 10,
          total: query.data?.total,
          onChange: setPage,
          hideOnSinglePage: true,
          showSizeChanger: false,
        }}
        columns={[
          { title: '名称', dataIndex: 'name' },
          {
            title: '类型',
            dataIndex: 'provider',
            render: (value: string) => options.find((option) => option.id === value)?.name ?? value,
          },
          { title: '地址', dataIndex: 'endpoint', ellipsis: true },
          {
            title: '状态',
            render: (_, item: Connection) => (
              <Space wrap>
                <Tag>{item.enabled ? '启用' : '停用'}</Tag>
                <Tag>{item.credentialConfigured ? '已配置凭据' : '未配置凭据'}</Tag>
                <span>{probes[item.id]?.message ?? '尚未检测'}</span>
              </Space>
            ),
          },
          {
            title: '操作',
            render: (_, item: Connection) => (
              <Space wrap>
                <Button onClick={() => open(item)}>编辑</Button>
                <Button
                  disabled={!item.enabled}
                  loading={probe.isPending && probe.variables === item.id}
                  onClick={() => probe.mutate(item.id)}
                >
                  检测
                </Button>
                <Popconfirm title="确认删除此连接？" onConfirm={() => remove.mutate(item)}>
                  <Button danger>删除</Button>
                </Popconfirm>
              </Space>
            ),
          },
        ]}
      />
      <Modal
        title={editing === 'new' ? '新建连接' : '编辑连接'}
        open={editing !== null}
        onCancel={() => {
          save.reset();
          setEditing(null);
          form.resetFields();
        }}
        onOk={() => form.submit()}
        confirmLoading={save.isPending}
        destroyOnHidden
      >
        <ErrorNotice error={save.error} />
        <Alert
          type="info"
          showIcon
          title="地址必须位于部署配置的主机白名单中；跨主机重定向不会被跟随。"
        />
        <p>
          凭据加密保存，编辑时留空可保留原值；更换地址时须替换或清除凭据。目录范围填写具体名称，两个范围均填写
          * 时可管理整个来源服务。
        </p>
        <Form form={form} layout="vertical" onFinish={(values) => save.mutate(values)}>
          <Form.Item name="name" label="连接名称" rules={[{ required: true, max: 120 }]}>
            <Input autoComplete="off" />
          </Form.Item>
          <Form.Item name="provider" label="插件类型" rules={[{ required: true }]}>
            <Select
              disabled={editing !== 'new'}
              options={options.map((option) => ({ value: option.id, label: option.name }))}
            />
          </Form.Item>
          <Form.Item name="endpoint" label="协议地址" rules={[{ required: true, max: 500 }]}>
            <Input
              placeholder={
                selectedType?.protocol === 'FLIGHT' ? 'grpc://host:port' : 'https://host:port'
              }
            />
          </Form.Item>
          {selectedType?.auxiliaryEndpoint && (
            <Form.Item name="auxiliaryEndpoint" label="状态服务地址（可选）" preserve={false}>
              <Input placeholder="https://host:port" />
            </Form.Item>
          )}
          {selectedType?.catalogScope && (
            <>
              <Form.Item name="scopeMetalake" label="允许管理的 Metalake" preserve={false}>
                <Input maxLength={128} />
              </Form.Item>
              <Form.Item name="scopeCatalog" label="允许管理的 Catalog" preserve={false}>
                <Input maxLength={128} />
              </Form.Item>
            </>
          )}
          <Form.Item name="credential" label="Authorization（留空保留原凭据）">
            <Input.Password autoComplete="new-password" maxLength={4096} />
          </Form.Item>
          <Form.Item name="clearCredential" label="清除原凭据" valuePropName="checked">
            <Switch />
          </Form.Item>
          <Form.Item name="enabled" label="启用" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>
    </Panel>
  );
}
