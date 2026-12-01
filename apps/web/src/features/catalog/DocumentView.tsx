import { Descriptions, Empty, Table, Tag } from 'antd';
import { entries, label } from './schema-utils';

export function DocumentView({ value, depth = 0 }: { value: unknown; depth?: number }) {
  if (value === null || value === undefined) return <span>—</span>;
  if (typeof value === 'boolean') return <Tag>{value ? '是' : '否'}</Tag>;
  if (typeof value !== 'object')
    return (
      <span style={{ whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>{String(value)}</span>
    );
  if (depth > 6) return <span>内容层级较深，请从对应对象详情查看。</span>;
  if (Array.isArray(value)) {
    if (!value.length) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无对象" />;
    const rows = value.map((item, index) => ({
      index,
      ...(typeof item === 'object' && item !== null ? entries(item) : { value: item }),
    }));
    const keys = [...new Set(rows.flatMap((row) => Object.keys(row)))].filter(
      (key) => key !== 'index',
    );
    return (
      <Table
        rowKey="index"
        size="small"
        scroll={{ x: 'max-content' }}
        pagination={{ hideOnSinglePage: true, pageSize: 10, showSizeChanger: false }}
        dataSource={rows}
        columns={keys.map((key) => ({
          title: label(key),
          dataIndex: key,
          render: (child) => (
            <div style={{ maxWidth: 480 }}>
              <DocumentView value={child} depth={depth + 1} />
            </div>
          ),
        }))}
      />
    );
  }
  const fields = Object.entries(entries(value)).filter(([key]) => key !== 'code');
  if (!fields.length) return <span>操作已完成。</span>;
  return (
    <Descriptions
      column={1}
      layout="vertical"
      bordered
      size="small"
      items={fields.map(([key, child]) => ({
        key,
        label: label(key),
        children: <DocumentView value={child} depth={depth + 1} />,
      }))}
    />
  );
}
