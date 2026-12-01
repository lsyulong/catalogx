import { useMutation, useQuery } from '@tanstack/react-query';
import { Button, Descriptions, Result, Space, Tabs, Tag } from 'antd';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Page, Panel } from '../../components/Page';
import { api, downloadDiagnostics } from '../../services/api';
import CatalogPage from '../catalog/CatalogPage';
import { QueryEnginePanel } from './QueryEnginePanel';
import styles from '../../styles/console.module.css';
import type { components } from '../../services/generated/api';
type S = components['schemas'];
export default function OperationsPage() {
  const { session } = useAuth();
  const status = useQuery({
    queryKey: ['operations-status'],
    enabled: Boolean(session?.user.administrator),
    queryFn: ({ signal }) => api<S['OperationsStatus']>('/operations/status', { signal }),
    refetchInterval: 15000,
  });
  const diagnostic = useMutation({ mutationFn: downloadDiagnostics });
  if (!session?.user.administrator) return <Result status="403" title="需要平台管理员权限" />;
  const data = status.data;
  return (
    <Page
      title="运行监控"
      subtitle="排查查询与数据源同步问题，查看队列、存储和保留期限。"
      actions={
        <Space wrap>
          <Button onClick={() => void status.refetch()}>刷新</Button>
          <Button loading={diagnostic.isPending} onClick={() => diagnostic.mutate()}>
            下载脱敏诊断包
          </Button>
        </Space>
      }
    >
      <Tabs
        items={[
          {
            key: 'runtime',
            label: '平台运行',
            children: (
              <div className={styles.stack}>
                {' '}
                <ErrorNotice error={status.error ?? diagnostic.error} />
                {data && (
                  <>
                    <Space wrap>
                      <Tag color={data.controlPlaneReady ? 'green' : 'red'}>
                        {data.controlPlaneReady ? '控制面就绪' : '控制面未就绪'}
                      </Tag>
                      <Tag>{data.version}</Tag>
                      <Tag>{data.environment}</Tag>
                    </Space>
                    <Panel title="资源与任务" description="查看结果存储、查询负载与目录扫描状态。">
                      <Descriptions
                        column={{ xs: 1, sm: 2 }}
                        items={[
                          {
                            key: 'storage',
                            label: '结果存储',
                            children: data.storage.available ? '可用' : '不可用',
                          },
                          {
                            key: 'used',
                            label: '结果文件使用量',
                            children: `${data.storage.usedBytes} 字节 · ${data.storage.artifacts} 项`,
                          },
                          {
                            key: 'free',
                            label: '存储可用空间',
                            children: `${data.storage.freeBytes} 字节`,
                          },
                          {
                            key: 'active',
                            label: '正在执行 / 排队',
                            children: `${data.queries.active ?? 0} / ${data.queries.queued ?? 0}`,
                          },
                          {
                            key: 'scan',
                            label: '目录扫描',
                            children: data.scanBusy ? '正在扫描' : '空闲',
                          },
                          {
                            key: 'oidc',
                            label: '企业登录',
                            children: data.oidcEnabled ? '已配置' : '未启用',
                          },
                        ]}
                      />
                    </Panel>
                    <Panel
                      title="执行与保留预算"
                      description="查询和同步的并发上限，以及结果的大小和保留时长。"
                    >
                      <Descriptions
                        column={{ xs: 1, sm: 2 }}
                        items={[
                          {
                            key: 'concurrency',
                            label: '并发 / 队列',
                            children: `${data.budgets.concurrency} / ${data.budgets.queue}`,
                          },
                          {
                            key: 'timeout',
                            label: '单次执行时限',
                            children: `${data.budgets.timeoutSeconds} 秒`,
                          },
                          {
                            key: 'preview',
                            label: '预览行数 / 字节',
                            children: `${data.budgets.previewRows} / ${data.budgets.previewBytes}`,
                          },
                          {
                            key: 'export',
                            label: '导出行数 / 字节',
                            children: `${data.budgets.exportRows} / ${data.budgets.exportBytes}`,
                          },
                          {
                            key: 'ttl',
                            label: '结果保留',
                            children: `${data.budgets.retentionHours} 小时`,
                          },
                          {
                            key: 'history',
                            label: '运行历史 / 审计',
                            children: `${data.historyDays} / ${data.auditDays} 天`,
                          },
                        ]}
                      />
                    </Panel>
                  </>
                )}
              </div>
            ),
          },
          { key: 'engine', label: '查询引擎', children: <QueryEnginePanel /> },
          { key: 'jobs', label: '上游作业', children: <CatalogPage embedded /> },
        ]}
      />
    </Page>
  );
}
