import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { ErrorNotice } from '../../components/Page';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';
import { ManagedAnalysis } from './ManagedAnalysis';

export function OpenedAnalysis({
  analysisId,
  workspaceId,
}: {
  analysisId: string;
  workspaceId: string;
}) {
  const analysis = useQuery({
    queryKey: ['analysis-document', workspaceId, analysisId],
    queryFn: ({ signal }) =>
      api<components['schemas']['TeamAnalysis']>(
        `/analyses/library/${encodeURIComponent(analysisId)}`,
        { workspace: workspaceId, signal },
      ),
    gcTime: 0,
    staleTime: Infinity,
    refetchOnWindowFocus: false,
  });
  if (analysis.isPending) return <p role="status">正在载入分析…</p>;
  if (analysis.isError)
    return (
      <>
        <ErrorNotice error={analysis.error} />
        <Link to="/analyses">返回已保存分析</Link>
      </>
    );
  return <ManagedAnalysis initialAnalysis={analysis.data} />;
}
