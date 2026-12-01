import { useMutation } from '@tanstack/react-query';
import { Button, Form, Input, InputNumber, Select, Table, Typography } from 'antd';
import { ErrorNotice, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';

type Schema = components['schemas'];
type Values = { column: string; label: string; vector: string; limit: number };

export function AssetVectorSearch({
  assetId,
  workspaceId,
  fields,
}: {
  assetId: string;
  workspaceId: string;
  fields: Schema['AssetVectorSearch'];
}) {
  const [form] = Form.useForm<Values>();
  const column = Form.useWatch('column', form);
  const dimension = fields.vectors.find((field) => field.name === column)?.dimension;
  const query = useMutation({
    mutationFn: (body: Schema['AssetVectorSearchInput']) =>
      api<Schema['AssetVectorSearchResult']>(`/assets/${assetId}/vector-search`, {
        method: 'POST',
        workspace: workspaceId,
        body,
      }),
  });

  function submit(values: Values) {
    try {
      const vector: unknown = JSON.parse(values.vector);
      if (
        !Array.isArray(vector) ||
        vector.length !== dimension ||
        vector.some((value) => typeof value !== 'number' || !Number.isFinite(Math.fround(value)))
      ) {
        form.setFields([{ name: 'vector', errors: [`请输入 ${dimension} 个有限数值。`] }]);
        return;
      }
      query.mutate({ ...values, vector });
    } catch {
      form.setFields([{ name: 'vector', errors: ['请输入 JSON 数组，例如 [0.1, 0.8]。'] }]);
    }
  }

  return (
    <Panel
      title="向量检索"
      level={3}
      description="输入与向量字段维数一致的数值，查找最相似的记录。"
    >
      <Form
        form={form}
        layout="vertical"
        disabled={query.isPending}
        initialValues={{ column: fields.vectors[0].name, label: fields.labels[0], limit: 5 }}
        onValuesChange={() => query.reset()}
        onFinish={submit}
      >
        <Form.Item name="column" label="向量字段" rules={[{ required: true }]}>
          <Select
            options={fields.vectors.map(({ name, dimension: size }) => ({
              label: `${name}（${size} 维）`,
              value: name,
            }))}
          />
        </Form.Item>
        <Form.Item name="label" label="结果标识字段" rules={[{ required: true }]}>
          <Select options={fields.labels.map((label) => ({ label, value: label }))} />
        </Form.Item>
        <Form.Item
          name="vector"
          label={dimension ? `查询向量（${dimension} 维）` : '查询向量'}
          rules={[{ required: true, message: '请输入查询向量。' }]}
        >
          <Input.TextArea rows={3} maxLength={24000} placeholder="[0.1, 0.8, …]" />
        </Form.Item>
        <Form.Item name="limit" label="返回条数" rules={[{ required: true }]}>
          <InputNumber min={1} max={20} precision={0} />
        </Form.Item>
        <Button type="primary" htmlType="submit" loading={query.isPending}>
          检索近邻
        </Button>
      </Form>
      <ErrorNotice error={query.error} />
      {query.data && (
        <>
          <Typography.Paragraph type="secondary">L2 距离越小，记录越相近。</Typography.Paragraph>
          <Table
            size="small"
            pagination={false}
            rowKey="rank"
            dataSource={query.data.hits.map((hit, index) => ({ ...hit, rank: index + 1 }))}
            locale={{ emptyText: '没有检索到近邻记录' }}
            columns={[
              { title: '排名', dataIndex: 'rank', width: 72 },
              { title: '记录标识', dataIndex: 'label', render: (label) => label ?? '—' },
              {
                title: 'L2 距离',
                dataIndex: 'distance',
                width: 128,
                render: (value: number) => value.toPrecision(6),
              },
            ]}
          />
        </>
      )}
    </Panel>
  );
}
