import { Link } from 'react-router-dom';
import {
  Breadcrumb,
  Button,
  Descriptions,
  Empty,
  Input,
  Select,
  Space,
  Table,
  Tabs,
  Tag,
  Tree,
} from 'antd';
import { ErrorNotice, kinds, Panel } from '../../components/Page';
import { label } from '../catalog/schema-utils';
import { DocumentView } from '../catalog/DocumentView';
import { SourceColumns } from '../catalog/SourceColumns';
import styles from '../../styles/console.module.css';
import { operations, useSourceExplorer } from './useSourceExplorer';

export function SourceExplorer() {
  const state = useSourceExplorer();
  const {
    allowed,
    connections,
    available,
    connection,
    connectionId,
    schema,
    kind,
    name,
    search,
    schemas,
    objects,
    detail,
    extra,
    register,
    selectConnection,
    selectKind,
    selectName,
    selectSchema,
    setSearch,
    schemaNames,
    objectNames,
  } = state;
  if (!allowed) return null;
  if (connections.isLoading) return <p role="status">正在加载来源连接…</p>;
  if (connections.error) return <ErrorNotice error={connections.error} />;
  if (!available.length)
    return (
      <Empty description="当前工作空间尚未配置可浏览的目录连接">
        <Link to="/services">前往数据连接配置来源</Link>
      </Empty>
    );
  let emptyMessage = '当前 Schema 下没有此类对象';
  if (!schema) emptyMessage = '选择 Schema 后查看来源对象';
  else if (objects.isError) emptyMessage = '读取失败，请检查连接器支持范围和访问权限';
  else if (search) emptyMessage = '没有找到匹配的对象';
  return (
    <Panel
      title="来源对象"
      description="选择连接和 Schema，查看对象详情。"
      actions={
        <Select
          aria-label="目录连接"
          style={{ width: 300, maxWidth: '100%' }}
          placeholder="选择已绑定目录的连接"
          value={connectionId || undefined}
          options={available.map((c) => ({ value: c.id, label: c.name }))}
          onChange={selectConnection}
        />
      }
    >
      <ErrorNotice
        error={
          connections.error ??
          schemas.error ??
          objects.error ??
          detail.error ??
          extra.error ??
          register.error
        }
      />
      <p className={styles.muted}>登记会保存来源引用和元数据。修改来源对象请到「数据源目录」。</p>
      <Breadcrumb
        items={[
          { title: connection?.scopeMetalake || 'Metalake' },
          { title: connection?.scopeCatalog || 'Catalog' },
          { title: schema || 'Schema' },
          { title: name || '资产' },
        ]}
      />
      <div className={styles.sourceGrid}>
        <div className={styles.sourceTree}>
          <h3>Schema</h3>
          <Tree
            height={Math.min(360, Math.max(88, schemaNames.length * 32))}
            virtual
            aria-label="Schema 导航"
            treeData={schemaNames.map((value) => ({
              key: value,
              title: value,
            }))}
            selectedKeys={schema ? [schema] : []}
            onSelect={(keys) => selectSchema(String(keys[0] ?? ''))}
          />
        </div>
        <div className={styles.sourceResults}>
          <Space wrap>
            <Select
              aria-label="资产类型"
              value={kind}
              options={Object.keys(operations).map((value) => ({
                value,
                label: kinds[value] ?? value,
              }))}
              onChange={selectKind}
            />
            <Input.Search
              aria-label="筛选来源资产"
              placeholder="按名称筛选当前 Schema"
              value={search}
              onChange={(event) => setSearch(event.target.value)}
            />
          </Space>
          <Table
            pagination={{ hideOnSinglePage: true, pageSize: 10, showSizeChanger: false }}
            size="small"
            rowKey="name"
            loading={objects.isLoading}
            dataSource={objectNames
              .filter((value) => value.toLowerCase().includes(search.toLowerCase()))
              .map((value) => ({ name: value }))}
            locale={{ emptyText: <Empty description={emptyMessage} /> }}
            columns={[
              {
                title: kinds[kind],
                dataIndex: 'name',
                render: (value) => (
                  <Button type="link" onClick={() => selectName(String(value))}>
                    {value}
                  </Button>
                ),
              },
            ]}
          />
          {name && <SourceObjectDetails state={state} />}
        </div>
      </div>
    </Panel>
  );
}

function SourceObjectDetails({ state }: { state: ReturnType<typeof useSourceExplorer> }) {
  const { detail, name, kind, register, extra } = state;
  const raw = detail.data?.response.document[operations[kind][2]];
  const document =
    raw && typeof raw === 'object' && !Array.isArray(raw) ? (raw as Record<string, unknown>) : {};
  const columns = Array.isArray(document.columns)
    ? (document.columns as Record<string, unknown>[])
    : [];
  return (
    <Panel
      title={
        <Space wrap>
          {name}
          <Tag>{kinds[kind]}</Tag>
        </Space>
      }
      level={3}
      actions={
        <Space wrap>
          <Button
            disabled={!detail.isSuccess || document.name !== name}
            onClick={() => register.mutate()}
            loading={register.isPending}
          >
            {register.isSuccess ? '重新采集元数据' : '登记资产'}
          </Button>
          <Button onClick={() => void detail.refetch()}>刷新详情</Button>
        </Space>
      }
    >
      <Tabs
        items={[
          {
            key: 'overview',
            label: '概览',
            children: (
              <Descriptions
                column={1}
                items={[
                  'name',
                  'comment',
                  'type',
                  'functionType',
                  'returnType',
                  'storageLocations',
                  'aliases',
                ]
                  .filter((key) => key in document)
                  .map((key) => ({
                    key,
                    label: label(key),
                    children: <DocumentView value={document[key]} />,
                  }))}
              />
            ),
          },
          ...(kind === 'TABLE' || kind === 'VIEW'
            ? [
                {
                  key: 'columns',
                  label: `字段（${columns.length}）`,
                  children: <SourceColumns columns={columns} />,
                },
              ]
            : []),
          {
            key: 'related',
            label:
              kind === 'TABLE'
                ? '分区与布局'
                : kind === 'MODEL'
                  ? '模型版本'
                  : kind === 'FILESET'
                    ? '文件'
                    : '元数据',
            children: (
              <>
                <Space>
                  {kind === 'TABLE' && (
                    <Button onClick={() => extra.mutate('listPartitions')}>读取分区</Button>
                  )}
                  {kind === 'MODEL' && (
                    <Button onClick={() => extra.mutate('listModelVersions')}>读取版本</Button>
                  )}
                  {kind === 'FILESET' && (
                    <Button onClick={() => extra.mutate('listFilesetFiles')}>列出文件</Button>
                  )}
                </Space>
                <DocumentView
                  value={extra.data?.response.document ?? document.partitioning ?? document}
                />
              </>
            ),
          },
          { key: 'raw', label: '结构详情', children: <DocumentView value={document} /> },
        ]}
      />
    </Panel>
  );
}
