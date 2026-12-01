import { useQuery } from '@tanstack/react-query';
import { Alert, Descriptions, Tag } from 'antd';
import { useAuth } from '../../app/auth';
import { api, ApiError } from '../../services/api';
import type { AssetObservation } from '../../services/types';
import { date, ErrorNotice, Panel } from '../../components/Page';

export function SourceObservation({ assetId }: { assetId: string }) {
  const { workspace } = useAuth();
  const query = useQuery({
    queryKey: ['observation', workspace?.id, assetId],
    enabled: !!workspace,
    queryFn: async ({ signal }) => {
      try {
        return await api<AssetObservation>(`/sync/observations/${assetId}`, {
          workspace: workspace?.id,
          signal,
        });
      } catch (error) {
        if (error instanceof ApiError && error.status === 404) return null;
        throw error;
      }
    },
  });
  return (
    <Panel title="最近确认的来源状态" level={3}>
      <ErrorNotice error={query.error} />
      {query.data ? (
        <>
          <Tag color={query.data.state === 'MISSING' ? 'gold' : 'green'}>
            {query.data.state === 'MISSING' ? '来源缺失' : '来源存在'}
          </Tag>
          <Descriptions
            column={1}
            layout="vertical"
            items={[
              { key: 'name', label: '上游名称', children: query.data.name },
              {
                key: 'description',
                label: '上游描述（独立于业务描述）',
                children: query.data.description || '—',
              },
              { key: 'time', label: '来源观测时间', children: date(query.data.observedAt) },
            ]}
          />
        </>
      ) : (
        !query.isLoading &&
        !query.error && (
          <Alert
            type="info"
            title="尚未纳入数据源同步"
            description="管理员确认同步差异后，这里显示上游来源状态。"
          />
        )
      )}
    </Panel>
  );
}
