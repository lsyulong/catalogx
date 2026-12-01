import { useQuery } from '@tanstack/react-query';
import { Descriptions, Empty, Spin, Tabs } from 'antd';
import { date, ErrorNotice, kinds } from '../../components/Page';
import { api } from '../../services/api';
import type { Asset } from '../../services/types';
import type { components } from '../../services/generated/api';
import { DocumentView } from '../catalog/DocumentView';
import { SourceColumns } from '../catalog/SourceColumns';
import { AssetGovernance } from '../governance/AssetGovernance';
import { SourceObservation } from '../sync/SourceObservation';
import { useAuth } from '../../app/auth';
import { AssetVectorSearch } from './AssetVectorSearch';

export function AssetDetails({
  asset,
  workspaceId,
  onSelect,
}: {
  asset: Asset;
  workspaceId: string;
  onSelect: (asset: Asset) => void;
}) {
  const { session, workspace } = useAuth();
  const vectors = useQuery({
    queryKey: ['asset-vector-search', workspaceId, asset.id, asset.version],
    enabled:
      session?.user.administrator === true &&
      workspace?.role === 'OWNER' &&
      asset.kind === 'TABLE' &&
      Boolean(asset.source?.startsWith('gravitino+instance://')),
    queryFn: ({ signal }) =>
      api<components['schemas']['AssetVectorSearch']>(`/assets/${asset.id}/vector-search`, {
        workspace: workspaceId,
        signal,
      }),
    retry: false,
  });
  const vectorFields = vectors.data;
  const profile = useQuery({
    queryKey: ['asset-profile', workspaceId, asset.id],
    queryFn: ({ signal }) =>
      api<components['schemas']['AssetProfile']>(`/assets/${asset.id}/profile`, {
        workspace: workspaceId,
        signal,
      }),
  });
  return (
    <Tabs
      items={[
        {
          key: 'overview',
          label: '概览',
          children: (
            <>
              <Descriptions
                column={{ xs: 1, sm: 2 }}
                layout="vertical"
                items={[
                  { key: 'name', label: '资产名称', children: asset.name },
                  { key: 'kind', label: '资产类型', children: kinds[asset.kind] },
                  {
                    key: 'qualifiedName',
                    label: '完整名称',
                    span: 'filled',
                    children: (
                      <code style={{ overflowWrap: 'anywhere' }}>{asset.qualifiedName}</code>
                    ),
                  },
                  {
                    key: 'description',
                    label: '业务描述',
                    span: 'filled',
                    children: asset.description || '尚未填写描述',
                  },
                  { key: 'createdAt', label: '登记时间', children: date(asset.createdAt) },
                  { key: 'updatedAt', label: '最近更新', children: date(asset.updatedAt) },
                ]}
              />
              {asset.source && (
                <>
                  <SourceObservation key={asset.id} assetId={asset.id} />
                  <ErrorNotice error={vectors.error} />
                  <details style={{ marginTop: 16 }}>
                    <summary>查看来源引用</summary>
                    <code style={{ overflowWrap: 'anywhere' }}>{asset.source}</code>
                  </details>
                </>
              )}
            </>
          ),
        },
        {
          key: 'schema',
          label: '字段与结构',
          children: (
            <>
              <ErrorNotice error={profile.error} />
              <Spin spinning={profile.isLoading}>
                {profile.data && Object.keys(profile.data.metadata).length > 0 ? (
                  <>
                    {Array.isArray(profile.data.metadata.columns) && (
                      <SourceColumns columns={profile.data.metadata.columns} />
                    )}
                    {Object.entries(profile.data.metadata)
                      .filter(
                        ([key, value]) =>
                          !['columns', 'name', 'comment'].includes(key) &&
                          value != null &&
                          (typeof value !== 'object' || Object.keys(value).length > 0),
                      )
                      .map(([key, value]) => (
                        <DocumentView key={key} value={{ [key]: value }} />
                      ))}
                  </>
                ) : (
                  <Empty description="暂无来源字段。可从「接入数据」登记来源资产并采集字段。" />
                )}
              </Spin>
            </>
          ),
        },
        {
          key: 'lineage',
          label: '血缘与治理',
          children: <AssetGovernance key={asset.id} assetId={asset.id} onSelect={onSelect} />,
        },
        ...(vectorFields?.vectors.length && vectorFields.labels.length
          ? [
              {
                key: 'vectors',
                label: '向量检索',
                children: (
                  <AssetVectorSearch
                    key={`${workspaceId}/${asset.id}`}
                    assetId={asset.id}
                    workspaceId={workspaceId}
                    fields={vectorFields}
                  />
                ),
              },
            ]
          : []),
      ]}
    />
  );
}
