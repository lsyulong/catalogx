import { Connections } from '../connections/Connections';
import { useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { ConnectorCenter } from './ConnectorCenter';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Button, Empty, Result, Space, Tabs, Tag } from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Page, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { Provider, ProviderHealth } from '../../services/types';
import { Icon } from '../../components/Icon';
import styles from '../../styles/console.module.css';

export default function ServicesPage() {
  const { session, workspace } = useAuth();
  const [params, setParams] = useSearchParams();
  const tab = params.get('tab');
  const canManageConnections = workspace?.role === 'OWNER';
  const active =
    tab === 'connectors' || tab === 'defaults'
      ? tab
      : canManageConnections
        ? 'connections'
        : 'defaults';
  const [health, setHealth] = useState<Record<string, ProviderHealth>>({});
  const query = useQuery({
    queryKey: ['providers'],
    enabled: Boolean(session?.user.administrator),
    queryFn: ({ signal }) => api<Provider[]>('/providers', { signal }),
  });
  const probe = useMutation({
    mutationFn: (id: string) => api<ProviderHealth>(`/providers/${id}/probe`, { method: 'POST' }),
    onSuccess: (result, id) => setHealth((old) => ({ ...old, [id]: result })),
  });
  if (!session?.user.administrator) return <Result status="403" title="需要平台管理员权限" />;
  return (
    <Page
      title="数据连接"
      subtitle="管理工作空间连接，检查 Gravitino 目录和 SwanLake 查询服务是否可用。"
    >
      <Tabs
        activeKey={active}
        onChange={(key) => setParams(key === 'connections' ? {} : { tab: key })}
        items={[
          ...(canManageConnections
            ? [{ key: 'connections', label: '工作空间连接', children: <Connections /> }]
            : []),
          {
            key: 'connectors',
            label: '连接器中心',
            children: <ConnectorCenter key={workspace?.id} />,
          },
          { key: 'defaults', label: '平台默认服务', children: defaults() },
        ]}
      />
    </Page>
  );

  function defaults() {
    return (
      <Panel
        title="默认服务"
        description="查看部署时配置的目录和查询端点。"
        actions={<Button onClick={() => void query.refetch()}>刷新配置状态</Button>}
      >
        <ErrorNotice error={query.error} />
        <ErrorNotice error={probe.error} />
        <div className={styles.serviceGrid}>
          {query.data?.map((provider) => (
            <div className={styles.serviceCard} key={provider.id}>
              <div className={styles.serviceHeading}>
                <span className={styles.assetIcon}>
                  <Icon name={provider.kind === 'CATALOG' ? 'assets' : 'services'} size={25} />
                </span>
                <div>
                  <h2>{provider.name}</h2>
                  <span>{provider.kind === 'CATALOG' ? '目录与元数据服务' : '查询执行服务'}</span>
                </div>
                <Tag color={provider.configured ? 'blue' : 'default'}>
                  {provider.configured ? '已配置' : '未配置'}
                </Tag>
              </div>
              <p>
                {provider.kind === 'CATALOG'
                  ? '提供目录、多类型资产、治理与作业管理。具体可用操作取决于来源连接器。'
                  : '提供管理员 SQL 分析、查询记录与结果导出。普通成员 SQL 暂未开放。'}
              </p>
              <div className={styles.serviceStatus}>
                {health[provider.id] ? (
                  <>
                    <span
                      className={styles.statusDot}
                      style={{
                        background:
                          health[provider.id].state === 'AVAILABLE' ? '#29a37a' : '#b8c0cd',
                      }}
                    />
                    {health[provider.id].message}
                  </>
                ) : provider.configured ? (
                  '尚未检测连接'
                ) : (
                  '在部署配置中设置服务地址，重启后生效'
                )}
              </div>
              <Space>
                <Button
                  disabled={!provider.configured}
                  loading={probe.isPending && probe.variables === provider.id}
                  onClick={() => probe.mutate(provider.id)}
                >
                  检测连接
                </Button>
              </Space>
              <details className={styles.deployDetails}>
                <summary>部署参数</summary>
                <code>
                  {provider.kind === 'CATALOG'
                    ? 'CATALOGX_GRAVITINO_URL'
                    : 'CATALOGX_SWANLAKE_STATUS_URL'}
                </code>
                <p>
                  {provider.kind === 'CATALOG'
                    ? '配置 Gravitino 服务根地址；可通过 CATALOGX_GRAVITINO_AUTHORIZATION 设置服务认证头。'
                    : '配置 SwanLake 状态服务地址，通常使用 4215 端口。此地址不用于 SQL 执行。'}
                </p>
              </details>
            </div>
          ))}
        </div>
        {query.data?.length === 0 && <Empty description="尚未发现集成插件" />}
      </Panel>
    );
  }
}
