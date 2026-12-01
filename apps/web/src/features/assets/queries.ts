import { queryOptions } from '@tanstack/react-query';
import { api } from '../../services/api';
import type { Asset, PageSlice } from '../../services/types';

export const assetsQuery = (workspace = '', search = '', page = 1, size = 20) =>
  queryOptions({
    queryKey: ['assets', workspace, search, page, size],
    enabled: Boolean(workspace),
    queryFn: ({ signal }) =>
      api<PageSlice<Asset>>(
        `/assets?search=${encodeURIComponent(search)}&page=${page}&size=${size}`,
        { workspace, signal },
      ),
  });
