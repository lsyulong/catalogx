import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useAuth } from '../../app/auth';
import { api } from '../../services/api';
import type { components } from '../../services/generated/api';

type S = components['schemas'];
type Kind = S['CatalogRegisterInput']['kind'];
export const operations: Record<Kind, [string, string, string]> = {
  TABLE: ['listTables', 'loadTable', 'table'],
  VIEW: ['listViews', 'loadView', 'view'],
  FILESET: ['listFilesets', 'loadFileset', 'fileset'],
  TOPIC: ['listTopics', 'loadTopic', 'topic'],
  MODEL: ['listModels', 'getModel', 'model'],
  FUNCTION: ['listFunctions', 'getFunction', 'function'],
};
function names(document?: Record<string, unknown>): string[] {
  const entries = document?.identifiers ?? document?.names ?? document?.schemas;
  return Array.isArray(entries)
    ? entries.flatMap((entry) =>
        typeof entry === 'string'
          ? [entry]
          : entry && typeof entry === 'object' && 'name' in entry && typeof entry.name === 'string'
            ? [entry.name]
            : [],
      )
    : [];
}
export function useSourceExplorer() {
  const { workspace, session } = useAuth();
  const client = useQueryClient();
  const [connectionId, setConnection] = useState('');
  const [schema, setSchema] = useState('');
  const [kind, setKind] = useState<Kind>('TABLE');
  const [name, setName] = useState('');
  const [search, setSearch] = useState('');
  const allowed = Boolean(workspace?.role === 'OWNER' && session?.user.administrator);
  const connections = useQuery({
    queryKey: ['connections', workspace?.id, 'explorer'],
    enabled: allowed,
    queryFn: ({ signal }) =>
      api<S['ConnectionPage']>('/connections?size=100', { workspace: workspace!.id, signal }),
  });
  const available =
    connections.data?.items.filter(
      (c) =>
        c.provider === 'gravitino' &&
        c.enabled &&
        c.scopeMetalake &&
        c.scopeCatalog &&
        c.scopeMetalake !== '*' &&
        c.scopeCatalog !== '*',
    ) ?? [];
  const connection = available.find((c) => c.id === connectionId);
  const scope = {
    metalake: connection?.scopeMetalake ?? '',
    catalog: connection?.scopeCatalog ?? '',
  };
  function invoke(operationId: string, extra: Record<string, string> = {}, signal?: AbortSignal) {
    return api<S['MetadataOutcome']>(`/connections/${connectionId}/metadata`, {
      workspace: workspace!.id,
      method: 'POST',
      signal,
      body: { operationId, path: { ...scope, ...extra }, query: {} },
    });
  }
  const schemas = useQuery({
    queryKey: ['catalog-schemas', workspace?.id, connectionId, connection?.version],
    enabled: Boolean(allowed && connection?.scopeMetalake && connection.scopeCatalog),
    queryFn: ({ signal }) => invoke('listSchemas', {}, signal),
  });
  const objects = useQuery({
    queryKey: ['catalog-objects', workspace?.id, connectionId, connection?.version, schema, kind],
    enabled: Boolean(allowed && connection && schema),
    queryFn: ({ signal }) => invoke(operations[kind][0], { schema }, signal),
  });
  const detail = useQuery({
    queryKey: [
      'catalog-object',
      workspace?.id,
      connectionId,
      connection?.version,
      schema,
      kind,
      name,
    ],
    enabled: Boolean(allowed && connection && schema && name),
    queryFn: ({ signal }) =>
      invoke(operations[kind][1], { schema, [operations[kind][2]]: name }, signal),
  });
  const extra = useMutation({
    mutationFn: (operationId: string) =>
      invoke(operationId, { schema, [operations[kind][2]]: name }),
  });
  const register = useMutation({
    mutationFn: () =>
      api(`/connections/${connectionId}/register`, {
        method: 'POST',
        workspace: workspace!.id,
        body: { schema, name, kind },
      }),
    onSuccess: () => {
      void client.invalidateQueries({ queryKey: ['assets', workspace?.id] });
    },
  });
  function selectName(value: string) {
    setName(value);
    extra.reset();
    register.reset();
  }

  function selectSchema(value: string) {
    setSchema(value);
    selectName('');
    setSearch('');
  }

  function selectConnection(value: string) {
    setConnection(value);
    selectSchema('');
  }

  function selectKind(value: Kind) {
    setKind(value);
    selectName('');
    setSearch('');
  }

  return {
    allowed,
    connections,
    available,
    connection,
    connectionId,
    schema,
    kind,
    name,
    search,
    schemas,
    objects,
    detail,
    extra,
    register,
    selectConnection,
    selectSchema,
    selectKind,
    selectName,
    setSearch,
    schemaNames: names(schemas.data?.response.document),
    objectNames: names(objects.data?.response.document),
  };
}
