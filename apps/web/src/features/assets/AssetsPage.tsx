import { ManagedAssetPreview } from '../sql/ManagedAssetPreview';
import { AssetDetails } from './AssetDetails';
import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
  App,
  Button,
  Drawer,
  Empty,
  Form,
  Input,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
} from 'antd';
import { Link, useSearchParams } from 'react-router-dom';
import { useAuth } from '../../app/auth';
import {
  date,
  ErrorNotice,
  KindTag,
  kinds,
  Page,
  Panel,
  WorkspaceRequired,
} from '../../components/Page';
import { api } from '../../services/api';
import type { Asset } from '../../services/types';
import { assetsQuery } from './queries';
import styles from '../../styles/console.module.css';
import { Icon } from '../../components/Icon';

interface AssetInput {
  name: string;
  qualifiedName: string;
  kind: Asset['kind'];
  description: string;
}
export default function AssetsPage() {
  const { session, workspace } = useAuth();
  const client = useQueryClient();
  const { message } = App.useApp();
  const [params, setParams] = useSearchParams();
  const [editing, setEditing] = useState<Asset | null>(null);
  const [viewing, setViewing] = useState<Asset | null>(null);
  const [open, setOpen] = useState(params.get('new') === '1');
  const [form] = Form.useForm<AssetInput>();
  const search = params.get('search') ?? '';
  const parsed = Number(params.get('page') ?? 1);
  const page = Number.isInteger(parsed) && parsed >= 1 ? parsed : 1;
  const query = useQuery(assetsQuery(workspace?.id, search, page));
  const writable = workspace && workspace.role !== 'VIEWER';
  useEffect(() => {
    setOpen(false);
    setEditing(null);
    setViewing(null);
  }, [workspace?.id]);
  useEffect(() => {
    if (params.get('new') === '1') {
      setOpen(true);
      form.resetFields();
    }
  }, [params, form]);
  async function refresh() {
    await client.invalidateQueries({ queryKey: ['assets', workspace?.id] });
    await client.invalidateQueries({ queryKey: ['audit', workspace?.id] });
  }
  const save = useMutation({
    mutationFn: (values: AssetInput) =>
      api<Asset>(editing ? `/assets/${editing.id}` : '/assets', {
        method: editing ? 'PUT' : 'POST',
        workspace: workspace?.id,
        body: editing
          ? { name: values.name, description: values.description ?? '', version: editing.version }
          : { ...values, description: values.description ?? '' },
      }),
    onSuccess: async () => {
      setOpen(false);
      setEditing(null);
      setParams((previous) => {
        previous.delete('new');
        return previous;
      });
      form.resetFields();
      await refresh();
      void message.success('资产已保存');
    },
  });
  const remove = useMutation({
    mutationFn: (asset: Asset) =>
      api(`/assets/${asset.id}?version=${asset.version}`, {
        method: 'DELETE',
        workspace: workspace?.id,
      }),
    onSuccess: async () => {
      await refresh();
      void message.success('资产已移除');
    },
    onError: (error) => {
      void message.error(error.message);
    },
  });
  function create() {
    setEditing(null);
    save.reset();
    form.resetFields();
    setOpen(true);
  }
  function edit(asset: Asset) {
    setEditing(asset);
    save.reset();
    form.setFieldsValue(asset);
    setOpen(true);
  }
  function close() {
    setOpen(false);
    setEditing(null);
    save.reset();
    setParams((previous) => {
      previous.delete('new');
      return previous;
    });
  }
  return (
    <Page
      title="资产目录"
      subtitle="查找已登记的资产，查看字段、血缘和治理信息。"
      actions={
        <>
          <Button icon={<Icon name="refresh" size={17} />} onClick={() => void query.refetch()}>
            刷新
          </Button>
          {writable && (
            <Button type="primary" icon={<Icon name="plus" size={17} />} onClick={create}>
              登记资产
            </Button>
          )}
        </>
      }
    >
      <WorkspaceRequired>
        <Panel title="工作空间资产" flush>
          <div className={styles.toolbar}>
            <Input.Search
              key={search}
              aria-label="搜索资产"
              placeholder="搜索资产名称或完整名称"
              defaultValue={search}
              maxLength={120}
              allowClear
              style={{ width: 360 }}
              onSearch={(value) => setParams(value ? { search: value, page: '1' } : {})}
            />
            <span className={styles.muted}>共 {query.data?.total ?? 0} 项资产</span>
          </div>
          <ErrorNotice error={query.error} />
          <Table<Asset>
            rowKey="id"
            loading={query.isLoading}
            dataSource={query.data?.items}
            scroll={{ x: 850 }}
            locale={{
              emptyText: <Empty description={search ? '没有找到匹配的资产' : '还没有登记资产'} />,
            }}
            pagination={{
              current: page,
              pageSize: 20,
              total: query.data?.total ?? 0,
              showSizeChanger: false,
              hideOnSinglePage: true,
              onChange: (value) =>
                setParams((previous) => {
                  previous.set('page', String(value));
                  return previous;
                }),
            }}
            columns={[
              {
                title: '资产',
                key: 'name',
                render: (_, asset) => (
                  <div className={styles.nameCell}>
                    <Button
                      type="link"
                      className={styles.nameButton}
                      onClick={() => setViewing(asset)}
                    >
                      {asset.name}
                    </Button>
                    <small>{asset.qualifiedName}</small>
                  </div>
                ),
              },
              {
                title: '类型',
                dataIndex: 'kind',
                width: 100,
                render: (kind) => <KindTag kind={kind} />,
              },
              { title: '状态', width: 110, render: () => <Tag color="green">已登记</Tag> },
              { title: '最近更新', dataIndex: 'updatedAt', width: 180, render: date },
              {
                title: '操作',
                width: 130,
                render: (_, asset) =>
                  writable ? (
                    <Space>
                      <Button type="link" size="small" onClick={() => edit(asset)}>
                        编辑
                      </Button>
                      <Popconfirm
                        title="移除这份资产登记？"
                        description="只移除当前工作空间的登记。"
                        okText="确认移除"
                        cancelText="取消"
                        onConfirm={() => remove.mutateAsync(asset).catch(() => undefined)}
                      >
                        <Button type="link" danger size="small">
                          移除
                        </Button>
                      </Popconfirm>
                    </Space>
                  ) : (
                    <span className={styles.muted}>只读访问</span>
                  ),
              },
            ]}
          />
        </Panel>
        <p className={styles.footnote}>已配置来源映射的数据表，可在资产详情中生成预览 SQL。</p>
        <Drawer
          title={editing ? '编辑资产' : '登记资产'}
          open={open && Boolean(writable)}
          width={480}
          onClose={close}
          destroyOnHidden
        >
          <ErrorNotice error={save.error} />
          <Form
            form={form}
            layout="vertical"
            initialValues={{ kind: 'TABLE', description: '' }}
            requiredMark={false}
            onFinish={(values) => save.mutate(values)}
          >
            <Form.Item
              name="name"
              label="资产名称"
              rules={[{ required: true, max: 120, whitespace: true }]}
            >
              <Input placeholder="例如：订单事实表" />
            </Form.Item>
            <Form.Item
              name="qualifiedName"
              label="完整名称"
              rules={[{ required: true, max: 255, whitespace: true }]}
            >
              <Input disabled={Boolean(editing)} placeholder="commerce.sales.orders" />
            </Form.Item>
            <Form.Item name="kind" label="资产类型" rules={[{ required: true }]}>
              <Select
                disabled={Boolean(editing)}
                options={Object.entries(kinds).map(([value, label]) => ({ value, label }))}
              />
            </Form.Item>
            <Form.Item name="description" label="资产描述" rules={[{ max: 2000 }]}>
              <Input.TextArea
                rows={5}
                placeholder="说明这份资产的业务含义与用途"
                maxLength={2000}
                showCount
              />
            </Form.Item>
            <Space>
              <Button type="primary" htmlType="submit" loading={save.isPending}>
                保存资产
              </Button>
              <Button onClick={close}>取消</Button>
            </Space>
          </Form>
        </Drawer>
        <Drawer
          title="资产详情"
          open={viewing !== null}
          width={850}
          onClose={() => setViewing(null)}
          extra={
            <Space>
              {viewing?.kind === 'TABLE' &&
                viewing.source.startsWith('gravitino://') &&
                session?.user.administrator &&
                workspace?.role === 'OWNER' && (
                  <Link to={`/sql?asset=${encodeURIComponent(viewing.id)}`}>在 SQL 查询预览</Link>
                )}
              {viewing?.kind === 'TABLE' &&
                viewing.source.startsWith('gravitino+instance://') &&
                session?.user.administrator &&
                workspace?.role === 'OWNER' && (
                  <ManagedAssetPreview key={viewing.id} assetId={viewing.id} />
                )}
            </Space>
          }
          destroyOnHidden
        >
          {viewing && (
            <AssetDetails asset={viewing} workspaceId={workspace!.id} onSelect={setViewing} />
          )}
        </Drawer>
      </WorkspaceRequired>
    </Page>
  );
}
