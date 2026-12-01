import { useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Button, Select, Space, Tag } from 'antd';
import { Link } from 'react-router-dom';
import { useAuth } from '../../app/auth';
import { Icon } from '../../components/Icon';
import { ErrorNotice, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
import type { MetadataManifest, MetadataOutcome } from '../../services/types';
import { connectorTemplates } from '../catalog/connectorTemplates';
import { entries } from '../catalog/schema-utils';
import styles from '../../styles/console.module.css';

type Connection = components['schemas']['Connection'];

export function ConnectorCenter() {
  const { workspace } = useAuth();
  const owner = workspace?.role === 'OWNER';
  const [selected, setSelected] = useState('');
  const sources = useQuery({
    queryKey: ['connections', workspace?.id, 'management'],
    enabled: owner,
    queryFn: ({ signal }) =>
      api<components['schemas']['ConnectionPage']>('/connections?size=100', {
        workspace: workspace!.id,
        signal,
      }),
    select: (page) =>
      page.items.filter(
        (item) =>
          item.provider === 'gravitino' &&
          item.enabled &&
          item.scopeMetalake &&
          item.scopeMetalake !== '*' &&
          item.scopeCatalog &&
          item.scopeCatalog !== '*',
      ),
  });
  const manifest = useQuery({
    queryKey: ['metadata-manifest'],
    queryFn: ({ signal }) => api<MetadataManifest>('/catalog/operations', { signal }),
    staleTime: 60_000,
  });
  const source = sources.data?.find((item) => item.id === selected);
  const probe = useMutation({
    mutationFn: async (target: Connection) => {
      async function invoke(operationId: string) {
        return api<MetadataOutcome>(`/connections/${target.id}/metadata`, {
          method: 'POST',
          workspace: workspace!.id,
          body: {
            operationId,
            path: { metalake: target.scopeMetalake, catalog: target.scopeCatalog },
            query: {},
          },
        });
      }
      const { response } = await invoke('loadCatalog');
      const { provider } = entries(response.document.catalog);
      if (typeof provider !== 'string' || !provider) throw new Error('目录未报告连接器类型。');
      await invoke('listSchemas');
      return { provider, revision: target.version };
    },
  });
  const result = source?.version === probe.data?.revision ? probe.data : undefined;
  const canCreate =
    owner && manifest.data?.operations.some((op) => op.id === 'createCatalog' && op.available);

  return (
    <div className={styles.connectorStack}>
      <Panel title="检查已有目录" description="通过工作空间连接读取目录配置和 Schema 列表。">
        <Space wrap>
          <Select
            aria-label="待检查的目录连接"
            placeholder="选择限定到目录的连接"
            value={source?.id}
            loading={sources.isFetching}
            disabled={!owner}
            options={sources.data?.map((item) => ({ value: item.id, label: item.name }))}
            onChange={(id) => {
              probe.reset();
              setSelected(id);
            }}
            className={styles.connectorSelect}
            notFoundContent="请先新建限定到目录的连接"
          />
          <Button
            disabled={!source}
            loading={probe.isPending}
            onClick={() => source && probe.mutate(source)}
          >
            验证元数据
          </Button>
          {result && <Tag className={styles.connectorVerified}>元数据可读 · {result.provider}</Tag>}
        </Space>
        {!owner && <p>需要工作空间所有者权限才能检查目录。</p>}
        <ErrorNotice error={sources.error ?? probe.error} />
      </Panel>
      <Panel
        title="连接器类型"
        description="按来源类型配置 Gravitino 目录。连接器由 Gravitino 部署提供。"
      >
        <ErrorNotice error={manifest.error} />
        <div className={styles.serviceGrid}>
          {connectorTemplates.map((template) => (
            <article className={styles.serviceCard} key={template.id}>
              <div className={styles.serviceHeading}>
                <span className={styles.assetIcon}>
                  <Icon name="assets" size={25} />
                </span>
                <div>
                  <h2>{template.name}</h2>
                  <span>{template.provider}</span>
                </div>
                {result?.provider === template.provider && (
                  <Tag className={styles.connectorVerified}>已验证</Tag>
                )}
              </div>
              <p>{template.description}</p>
              {canCreate && (
                <Link
                  to={`/catalog?connector=${template.id}`}
                  aria-label={`配置 ${template.name} 目录`}
                >
                  配置目录
                </Link>
              )}
            </article>
          ))}
        </div>
      </Panel>
    </div>
  );
}
