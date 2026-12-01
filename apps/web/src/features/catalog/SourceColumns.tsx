import { Empty, Table, Tag } from 'antd';
import { entries } from './schema-utils';

function display(value: unknown): string {
  if (value === null || value === undefined) return '—';
  if (typeof value !== 'object') return String(value);
  const object = entries(value);
  if (object.type === 'external' && typeof object.catalogString === 'string')
    return object.catalogString;
  if (object.type === 'literal') return display(object.value);
  return JSON.stringify(value);
}

export function SourceColumns({ columns }: { columns: unknown[] }) {
  if (!columns.length)
    return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="来源暂未提供字段结构" />;
  return (
    <Table
      size="small"
      rowKey={(_, index) => String(index)}
      dataSource={columns.map(entries)}
      scroll={{ x: 'max-content' }}
      pagination={{ hideOnSinglePage: true, pageSize: 20, showSizeChanger: false }}
      columns={[
        {
          title: '字段名',
          dataIndex: 'name',
          render: (value) => <strong>{display(value)}</strong>,
        },
        {
          title: '数据类型',
          dataIndex: 'type',
          render: (value) => (
            <code
              style={{
                display: 'block',
                maxWidth: 320,
                whiteSpace: 'pre-wrap',
                overflowWrap: 'anywhere',
              }}
            >
              {display(value)}
            </code>
          ),
        },
        {
          title: '可为空',
          dataIndex: 'nullable',
          render: (value) => (typeof value === 'boolean' ? <Tag>{value ? '是' : '否'}</Tag> : '—'),
        },
        {
          title: '默认值',
          dataIndex: 'defaultValue',
          render: (value) => (
            <span
              style={{
                display: 'block',
                maxWidth: 240,
                whiteSpace: 'pre-wrap',
                overflowWrap: 'anywhere',
              }}
            >
              {display(value)}
            </span>
          ),
        },
        {
          title: '说明',
          dataIndex: 'comment',
          render: (value) => (
            <span
              style={{
                display: 'block',
                maxWidth: 320,
                whiteSpace: 'pre-wrap',
                overflowWrap: 'anywhere',
              }}
            >
              {display(value)}
            </span>
          ),
        },
      ]}
    />
  );
}
