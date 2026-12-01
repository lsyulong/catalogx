import type { SavedAnalysis } from '../../services/types';

export interface SqlDraft {
  key: string;
  title: string;
  sql: string;
  maxRows: number;
  queryId: string;
  page: number;
  saved?: SavedAnalysis;
}
export function newDraft(): SqlDraft {
  return {
    key: crypto.randomUUID(),
    title: '未命名分析',
    sql: 'SELECT 1 AS ready',
    maxRows: 500,
    queryId: '',
    page: 1,
  };
}
export function restoreDrafts(raw: string | null): SqlDraft[] {
  try {
    const values: unknown = JSON.parse(raw ?? 'null');
    if (!Array.isArray(values)) return [newDraft()];
    const drafts = values
      .filter(
        (value): value is SqlDraft =>
          value &&
          typeof value === 'object' &&
          typeof value.sql === 'string' &&
          value.sql.length <= 10000 &&
          typeof value.key === 'string',
      )
      .slice(0, 8)
      .map((value) => ({
        ...value,
        title: String(value.title ?? '未命名分析').slice(0, 120),
        queryId:
          typeof value.queryId === 'string' && /^[a-zA-Z0-9_-]{1,64}$/.test(value.queryId)
            ? value.queryId
            : '',
        maxRows: Math.min(1000, Math.max(1, Math.trunc(Number(value.maxRows)) || 500)),
        page: 1,
      }));
    return drafts.length ? drafts : [newDraft()];
  } catch {
    return [newDraft()];
  }
}
