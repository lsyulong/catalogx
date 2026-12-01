import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Button, Form, Input, Modal, Select } from 'antd';
import { ErrorNotice } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';

type S = components['schemas'];

export function ExecutionProfileDialog({
  workspaceId,
  onCreated,
}: {
  workspaceId: string;
  onCreated: (profileId: string) => void;
}) {
  const [open, setOpen] = useState(false);
  const [form] = Form.useForm<S['ExecutionProfileInput']>();
  const connections = useQuery({
    queryKey: ['connections', workspaceId, 'execution'],
    enabled: open,
    queryFn: ({ signal }) =>
      api<S['ConnectionPage']>('/connections?size=100', { workspace: workspaceId, signal }),
  });
  const create = useMutation({
    mutationFn: (body: S['ExecutionProfileInput']) =>
      api<S['ExecutionProfile']>('/execution/profiles', {
        method: 'POST',
        workspace: workspaceId,
        body,
      }),
    onSuccess: (value) => {
      setOpen(false);
      onCreated(value.id);
    },
  });
  return (
    <>
      <Button
        onClick={() => {
          create.reset();
          form.resetFields();
          setOpen(true);
        }}
      >
        配置执行连接
      </Button>
      <Modal
        title="配置数据库分析连接"
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => form.submit()}
        confirmLoading={create.isPending}
        destroyOnHidden
      >
        <ErrorNotice error={create.error ?? connections.error} />
        <Form form={form} layout="vertical" onFinish={(values) => create.mutate(values)}>
          <Form.Item name="name" label="计划名称" rules={[{ required: true, max: 120 }]}>
            <Input />
          </Form.Item>
          <Form.Item name="catalogConnectionId" label="目录连接" rules={[{ required: true }]}>
            <Select
              options={connections.data?.items
                .filter(
                  (c) =>
                    c.provider === 'gravitino' &&
                    c.enabled &&
                    c.scopeMetalake &&
                    c.scopeCatalog &&
                    c.scopeMetalake !== '*' &&
                    c.scopeCatalog !== '*',
                )
                .map((c) => ({ value: c.id, label: c.name }))}
              onChange={(value) => {
                const c = connections.data?.items.find((c) => c.id === value);
                form.setFieldsValue({ metalake: c?.scopeMetalake, catalog: c?.scopeCatalog });
              }}
            />
          </Form.Item>
          <Form.Item name="queryConnectionId" label="执行连接" rules={[{ required: true }]}>
            <Select
              options={connections.data?.items
                .filter((c) => c.provider === 'swanlake' && c.enabled)
                .map((c) => ({ value: c.id, label: c.name }))}
            />
          </Form.Item>
          <Form.Item name="metalake" label="Metalake" rules={[{ required: true }]}>
            <Input readOnly />
          </Form.Item>
          <Form.Item name="catalog" label="Catalog" rules={[{ required: true }]}>
            <Input readOnly />
          </Form.Item>
          <Form.Item
            name="sourceSchema"
            label="MySQL 来源数据库"
            extra="MySQL 必填，用于限定数据库范围；PostgreSQL 和 Iceberg 请留空。"
            rules={[
              {
                max: 128,
                pattern: /^[A-Za-z_][A-Za-z0-9_.-]{0,127}$/,
                message: '使用字母、数字、下划线、点或短横线',
              },
            ]}
          >
            <Input placeholder="例如 catalogx_poc" />
          </Form.Item>
          <Form.Item
            name="queryCatalog"
            label="查询别名"
            rules={[{ required: true, pattern: /^[A-Za-z_][A-Za-z0-9_.-]{0,127}$/ }]}
          >
            <Input placeholder="例如 commerce" />
          </Form.Item>
        </Form>
      </Modal>
    </>
  );
}
