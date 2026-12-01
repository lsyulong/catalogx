import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Form, Input, Modal, Popconfirm, Select, Table, Tabs, Tag } from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
import type { Asset, PageSlice } from '../../services/types';
type S = components['schemas'];
export function ResourceAccess({ initialAsset }: { initialAsset?: string }) {
  const { workspace } = useAuth();
  const client = useQueryClient();
  const owner = workspace?.role === 'OWNER';
  const [page, setPage] = useState(1);
  const [grantPage, setGrantPage] = useState(1);
  const [open, setOpen] = useState(Boolean(initialAsset && !owner));
  const [assetSearch, setAssetSearch] = useState('');
  const [decision, setDecision] = useState<S['AccessRequest'] | null>(null);
  const [form] = Form.useForm<S['AccessRequestInput']>();
  const [decisionForm] = Form.useForm<{ approved: boolean; decision: string; days: string }>();
  const assets = useQuery({
    queryKey: ['access-asset-options', workspace?.id, assetSearch],
    enabled: Boolean(open && workspace),
    queryFn: ({ signal }) =>
      api<PageSlice<Asset>>(`/assets?search=${encodeURIComponent(assetSearch)}&size=50`, {
        workspace: workspace!.id,
        signal,
      }),
  });
  const assetOptions = (assets.data?.items ?? []).map((asset) => ({
    value: asset.id,
    label: `${asset.name} · ${asset.qualifiedName}`,
  }));
  for (const id of [initialAsset, assetSearch]) {
    if (
      id &&
      /^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(id) &&
      !assetOptions.some((option) => option.value === id)
    )
      assetOptions.push({ value: id, label: `按资产标识申请：${id}` });
  }
  const requests = useQuery({
    queryKey: ['resource-requests', workspace?.id, page],
    enabled: Boolean(workspace),
    queryFn: ({ signal }) =>
      api<S['AccessRequestPage']>(`/access/requests?page=${page}`, {
        workspace: workspace!.id,
        signal,
      }),
  });
  const grants = useQuery({
    queryKey: ['resource-grants', workspace?.id, grantPage],
    enabled: Boolean(workspace),
    queryFn: ({ signal }) =>
      api<S['ResourceGrantPage']>(`/access/grants?page=${grantPage}`, {
        workspace: workspace!.id,
        signal,
      }),
  });
  const refresh = () => {
    void client.invalidateQueries({ queryKey: ['resource-requests', workspace?.id] });
    void client.invalidateQueries({ queryKey: ['resource-grants', workspace?.id] });
    void client.invalidateQueries({ queryKey: ['assets', workspace?.id] });
  };
  const apply = useMutation({
    mutationFn: (body: S['AccessRequestInput']) =>
      api('/access/requests', { method: 'POST', workspace: workspace!.id, body }),
    onSuccess: () => {
      setOpen(false);
      refresh();
    },
  });
  const decide = useMutation({
    mutationFn: (values: { approved: boolean; decision: string; days: string }) =>
      api(`/access/requests/${decision!.id}/decision`, {
        method: 'POST',
        workspace: workspace!.id,
        body: {
          ...values,
          version: decision!.version,
          expiresAt: new Date(Date.now() + Number(values.days) * 86400000).toISOString(),
        },
      }),
    onSuccess: () => {
      setDecision(null);
      refresh();
    },
  });
  const revoke = useMutation({
    mutationFn: (item: S['ResourceGrant']) =>
      api(`/access/grants/${item.id}/revoke?version=${item.version}`, {
        method: 'POST',
        workspace: workspace!.id,
      }),
    onSuccess: refresh,
  });
  return (
    <Panel
      title="资源访问"
      description="申请资产查看或维护权限。查询数据仍需执行服务和源端授权。"
      actions={
        <Button
          onClick={() => {
            apply.reset();
            form.resetFields();
            form.setFieldsValue({ assetId: initialAsset, action: 'VIEW' });
            setAssetSearch('');
            setOpen(true);
          }}
        >
          申请权限
        </Button>
      }
    >
      <ErrorNotice error={requests.error ?? grants.error ?? revoke.error} />
      <Tabs
        items={[
          {
            key: 'requests',
            label: owner ? '待处理与历史申请' : '我的申请',
            children: (
              <Table
                scroll={{ x: 1050 }}
                rowKey="id"
                dataSource={requests.data?.items}
                pagination={{
                  current: page,
                  total: requests.data?.total,
                  pageSize: 20,
                  onChange: setPage,
                  hideOnSinglePage: true,
                  showSizeChanger: false,
                }}
                columns={[
                  { title: '资产标识', dataIndex: 'assetId' },
                  { title: '申请人', dataIndex: 'userId' },
                  {
                    title: '权限',
                    dataIndex: 'action',
                    render: (action: string) =>
                      action === 'VIEW' ? '查看资产' : action === 'MANAGE' ? '维护资产' : action,
                  },
                  { title: '用途', dataIndex: 'reason' },
                  {
                    title: '状态',
                    dataIndex: 'state',
                    render: (state: string) => (
                      <Tag
                        color={
                          state === 'APPROVED' ? 'green' : state === 'PENDING' ? 'gold' : 'default'
                        }
                      >
                        {{
                          PENDING: '待审批',
                          APPROVED: '已批准',
                          REJECTED: '已拒绝',
                          CANCELLED: '已取消',
                        }[state] ?? state}
                      </Tag>
                    ),
                  },
                  { title: '审批说明', dataIndex: 'decision' },
                  {
                    title: '操作',
                    render: (_, item: S['AccessRequest']) =>
                      owner && item.state === 'PENDING' ? (
                        <Button
                          onClick={() => {
                            decide.reset();
                            decisionForm.resetFields();
                            decisionForm.setFieldsValue({ approved: true, days: '30' });
                            setDecision(item);
                          }}
                        >
                          审批
                        </Button>
                      ) : null,
                  },
                ]}
              />
            ),
          },
          {
            key: 'grants',
            label: owner ? '空间授权' : '我的授权',
            children: (
              <Table
                scroll={{ x: 1050 }}
                rowKey="id"
                dataSource={grants.data?.items}
                pagination={{
                  current: grantPage,
                  pageSize: 20,
                  total: grants.data?.total,
                  onChange: setGrantPage,
                  hideOnSinglePage: true,
                  showSizeChanger: false,
                }}
                columns={[
                  { title: '资产标识', dataIndex: 'assetId' },
                  { title: '用户', dataIndex: 'userId' },
                  {
                    title: '权限',
                    dataIndex: 'action',
                    render: (action: string) =>
                      action === 'VIEW' ? '查看资产' : action === 'MANAGE' ? '维护资产' : action,
                  },
                  { title: '有效期', dataIndex: 'expiresAt' },
                  {
                    title: '状态',
                    render: (_, item: S['ResourceGrant']) => (
                      <Tag>
                        {item.revoked
                          ? '已撤销'
                          : Date.parse(item.expiresAt) < Date.now()
                            ? '已过期'
                            : '有效'}
                      </Tag>
                    ),
                  },
                  {
                    title: '操作',
                    render: (_, item: S['ResourceGrant']) =>
                      owner && !item.revoked ? (
                        <Popconfirm title="撤销此授权？" onConfirm={() => revoke.mutate(item)}>
                          <Button danger>撤销</Button>
                        </Popconfirm>
                      ) : null,
                  },
                ]}
              />
            ),
          },
        ]}
      />
      <Modal
        title="申请资源权限"
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => form.submit()}
        confirmLoading={apply.isPending}
        destroyOnHidden
      >
        <ErrorNotice error={apply.error} />
        <ErrorNotice error={assets.error} />
        <Form
          form={form}
          layout="vertical"
          initialValues={{ assetId: initialAsset, action: 'VIEW' }}
          onFinish={(values) => apply.mutate(values)}
        >
          <Form.Item name="assetId" label="选择资产" rules={[{ required: true }]}>
            <Select
              showSearch={{ filterOption: false, onSearch: setAssetSearch }}
              loading={assets.isLoading}
              options={assetOptions}
              placeholder="搜索资产名称，或输入管理员提供的资产标识"
            />
          </Form.Item>
          <Form.Item name="action" label="动作" rules={[{ required: true }]}>
            <Select
              options={(workspace?.role === 'VIEWER' ? ['VIEW'] : ['VIEW', 'MANAGE']).map(
                (value) => ({ value, label: value === 'VIEW' ? '查看资产' : '维护资产' }),
              )}
            />
          </Form.Item>
          <Form.Item name="reason" label="用途" rules={[{ required: true, max: 1000 }]}>
            <Input.TextArea />
          </Form.Item>
        </Form>
      </Modal>
      <Modal
        title="审批申请"
        open={decision !== null}
        onCancel={() => setDecision(null)}
        onOk={() => decisionForm.submit()}
        confirmLoading={decide.isPending}
        destroyOnHidden
      >
        <ErrorNotice error={decide.error} />
        <Form form={decisionForm} layout="vertical" onFinish={(values) => decide.mutate(values)}>
          <Form.Item name="approved" label="审批结果" rules={[{ required: true }]}>
            <Select
              options={[
                { value: true, label: '批准' },
                { value: false, label: '拒绝' },
              ]}
            />
          </Form.Item>
          <Form.Item name="days" label="有效天数" rules={[{ required: true }]}>
            <Select options={['1', '7', '30', '90', '365'].map((value) => ({ value }))} />
          </Form.Item>
          <Form.Item name="decision" label="审批说明" rules={[{ required: true, max: 1000 }]}>
            <Input.TextArea />
          </Form.Item>
        </Form>
      </Modal>
    </Panel>
  );
}
