import type { components } from '../../services/generated/api';
import { useEffect, useMemo, useState } from 'react';
import { useLocation, useSearchParams } from 'react-router-dom';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { App, Button, Empty, Result, Select, Space, Tabs, Tag } from 'antd';
import styles from '../../styles/console.module.css';
import { useAuth } from '../../app/auth';
import { ErrorNotice, Page, Panel } from '../../components/Page';
import { api } from '../../services/api';
import type { MetadataManifest, MetadataRequest, MetadataOutcome } from '../../services/types';
import { CatalogJournal } from './CatalogJournal';
import { CatalogOperationCard } from './CatalogOperationCard';
import { categoryNames, operationTitle } from './operation-names';
import { entries, initial, label, unwrap } from './schema-utils';
import type { SchemaNode } from './schema-utils';
import { connectorTemplates } from './connectorTemplates';

const resourceCategories = new Set([
  'metalakes',
  'catalogs',
  'schemas',
  'tables',
  'views',
  'partitions',
  'filesets',
  'topics',
  'functions',
  'models',
  'semantic-models',
]);
const operationalCategories = new Set(['jobs', 'system', 'health', 'authn']);
export default function CatalogPage({ embedded = false }: { embedded?: boolean }) {
  const { session, workspace } = useAuth();
  const { pathname } = useLocation();
  const [url] = useSearchParams();
  const template =
    pathname === '/catalog'
      ? connectorTemplates.find((item) => item.id === url.get('connector'))
      : undefined;
  const client = useQueryClient();
  const { modal, message } = App.useApp();
  const [connectionId, setConnectionId] = useState('');
  const connectionList = useQuery({
    queryKey: ['connections', workspace?.id, 'management'],
    enabled: Boolean(session?.user.administrator && workspace?.role === 'OWNER'),
    queryFn: ({ signal }) =>
      api<components['schemas']['ConnectionPage']>('/connections?size=100', {
        workspace: workspace!.id,
        signal,
      }),
  });
  const connections =
    connectionList.data?.items.filter((item) => item.provider === 'gravitino' && item.enabled) ??
    [];
  const [selectedCategory, setCategory] = useState(template ? 'catalogs' : '');
  const [selectedOperation, setOperation] = useState(template ? 'createCatalog' : '');
  const [path, setPath] = useState<Record<string, string>>({
    metalake: url.get('metalake') ?? '',
    catalog: url.get('catalog') ?? '',
    schema: url.get('schema') ?? '',
  });
  const [queryValues, setQueryValues] = useState<Record<string, unknown>>({});
  const [body, setBody] = useState<unknown>();
  const [localError, setLocalError] = useState<Error | null>(null);
  const admin = Boolean(session?.user.administrator);
  const owner = workspace?.role === 'OWNER';
  const manifest = useQuery({
    queryKey: ['metadata-manifest'],
    enabled: admin,
    queryFn: ({ signal }) => api<MetadataManifest>('/catalog/operations', { signal }),
    staleTime: 60_000,
  });
  const categories = useMemo(
    () =>
      [...new Set(manifest.data?.operations.map((item) => item.category) ?? [])].filter((name) =>
        pathname === '/catalog'
          ? resourceCategories.has(name)
          : pathname === '/operations'
            ? operationalCategories.has(name)
            : !resourceCategories.has(name) && !operationalCategories.has(name),
      ),
    [manifest.data, pathname],
  );
  const category = categories.includes(selectedCategory) ? selectedCategory : categories[0];
  const operations = manifest.data?.operations.filter((item) => item.category === category) ?? [];
  const operation = operations.find((item) => item.id === selectedOperation) ?? operations[0];
  useEffect(() => {
    if (operation) {
      const defaults = Object.keys(operation.bodySchema).length
        ? initial(operation.bodySchema as SchemaNode)
        : undefined;
      setBody(
        template && operation.id === 'createCatalog'
          ? {
              ...entries(defaults),
              type: 'relational',
              provider: template.provider,
              properties: template.properties,
            }
          : defaults,
      );
      setQueryValues({});
      setLocalError(null);
    }
  }, [operation?.id, template]);
  const execute = useMutation({
    gcTime: 0,
    mutationFn: ({
      workspaceId,
      connectionId,
      input,
    }: {
      workspaceId: string;
      connectionId: string;
      input: MetadataRequest;
    }) =>
      api<MetadataOutcome>(
        connectionId ? `/connections/${connectionId}/metadata` : '/catalog/execute',
        {
          method: 'POST',
          workspace: workspaceId,
          body: input,
        },
      ),
    onSuccess: (_, variables) => {
      void client.invalidateQueries({ queryKey: ['metadata-journal', variables.workspaceId] });
      void client.invalidateQueries({ queryKey: ['audit', variables.workspaceId] });
      void message.success(
        variables.input.operationId === 'testConnection' ? '目录连接测试通过' : '目录操作已完成',
      );
    },
    onError: (_, variables) => {
      void client.invalidateQueries({ queryKey: ['metadata-journal', variables.workspaceId] });
    },
  });
  const preflight =
    template && operation?.id === 'createCatalog'
      ? operations.find((item) => item.id === 'testConnection' && item.available)
      : undefined;
  function run(target = operation) {
    if (!workspace || !target) return;
    try {
      const input: MetadataRequest = {
        operationId: target.id,
        path: Object.fromEntries(
          target.parameters
            .filter((item) => item.location === 'path')
            .map((item) => [item.name, path[item.name] ?? '']),
        ),
        query: Object.fromEntries(
          Object.entries(queryValues).map(([key, value]) => [key, unwrap(value)]),
        ),
        body: body === undefined ? undefined : unwrap(body),
      };
      const missing = target.parameters.find(
        (item) => item.location === 'path' && !input.path?.[item.name]?.trim(),
      );
      if (missing) {
        setLocalError(new Error(`请填写${label(missing.name)}`));
        return;
      }
      setLocalError(null);
      const submit = () => execute.mutate({ workspaceId: workspace.id, connectionId, input });
      if (target.readOnly) submit();
      else
        modal.confirm({
          title: `确认${operationTitle(target.id)}？`,
          content:
            target.id === 'testConnection'
              ? 'Gravitino 将用当前配置尝试读取来源目录。'
              : '此操作会作用于上游 Gravitino 管理的实体。级联删除、权限或作业操作可能影响其他使用者；超时后请先核对变更记录。',
          okText: '确认执行',
          cancelText: '取消',
          onOk: submit,
        });
    } catch {
      setLocalError(new Error('结构化配置中存在无效 JSON，请先修正。'));
    }
  }
  function selectConnection(id: string) {
    setConnectionId(id);
    const selected = connections.find((item) => item.id === id);
    setPath({
      metalake: concreteScope(selected?.scopeMetalake),
      catalog: concreteScope(selected?.scopeCatalog),
      schema: '',
    });
    execute.reset();
  }
  if (!admin) return <Result status="403" title="需要平台管理员权限" />;
  let title = '标签与权限';
  let subtitle = '管理 Gravitino 来源的标签、角色与授权。';
  if (pathname === '/catalog') {
    title = '数据源目录';
    subtitle = '在 Gravitino 中查看或修改目录、Schema 和对象结构。';
  } else if (pathname === '/operations') {
    title = '上游作业';
    subtitle = '查看或管理 Gravitino 作业、服务状态和维护任务。';
  }
  return (
    <Page embedded={embedded} title={title} subtitle={subtitle}>
      <ErrorNotice error={manifest.error ?? connectionList.error} />
      <CatalogTargetPicker
        connections={connections}
        connectionId={connectionId}
        categories={categories}
        category={category}
        operations={operations}
        operationId={operation?.id}
        onConnection={selectConnection}
        onCategory={(value) => {
          setCategory(value);
          setOperation('');
          execute.reset();
        }}
        onOperation={(value) => {
          setOperation(value);
          execute.reset();
        }}
        onRefresh={() => void manifest.refetch()}
      />
      <Tabs
        items={[
          {
            key: 'manage',
            label: '对象管理',
            children: operation ? (
              <CatalogOperationCard
                operation={operation}
                template={template}
                path={path}
                setPath={setPath}
                queryValues={queryValues}
                setQueryValues={setQueryValues}
                body={body}
                setBody={setBody}
                error={localError ?? execute.error}
                pending={execute.isPending}
                owner={owner}
                outcome={execute.data}
                onRun={() => run()}
                onPreflight={preflight ? () => run(preflight) : undefined}
              />
            ) : (
              <Empty description="该版本没有对应管理操作" />
            ),
          },
          {
            key: 'journal',
            label: '变更确认记录',
            forceRender: true,
            children: <CatalogJournal workspaceId={workspace?.id} enabled={owner} />,
          },
        ]}
      />
    </Page>
  );
}

