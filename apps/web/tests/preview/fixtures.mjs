import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

export const workspaceId = '10000000-0000-4000-8000-000000000001';
const actorId = '20000000-0000-4000-8000-000000000001';
const at = '2026-11-15T08:30:00Z';
export const users = [
  {
    id: actorId,
    username: 'lin.an',
    displayName: '林安',
    administrator: true,
    authenticationType: 'LOCAL',
  },
  {
    id: '20000000-0000-4000-8000-000000000002',
    username: 'chen.yue',
    displayName: '陈悦',
    administrator: false,
    authenticationType: 'OIDC',
  },
  {
    id: '20000000-0000-4000-8000-000000000003',
    username: 'data.engineer.long-account-name',
    displayName: '数据工程服务账号',
    administrator: false,
    authenticationType: 'LOCAL',
  },
].map((user) => ({ ...user, enabled: true, mustChangePassword: false, version: 1 }));
export const session = {
  user: { id: actorId, displayName: '林安', administrator: true },
  mustChangePassword: false,
  workspaces: [
    { id: workspaceId, slug: 'commerce', name: '商业分析工作空间', role: 'OWNER' },
    {
      id: '10000000-0000-4000-8000-000000000002',
      slug: 'engineering',
      name: '数据工程',
      role: 'EDITOR',
    },
  ],
};
export const connections = [
  {
    id: '30000000-0000-4000-8000-000000000001',
    name: '企业数据目录',
    provider: 'gravitino',
    endpoint: 'https://catalog.example.test',
    scopeMetalake: 'enterprise',
    scopeCatalog: 'commerce',
    auxiliaryEndpoint: '',
  },
  {
    id: '30000000-0000-4000-8000-000000000002',
    name: '只读分析服务',
    provider: 'swanlake',
    endpoint: 'grpc://query.example.test:4214',
    auxiliaryEndpoint: 'https://status.example.test',
    scopeMetalake: '',
    scopeCatalog: '',
  },
].map((item) => ({
  ...item,
  workspaceId,
  enabled: true,
  credentialConfigured: true,
  credentialRevision: 1,
  version: 1,
}));
export const assets = [
  ['orders', '订单明细', 'TABLE', 'sales', '记录订单、金额与交易日期，为经营分析提供基础数据。'],
  ['customers', '客户主数据', 'TABLE', 'sales', '客户名称、地区与基础信息。'],
  ['revenue_by_region', '区域营收视图', 'VIEW', 'sales', '按地区汇总订单量与营业收入。'],
  ['product_docs', '产品资料', 'FILESET', 'content', '产品说明与结构化附件。'],
  ['product_vectors', '商品图像向量', 'TABLE', 'content', '用于检索相似商品图像的向量。'],
].map(([name, title, kind, schema, description], i) => ({
  id: `40000000-0000-4000-8000-00000000000${i + 1}`,
  workspaceId,
  name: title,
  qualifiedName: `enterprise.commerce.${schema}.${name}`,
  description,
  kind,
  source: `gravitino+instance://${connections[0].id}/enterprise/commerce/${schema}/${kind === 'TABLE' ? 'table' : kind.toLowerCase()}/${name}`,
  version: 1,
  createdAt: at,
  updatedAt: at,
}));
const events = [
  ['ASSET_REGISTERED', '登记了订单明细与字段信息', '林安'],
  ['QUERY_SUCCEEDED', '完成区域营收分析', '陈悦'],
  ['MEMBER_UPDATED', '更新数据工程组成员权限', '林安'],
].map(([action, summary, actorName], i) => ({
  id: `event-${i}`,
  workspaceId,
  actorId,
  actorName,
  action,
  summary,
  targetId: users[1].id,
  occurredAt: at,
}));
const members = users.map((user, i) => ({
  userId: user.id,
  username: user.username,
  displayName: user.displayName,
  role: i === 0 ? 'OWNER' : i === 1 ? 'EDITOR' : 'VIEWER',
}));
const profile = {
  id: '50000000-0000-4000-8000-000000000001',
  workspaceId,
  name: '商业数据 · 只读分析',
  catalogConnectionId: connections[0].id,
  queryConnectionId: connections[1].id,
  metalake: 'enterprise',
  catalog: 'commerce',
  queryCatalog: 'commerce',
  plan: 'ATTACH … AS "commerce" (TYPE postgres, READ_ONLY)',
  state: 'READY',
  message: '连接已验证，查询使用来源只读身份。',
  version: 1,
  catalogRevision: 1,
  queryRevision: 1,
  memberSqlEnabled: false,
  sourceProvider: 'jdbc-postgresql',
  sourceSchema: '',
};
const analyses = [
  {
    id: 'analysis-1',
    workspaceId,
    actorId,
    name: '区域营收分析',
    sql: 'SELECT region, count(*) AS orders, sum(amount) AS revenue\nFROM commerce.sales.orders GROUP BY region;',
    folder: '经营分析',
    updatedAt: at,
    maxRows: 500,
    version: 3,
    shared: true,
    tags: ['营收', '月度'],
  },
  {
    id: 'analysis-2',
    workspaceId,
    actorId: users[1].id,
    name: '客户地区分布',
    sql: 'SELECT region, count(*) FROM commerce.sales.customers GROUP BY region;',
    folder: '客户分析',
    updatedAt: at,
    maxRows: 500,
    version: 1,
    shared: true,
    tags: ['客户'],
  },
];
const task = {
  id: 'task-1',
  workspaceId,
  name: '销售目录每日扫描',
  metalake: 'enterprise',
  catalog: 'commerce',
  schema: 'sales',
  ownerId: actorId,
  kinds: ['TABLE', 'VIEW'],
  intervalSeconds: 3600,
  enabled: true,
  version: 1,
  nextScanAt: at,
};
const scan = {
  id: 'scan-1',
  workspaceId,
  taskId: task.id,
  actorId,
  message: '已完成扫描，等待确认新增资产。',
  state: 'READY',
  startedAt: at,
  finishedAt: at,
  leaseUntil: at,
  total: 4,
  newCount: 1,
  updatedCount: 1,
  missingCount: 0,
  conflictCount: 0,
};
const result = {
  columns: [
    { name: 'region', type: 'Utf8' },
    { name: 'order_count', type: 'Int64' },
    { name: 'revenue', type: 'Decimal(18,2)' },
  ],
  data: {
    items: [
      ['华东', '128', '48620.50'],
      ['华北', '96', '32880.00'],
      ['华南', '114', '41200.80'],
    ],
    total: 3,
    page: 1,
    size: 50,
  },
  truncated: false,
};
const run = {
  id: 'run-1',
  workspaceId,
  actorId,
  profileId: profile.id,
  profileVersion: 1,
  authVersion: 1,
  sql: analyses[0].sql,
  mode: 'PREVIEW',
  state: 'SUCCEEDED',
  message: '',
  createdAt: at,
  finishedAt: at,
  expiresAt: '2026-11-16T08:30:00Z',
  rowCount: 3,
  byteCount: 230,
  maxRows: 500,
  truncated: false,
  sha256: '',
  version: 1,
  resultAvailable: true,
};
const slice = (items, url) => ({
  items,
  total: items.length,
  page: Number(url.searchParams.get('page') ?? 1),
  size: Number(url.searchParams.get('size') ?? 20),
});

