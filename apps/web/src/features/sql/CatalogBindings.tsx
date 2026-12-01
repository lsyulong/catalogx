import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Drawer, Form, Input, Modal, Popconfirm, Space, Table } from 'antd';
import { ErrorNotice } from '../../components/Page';
import { api } from '../../services/api';
import type { CatalogBinding } from '../../services/types';

interface Values {
  metalake: string;
  catalog: string;
  queryCatalog: string;
}
export function CatalogBindings({
  workspaceId,
  open,
  onClose,
}: {
  workspaceId: string;
  open: boolean;
  onClose: () => void;
}) {
  const client = useQueryClient();
  const [editing, setEditing] = useState<CatalogBinding | null | undefined>();
  const [form] = Form.useForm<Values>();
  const query = useQuery({
    queryKey: ['catalog-bindings', workspaceId],
    enabled: open,
    queryFn: ({ signal }) =>
      api<CatalogBinding[]>('/analyses/bindings', { workspace: workspaceId, signal }),
  });
  const save = useMutation({
    mutationFn: (values: Values) =>
      api<CatalogBinding>(editing ? `/analyses/bindings/${editing.id}` : '/analyses/bindings', {
        method: editing ? 'PUT' : 'POST',
        workspace: workspaceId,
        body: { ...values, version: editing?.version },
      }),
    onSuccess: () => {
      setEditing(undefined);
      void client.invalidateQueries({ queryKey: ['catalog-bindings', workspaceId] });
    },
  });
  const remove = useMutation({
    mutationFn: (item: CatalogBinding) =>
      api(`/analyses/bindings/${item.id}?version=${item.version}`, {
        method: 'DELETE',
        workspace: workspaceId,
      }),
    onSuccess: () => client.invalidateQueries({ queryKey: ['catalog-bindings', workspaceId] }),
  });
  return (
    <>
      <Drawer title="目录查询映射" width={780} open={open} onClose={onClose}>
        <p>
          声明 Gravitino 来源目录与 SwanLake
          已挂载查询目录的对应关系。此配置不会自动挂载数据，也不会授予上游数据权限。
        </p>
        <Button
          type="primary"
          style={{ marginBottom: 16 }}
          onClick={() => {
            save.reset();
            form.resetFields();
            setEditing(null);
          }}
        >
          新增映射
        </Button>
        <ErrorNotice error={query.error ?? remove.error} />
        <Table<CatalogBinding>
          rowKey="id"
          dataSource={query.data}
          loading={query.isLoading}
          pagination={{ hideOnSinglePage: true, pageSize: 10, showSizeChanger: false }}
          columns={[
            { title: 'Metalake', dataIndex: 'metalake' },
            { title: '来源目录', dataIndex: 'catalog' },
            { title: '查询目录别名', dataIndex: 'queryCatalog' },
            {
              title: '操作',
              render: (_, item) => (
                <Space>
                  <Button
                    type="link"
                    onClick={() => {
                      save.reset();
                      form.setFieldsValue(item);
                      setEditing(item);
                    }}
                  >
                    修改
                  </Button>
                  <Popconfirm
                    title="删除此查询映射？"
                    onConfirm={() => remove.mutateAsync(item).catch(() => undefined)}
                  >
                    <Button type="link" danger>
                      删除
                    </Button>
                  </Popconfirm>
                </Space>
              ),
            },
          ]}
        />
      </Drawer>
      <Modal
        title={editing ? '修改查询映射' : '新增查询映射'}
        open={editing !== undefined}
        onCancel={() => setEditing(undefined)}
        footer={null}
        destroyOnHidden
      >
        <ErrorNotice error={save.error} />
        <Form form={form} layout="vertical" onFinish={(values) => save.mutate(values)}>
          {(['metalake', 'catalog', 'queryCatalog'] as const).map((name, index) => (
            <Form.Item
              key={name}
              name={name}
              label={['Metalake', '来源目录', 'SwanLake 查询目录别名'][index]}
              rules={[{ required: true, max: 128, whitespace: true }]}
            >
              <Input disabled={Boolean(editing && name !== 'queryCatalog')} />
            </Form.Item>
          ))}
          <Button type="primary" htmlType="submit" loading={save.isPending}>
            保存映射
          </Button>
        </Form>
      </Modal>
    </>
  );
}