function concreteScope(value?: string) {
  return value === '*' ? '' : (value ?? '');
}

interface TargetPickerProps {
  connections: components['schemas']['ConnectionPage']['items'];
  connectionId: string;
  categories: string[];
  category?: string;
  operations: MetadataManifest['operations'];
  operationId?: string;
  onConnection: (id: string) => void;
  onCategory: (value: string) => void;
  onOperation: (id: string) => void;
  onRefresh: () => void;
}

function CatalogTargetPicker({
  connections,
  connectionId,
  categories,
  category,
  operations,
  operationId,
  onConnection,
  onCategory,
  onOperation,
  onRefresh,
}: TargetPickerProps) {
  const connection = connections.find((item) => item.id === connectionId);
  return (
    <Panel title="目标与操作" description="选择来源连接、对象和操作。可用能力以来源连接器为准。">
      <div className={styles.filterGrid}>
        <label className={styles.field}>
          <span>来源连接</span>
          <Select
            aria-label="管理连接"
            style={{ width: '100%' }}
            value={connectionId}
            options={[
              { value: '', label: '部署默认连接' },
              ...connections.map((item) => ({ value: item.id, label: item.name })),
            ]}
            onChange={onConnection}
          />
        </label>
        <label className={styles.field}>
          <span>对象类型</span>
          <Select
            aria-label="管理对象类型"
            style={{ width: '100%' }}
            value={category}
            options={categories.map((value) => ({ value, label: categoryNames[value] ?? value }))}
            onChange={onCategory}
          />
        </label>
        <label className={styles.field}>
          <span>操作</span>
          <Select
            aria-label="目录管理操作"
            style={{ width: '100%' }}
            value={operationId}
            options={operations.map((item) => ({
              value: item.id,
              label: operationTitle(item.id),
              disabled: !item.available,
            }))}
            onChange={onOperation}
          />
        </label>
      </div>
      <div className={styles.toolbar}>
        {connection && (
          <p>
            {connection.scopeMetalake === '*'
              ? '此连接具有来源服务的全局管理范围。'
              : `此连接仅管理 ${connection.scopeMetalake}.${connection.scopeCatalog}，服务端会校验操作范围。`}
          </p>
        )}
        <Space wrap>
          <Tag>{operations.length} 项操作</Tag>
          <Button onClick={onRefresh}>刷新能力</Button>
        </Space>
      </div>
    </Panel>
  );
}
