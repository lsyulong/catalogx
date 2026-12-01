import { queryOptions } from '@tanstack/react-query';
import { api } from '../../services/api';
import type { AuditEvent, PageSlice } from '../../services/types';

export const auditQuery = (workspace = '', page = 1, size = 20, enabled = true) =>
  queryOptions({
    queryKey: ['audit', workspace, page, size],
    enabled: Boolean(workspace) && enabled,
    queryFn: ({ signal }) =>
      api<PageSlice<AuditEvent>>(`/audit?page=${page}&size=${size}`, { workspace, signal }),
  });