export function previewApi(request, root, options = {}) {
  const url = new URL(request.url());
  const path = url.pathname.replace('/api/v1', '');
  const method = request.method();
  const body = method === 'POST' ? request.postDataJSON() : null;
  const response = (json) => ({ json, status: 200 });
  if (path === '/auth/me') return response(session);
  if (path === '/auth/profile') return response(users[0]);
  if (path === '/auth/oidc/config')
    return response({ enabled: options.oidc !== false, label: '使用企业身份登录' });
  if (path === '/auth/login') return response({ token: 'offline-preview-only', session });
  if (path === '/users')
    return response(
      slice(
        users.filter((u) =>
          `${u.username} ${u.displayName}`.includes(url.searchParams.get('search') ?? ''),
        ),
        url,
      ),
    );
  if (path === '/users/audit' || path === '/audit') return response(slice(events, url));
  if (path === '/identities')
    return response(
      slice(
        options.oidc === false
          ? []
          : [
              {
                id: 'identity-1',
                issuer: 'https://identity.example.test',
                subject: 'enterprise-user-chenyue',
                userId: users[1].id,
                enabled: true,
                version: 1,
              },
            ],
        url,
      ),
    );
  if (path === '/members') return response(members);
  if (path === '/workspaces/ownership')
    return response({ workspaceId, ownerId: actorId, version: 1 });
  if (path === '/assets/lookup')
    return response(assets.filter((asset) => body.ids.includes(asset.id)));
  if (path === '/assets')
    return response(
      slice(
        options.empty
          ? []
          : assets.filter((asset) =>
              `${asset.name} ${asset.qualifiedName}`.includes(url.searchParams.get('search') ?? ''),
            ),
        url,
      ),
    );
  if (/^\/assets\/[^/]+\/profile$/.test(path))
    return response({
      assetId: assets[0].id,
      workspaceId,
      tags: ['核心资产', '交易'],
      ownerId: actorId,
      restricted: false,
      status: 'CERTIFIED',
      metadata: {},
      observedAt: at,
      version: 1,
    });
  if (/^\/assets\/[^/]+\/vector-search$/.test(path)) {
    if (!path.includes(assets[4].id)) return response({ vectors: [], labels: [] });
    return response(
      method === 'POST'
        ? {
            hits: [
              { label: 'SKU-102', distance: 0.02 },
              { label: 'SKU-103', distance: 1.62 },
            ],
          }
        : { vectors: [{ name: 'embedding', dimension: 2 }], labels: ['sku'] },
    );
  }
  if (/^\/assets\/[^/]+\/lineage$/.test(path))
    return response(
      slice(
        [
          {
            id: 'edge-1',
            sourceId: assets[0].id,
            targetId: assets[2].id,
            source: '查询事件',
            observedAt: at,
            columns: [
              { sourceColumn: 'region', targetColumn: 'region' },
              { sourceColumn: 'amount', targetColumn: 'total_revenue' },
            ],
          },
        ],
        url,
      ),
    );
  if (path.startsWith('/sync/observations/'))
    return response({
      assetId: assets[0].id,
      source: assets[0].source,
      name: 'orders',
      description: '订单明细',
      kind: 'TABLE',
      state: 'PRESENT',
      version: 1,
      observedAt: at,
    });
  if (path === '/connections') return response(slice(connections, url));
  if (path === '/connections/types')
    return response([
      {
        id: 'gravitino',
        name: 'Gravitino',
        kind: 'CATALOG',
        protocol: 'HTTP',
        auxiliaryEndpoint: false,
        catalogScope: true,
        capabilities: ['METADATA_ADMIN'],
      },
      {
        id: 'swanlake',
        name: 'SwanLake',
        kind: 'QUERY_ENGINE',
        protocol: 'FLIGHT',
        auxiliaryEndpoint: true,
        catalogScope: false,
        capabilities: ['SQL_QUERY'],
      },
    ]);
  if (path === '/providers')
    return response([
      { id: 'gravitino', name: 'Gravitino', kind: 'CATALOG', configured: true },
      { id: 'swanlake', name: 'SwanLake', kind: 'QUERY', configured: true },
    ]);
  if (path === '/catalog/operations')
    return response(
      JSON.parse(
        readFileSync(
          resolve(
            root,
            'plugins/catalogx-gravitino-solon-plugin/src/main/resources/gravitino-operations.json',
          ),
          'utf8',
        ),
      ),
    );
  if (path === '/catalog/journal')
    return response(
      slice(
        [
          {
            id: 'journal-1',
            operationId: 'createSchema',
            state: 'SUCCEEDED',
            startedAt: at,
            message: 'Schema 已创建。',
          },
        ],
        url,
      ),
    );
  if (path.endsWith('/metadata')) {
    const operationId = body.operationId;
    let document;
    if (operationId === 'loadCatalog')
      document = { catalog: { name: 'commerce_pg', provider: 'jdbc-postgresql', properties: {} } };
    else if (operationId === 'listSchemas')
      document = { identifiers: [{ name: 'sales' }, { name: 'content' }] };
    else if (operationId === 'listTables')
      document = { identifiers: [{ name: 'orders' }, { name: 'customers' }] };
    else if (operationId === 'loadTable')
      document = {
        table: {
          name: 'orders',
          comment: '交易订单明细',
          columns: [
            { name: 'id', type: 'long', nullable: false, comment: '订单编号' },
            { name: 'customer_id', type: 'long', nullable: false, comment: '客户编号' },
            { name: 'amount', type: 'decimal(12,2)', nullable: false, comment: '订单金额' },
            { name: 'order_date', type: 'date', nullable: false, comment: '交易日期' },
            { name: 'status', type: 'varchar(20)', nullable: false, comment: '订单状态' },
          ],
        },
      };
    else document = { identifiers: [] };
    return response({ operationId, response: { status: 200, document } });
  }
  if (path === '/access/requests')
    return response(
      slice(
        [
          {
            id: 'request-1',
            assetId: assets[0].id,
            userId: users[1].id,
            action: 'VIEW',
            reason: '季度经营分析',
            state: 'PENDING',
            decision: '',
            version: 1,
          },
        ],
        url,
      ),
    );
  if (path === '/access/grants')
    return response(
      slice(
        [
          {
            id: 'grant-1',
            assetId: assets[0].id,
            userId: users[1].id,
            action: 'VIEW',
            expiresAt: '2026-12-15T08:30:00Z',
            revoked: false,
            version: 1,
          },
        ],
        url,
      ),
    );
  if (path === '/analyses/library') return response(slice(analyses, url));
  if (path.includes('/analyses/library/') && path.endsWith('/versions'))
    return response(slice([analyses[0]], url));
  if (path.startsWith('/analyses/library/')) {
    const analysis = analyses.find((item) => path === `/analyses/library/${item.id}`);
    return analysis ? response(analysis) : { status: 404, json: { message: '分析不存在' } };
  }
  if (path === '/analyses/saved') return response(slice(analyses, url));
  if (path === '/analyses/history') return response(slice([], url));
  if (path === '/analyses/completions')
    return response([
      {
        table: 'commerce.sales.orders',
        columns: ['id', 'customer_id', 'amount', 'order_date', 'status'],
      },
    ]);
  if (path === '/analyses/bindings')
    return response([
      {
        id: 'binding-1',
        metalake: 'enterprise',
        catalog: 'commerce',
        queryCatalog: 'commerce',
        version: 1,
      },
    ]);
  const semanticSource = {
    model: 'enterprise.commerce.sales.regional_sales',
    metric: 'total_revenue',
    source: 'enterprise.commerce.sales.orders',
    assetId: assets[0].id,
    fingerprint: 'offline-agent-plan',
  };
  if (path === '/semantic/schemas') return response(['sales']);
  if (path === '/semantic/models') return response(['regional_sales']);
  if (path === '/semantic/model')
    return response({
      name: 'regional_sales',
      description: '包含订单明细和客户月度记录。',
      datasets: [
        { name: 'orders', source: 'commerce.sales.orders', dimensions: ['region'] },
        { name: 'customer_month', source: 'commerce.sales.customer_month', dimensions: [] },
      ],
      metrics: [
        { name: 'total_revenue', description: '订单金额合计', synonyms: ['营收'] },
        { name: 'customer_count', description: '按月去重客户数', synonyms: ['客户数'] },
      ],
      ratioOptions: [{ metric: 'customer_count', fields: ['month_code', 'consumption'] }],
      relationships: [],
      agentEnabled: true,
    });
  const semanticPlan = (grouped) => ({
    ...semanticSource,
    description: '订单金额合计',
    sql: grouped
      ? 'SELECT "region", SUM("amount") AS "total_revenue"\nFROM "commerce"."sales"."orders" GROUP BY "region"'
      : 'SELECT SUM("amount") AS "total_revenue"\nFROM "commerce"."sales"."orders"',
    profileVersion: 1,
  });
  const ratioSource = {
    ...semanticSource,
    metric: 'customer_count',
    source: 'enterprise.commerce.sales.customer_month',
    fingerprint: 'offline-ratio-plan',
    definitionHash: 'a'.repeat(64),
    expression: 'COUNT(DISTINCT "customer_id")',
    scope: '"month_code" = 201202',
    subset: '"consumption" > 528.3',
  };
  if (path === '/semantic/plan') {
    if (body.ratio)
      return response({
        ...ratioSource,
        profileVersion: 1,
        description: '按月去重客户数',
        sql:
          'WITH counts AS (SELECT COUNT(DISTINCT "customer_id") FILTER (WHERE "consumption" > 528.3) AS numerator,\n' +
          'COUNT(DISTINCT "customer_id") AS denominator FROM "commerce"."sales"."customer_month" WHERE "month_code" = 201202)\n' +
          'SELECT numerator, denominator, ROUND(numerator * 100.0 / NULLIF(denominator, 0), 2) AS percentage FROM counts',
      });
    return response(semanticPlan(Boolean(body.dimension)));
  }
  if (path === '/semantic/turn') {
    const { profileId, schema, model, question, previous } = request.postDataJSON();
    const grouped = question === '按地区拆开看' && previous?.metric === 'total_revenue';
    if (question !== '总营收是多少？' && !grouped) return response({ status: 'CLARIFY' });
    const dimension = grouped ? 'region' : '';
    return response({
      status: 'DRAFT',
      selection: { metric: 'total_revenue', dimension },
      question: { profileId, schema, model, question: 'total_revenue', dimension },
      plan: semanticPlan(grouped),
    });
  }
  if (
    (path === '/semantic/runs' && body?.question?.ratio) ||
    path === '/execution/runs/ratio-preview'
  )
    return response({ ...run, id: 'ratio-preview' });
  if (path === '/semantic/runs' || path === '/execution/runs/semantic-preview')
    return response({ ...run, id: 'semantic-preview' });
  if (path === '/semantic/runs/semantic-preview/source') return response(semanticSource);
  if (path === '/semantic/runs/ratio-preview/source') return response(ratioSource);
  if (path === '/execution/runs/ratio-preview/results')
    return response({
      columns: [
        { name: 'numerator', type: 'long' },
        { name: 'denominator', type: 'long' },
        { name: 'percentage', type: 'double' },
      ],
      data: slice([['12208', '18324', '66.62']], url),
      truncated: false,
    });
  if (path === '/execution/runs/semantic-preview/results')
    return response({
      columns: [
        { name: 'region', type: 'string' },
        { name: 'total_revenue', type: 'long' },
      ],
      data: slice(
        [
          ['East', '150'],
          ['West', '200'],
        ],
        url,
      ),
      truncated: false,
    });
  if (path === '/operations/query-engine')
    return response({
      uptimeMs: 120000,
      activeSessions: 2,
      queries: 24,
      errors: 0,
      slowQueries: 1,
      p95Ms: 17,
      p99Ms: 24,
      checkpoints: [{ database: 'commerce', state: 'SCHEDULED', lastSuccessAtMs: Date.parse(at) }],
    });
  if (path === '/execution/profiles') return response(slice([profile], url));
  if (path === '/execution/runs') return response(method === 'POST' ? run : slice([run], url));
  if (path === '/execution/runs/run-1') return response(run);
  if (path === '/execution/runs/run-1/results') return response(result);
  if (path === '/queries/session')
    return response({ open: false, message: '尚未建立查询会话', scope: 'preview' });
  if (path === '/sync/tasks') return response(slice([task], url));
  if (path === '/sync/runs') return response(slice([scan], url));
  if (path === '/sync/runs/scan-1') return response(scan);
  if (path === '/sync/runs/scan-1/changes')
    return response(
      slice(
        [
          {
            id: 'change-1',
            name: 'products',
            qualifiedName: 'enterprise.commerce.sales.products',
            kind: 'TABLE',
            source: 'gravitino://enterprise/commerce/sales/products',
            action: 'NEW',
            description: '产品维度表',
            reason: '来源新发现对象',
          },
        ],
        url,
      ),
    );
  if (path === '/sync/runs/scan-1/progress')
    return response({ phase: 'VERIFY', discovered: 4, processed: 4 });
  if (path === '/sync/tasks/task-1/scan-settings')
    return { status: 404, json: { message: '尚未配置分批扫描' } };
  if (path === '/operations/status')
    return response({
      version: '0.5.0-SNAPSHOT',
      environment: '离线预览',
      controlPlaneReady: true,
      storage: { available: true, usedBytes: 196608, freeBytes: 10737418240, artifacts: 6 },
      budgets: {
        concurrency: 2,
        queue: 8,
        timeoutSeconds: 120,
        previewRows: 1000,
        previewBytes: 1048576,
        exportRows: 100000,
        exportBytes: 104857600,
        retentionHours: 24,
      },
      queries: { active: 0, queued: 0 },
      scanBusy: false,
      historyDays: 90,
      auditDays: 365,
      oidcEnabled: true,
    });
  return null;
}
