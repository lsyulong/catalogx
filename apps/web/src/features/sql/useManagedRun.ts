import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { api, downloadManagedResult } from '../../services/api';
import type { components } from '../../services/generated/api';

type S = components['schemas'];
const isActive = (run?: S['ManagedRun']) => run?.state === 'QUEUED' || run?.state === 'RUNNING';

export function useManagedRun(
  workspaceId: string,
  selected: string,
  additional: string[],
  limit: number,
) {
  const client = useQueryClient();
  const [id, setId] = useState('');
  const [page, setPage] = useState(1);
  const run = useQuery({
    queryKey: ['managed-run', workspaceId, id],
    enabled: Boolean(id),
    queryFn: ({ signal }) =>
      api<S['ManagedRun']>(`/execution/runs/${id}`, { workspace: workspaceId, signal }),
    refetchInterval: (query) => (isActive(query.state.data) ? 1000 : false),
  });
  const results = useQuery({
    queryKey: ['managed-results', workspaceId, id, page],
    enabled: Boolean(run.data?.mode === 'PREVIEW' && run.data.resultAvailable),
    queryFn: ({ signal }) =>
      api<S['QueryResult']>(`/execution/runs/${id}/results?page=${page}&size=50`, {
        workspace: workspaceId,
        signal,
      }),
  });
  const submit = useMutation({
    mutationFn: ({ sql, mode }: { sql: string; mode: 'PREVIEW' | 'EXPORT' }) =>
      api<S['ManagedRun']>('/execution/runs', {
        method: 'POST',
        workspace: workspaceId,
        body: {
          profileId: selected,
          additionalProfileIds: additional,
          sql,
          mode,
          maxRows: mode === 'PREVIEW' ? limit : undefined,
        },
      }),
    onSuccess: (value) => {
      selectRun(value.id);
      client.setQueryData(['managed-run', workspaceId, value.id], value);
      void client.invalidateQueries({ queryKey: ['managed-history', workspaceId] });
    },
  });
  const cancel = useMutation({
    mutationFn: () =>
      api<S['ManagedRun']>(`/execution/runs/${id}`, { method: 'DELETE', workspace: workspaceId }),
    onSuccess: (value) => {
      client.setQueryData(['managed-run', workspaceId, value.id], value);
    },
  });
  const download = useMutation({ mutationFn: () => downloadManagedResult(id, workspaceId) });
  const active = isActive(run.data);
  function selectRun(next: string) {
    setId(next);
    setPage(1);
  }
  function reset() {
    selectRun('');
    submit.reset();
    cancel.reset();
    download.reset();
  }
  return {
    id,
    page,
    setPage,
    selectRun,
    reset,
    run,
    results,
    submit,
    cancel,
    download,
    active,
    running: submit.isPending || active,
  };
}
