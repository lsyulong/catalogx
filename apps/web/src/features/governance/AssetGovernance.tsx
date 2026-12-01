import { LineageGraph } from './LineageGraph';
import { useMemo, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Button, Descriptions, Empty, Form, Input, Modal, Select, Switch, Table, Tag } from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Panel } from '../../components/Page';
import { api } from '../../services/api';
import { Link } from 'react-router-dom';
import type { components } from '../../services/generated/api';
type S = components['schemas'];
export function AssetGovernance({
  assetId,
  onSelect,
}: {
  assetId: string;
  onSelect?: (asset: S['Asset']) => void;
}) {
  const { workspace } = useAuth();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const [page, setPage] = useState(1);
  const [form] = Form.useForm<S['AssetProfileInput']>();
  const profile = useQuery({
    queryKey: ['asset-profile', workspace?.id, assetId],
    queryFn: ({ signal }) =>
      api<S['AssetProfile']>(`/assets/${assetId}/profile`, { workspace: workspace!.id, signal }),
  });
  const edges = useQuery({
    queryKey: ['asset-lineage', workspace?.id, assetId, page],
    queryFn: ({ signal }) =>
      api<S['LineageEdgePage']>(`/assets/${assetId}/lineage?page=${page}`, {
        workspace: workspace!.id,
        signal,
      }),
  });
  const nodeIds = useMemo(
    () =>
      [
        ...new Set([
          assetId,
          ...(edges.data?.items ?? []).flatMap((edge) => [edge.sourceId, edge.targetId]),
        ]),
      ].sort(),
    [assetId, edges.data?.items],
  );
  const nodes = useQuery({
    queryKey: ['lineage-nodes', workspace!.id, nodeIds],
    enabled: Boolean(edges.data?.items.length),
    queryFn: ({ signal }) =>
      api<S['Asset'][]>('/assets/lookup', {
        method: 'POST',
        workspace: workspace!.id,
        body: { ids: nodeIds },
        signal,
      }),
  });
  const byId = new Map(nodes.data?.map((asset) => [asset.id, asset]));
  const assetLabel = (id: string) => {
    const asset = byId.get(id);
    if (!asset) return nodes.isLoading ? '加载资产…' : '资产不可见';
    return onSelect ? (
      <Button type="link" title={asset.qualifiedName} onClick={() => onSelect(asset)}>
        {asset.name}
      </Button>
    ) : (
      <span title={asset.qualifiedName}>{asset.name}</span>
    );
  };
  const save = useMutation({
    mutationFn: (body: S['AssetProfileInput']) =>
      api(`/assets/${assetId}/profile`, {
        method: 'PUT',
        workspace: workspace!.id,
        body: { ...body, version: profile.data!.version },
      }),
    onSuccess: () => {
      setOpen(false);
      void client.invalidateQueries({ queryKey: ['asset-profile', workspace?.id, assetId] });
      void client.invalidateQueries({ queryKey: ['assets', workspace?.id] });
    },
  });
  return (
    <Panel
      title="工作空间治理"
      level={3}
      description="维护本空间的标签、负责人和可见范围。"
      actions={
        <>
          {workspace?.role === 'OWNER' && profile.data && (
            <Button
              onClick={() => {
                save.reset();
                form.resetFields();
                form.setFieldsValue(profile.data!);
                setOpen(true);
              }}
            >
              编辑治理信息
            </Button>
          )}
        </>
      }
    >
      <ErrorNotice error={profile.error ?? edges.error ?? nodes.error} />
      {profile.data && (
        <Descriptions
          column={1}
          items={[
            {
              key: 'tags',
              label: '标签',
              children: profile.data.tags.length
                ? profile.data.tags.map((t) => <Tag key={t}>{t}</Tag>)
                : '未设置',
            },
            { key: 'owner', label: '负责人标识', children: profile.data.ownerId || '未设置' },
            {
              key: 'status',
              label: '认证状态',
              children:
                (
                  { DRAFT: '待认证', CERTIFIED: '已认证', DEPRECATED: '已弃用' } as Record<
                    string,
                    string
                  >
                )[profile.data.status] ?? profile.data.status,
            },
            {
              key: 'visibility',
              label: '可见性',
              children: profile.data.restricted ? '仅所有者和获授权成员' : '空间内可见',
            },
            {
              key: 'freshness',
              label: '来源观测',
              children: profile.data.observedAt || '尚未采集详情',
            },
          ]}
        />
      )}
      <p>这些标签和负责人属于当前工作空间；来源系统的设置在来源治理中管理。</p>
      <h3>资产血缘</h3>
      <LineageGraph
        assetId={assetId}
        edges={edges.data?.items ?? []}
        assets={nodes.data ?? []}
        onSelect={onSelect}
      />
      {Boolean(edges.data?.items.length) && (
        <Table
          size="small"
          scroll={{ x: 750 }}
          rowKey="id"
          dataSource={edges.data?.items}
          expandable={{
            rowExpandable: (edge) => Boolean(edge.columns?.length),
            expandedRowRender: (edge) => (
              <Table
                size="small"
                aria-label="列级血缘"
                rowKey={(link) => JSON.stringify([link.sourceColumn, link.targetColumn])}
                dataSource={edge.columns ?? []}
                pagination={{ pageSize: 10, hideOnSinglePage: true, showSizeChanger: false }}
                columns={[
                  { title: '来源字段', dataIndex: 'sourceColumn' },
                  { title: '目标字段', dataIndex: 'targetColumn' },
                ]}
              />
            ),
          }}
          locale={{ emptyText: <Empty description="尚未接收此资产的血缘事件" /> }}
          pagination={{
            current: page,
            total: edges.data?.total,
            pageSize: 20,
            onChange: setPage,
            hideOnSinglePage: true,
            showSizeChanger: false,
          }}
          columns={[
            { title: '来源资产', dataIndex: 'sourceId', render: assetLabel },
            { title: '目标资产', dataIndex: 'targetId', render: assetLabel },
            { title: '事件来源', dataIndex: 'source' },
            { title: '观测时间', dataIndex: 'observedAt' },
          ]}
        />
      )}
      <p>
        <Link to={`/members?asset=${encodeURIComponent(assetId)}`}>
          {workspace?.role === 'OWNER' ? '查看访问申请与授权' : '申请此资产权限'}
        </Link>
      </p>
      <Modal
        title="治理信息"
        open={open}
        onCancel={() => setOpen(false)}
        onOk={() => form.submit()}
        confirmLoading={save.isPending}
        destroyOnHidden
      >
        <ErrorNotice error={save.error} />
        <Form form={form} layout="vertical" onFinish={(values) => save.mutate(values)}>
          <Form.Item name="tags" label="标签">
            <Select mode="tags" />
          </Form.Item>
          <Form.Item name="ownerId" label="负责人用户标识（须为空间成员）">
            <Input />
          </Form.Item>
          <Form.Item name="status" label="状态">
            <Select
              options={[
                { value: 'DRAFT', label: '待认证' },
                { value: 'CERTIFIED', label: '已认证' },
                { value: 'DEPRECATED', label: '已弃用' },
              ]}
            />
          </Form.Item>
          <Form.Item name="restricted" label="限制可见性" valuePropName="checked">
            <Switch />
          </Form.Item>
        </Form>
      </Modal>
    </Panel>
  );
}
