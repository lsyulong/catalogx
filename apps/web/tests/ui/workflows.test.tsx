import { ManagedLibrary } from '../../src/features/sql/ManagedLibrary';
import manifest from '../../../../plugins/catalogx-gravitino-solon-plugin/src/main/resources/gravitino-operations.json';
import CatalogPage from '../../src/features/catalog/CatalogPage';
import DiscoveryPage from '../../src/features/discovery/DiscoveryPage';
import { StrictMode, useState } from 'react';
import { act, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { App, ConfigProvider } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { EditorView } from '@uiw/react-codemirror';
import { Connections } from '../../src/features/connections/Connections';
import { ResourceAccess } from '../../src/features/access/ResourceAccess';
import { OidcEntry } from '../../src/features/login/OidcEntry';
import { SqlEditor } from '../../src/features/sql/SqlEditor';
import SqlPage from '../../src/features/sql/SqlPage';
import { LineageGraph } from '../../src/features/governance/LineageGraph';
import UsersPage from '../../src/features/access/UsersPage';

const mocks = vi.hoisted(() => ({
  admin: true,
  role: 'OWNER',
  workspaceId: 'w1',
  api: vi.fn(),
  completeSso: vi.fn(),
}));
vi.mock('../../src/app/auth', () => ({
  useAuth: () => ({
    workspace: { id: mocks.workspaceId, role: mocks.role },
    session: { user: { id: 'u1', administrator: mocks.admin, displayName: '测试用户' } },
    completeSso: mocks.completeSso,
  }),
}));
vi.mock('../../src/services/api', () => ({ api: mocks.api }));
const clients: QueryClient[] = [];
function mount(node: React.ReactNode) {
  const client = new QueryClient({
    defaultOptions: {
      queries: { retry: false, gcTime: 0 },
      mutations: { retry: false, gcTime: 0 },
    },
  });
  clients.push(client);
  return render(
    <QueryClientProvider client={client}>
      <ConfigProvider locale={zhCN}>
        <App>{node}</App>
      </ConfigProvider>
    </QueryClientProvider>,
  );
}
const connection = {
  id: 'c1',
  workspaceId: 'w1',
  name: '已有执行连接',
  provider: 'swanlake',
  endpoint: 'grpc://engine:4214',
  auxiliaryEndpoint: '',
  scopeMetalake: '',
  scopeCatalog: '',
  enabled: true,
  credentialConfigured: true,
  credentialRevision: 2,
  version: 4,
};
beforeEach(() => {
  mocks.admin = true;
  mocks.role = 'OWNER';
  mocks.workspaceId = 'w1';
  mocks.api.mockReset();
  mocks.completeSso.mockReset();
});
afterEach(() => {
  for (const client of clients) client.clear();
  clients.length = 0;
});
describe('connection and access workflows', () => {
  it('separates account search, enterprise identity and platform audit without fetching hidden panels', async () => {
    mocks.api.mockImplementation(async (path: string) => {
      if (path === '/auth/oidc/config') return { enabled: false, label: '企业登录' };
      return { items: [], page: 1, size: 20, total: 0 };
    });
    mount(<UsersPage />);
    expect(await screen.findByRole('searchbox', { name: '搜索账号' })).toBeTruthy();
    expect(screen.queryByRole('heading', { name: '企业身份绑定' })).toBeNull();
    expect(mocks.api.mock.calls.some(([path]) => String(path).startsWith('/identities'))).toBe(
      false,
    );
    fireEvent.click(screen.getByRole('tab', { name: '企业身份' }));
    expect(await screen.findByText('企业登录尚未配置')).toBeTruthy();
    expect(screen.queryByRole('searchbox', { name: '搜索账号' })).toBeNull();
    expect(screen.queryByRole('table')).toBeNull();
    fireEvent.click(screen.getByRole('tab', { name: '平台审计' }));
    expect(await screen.findByRole('heading', { name: '平台账号操作记录' })).toBeTruthy();
    expect(screen.queryByRole('heading', { name: '企业身份绑定' })).toBeNull();
    await waitFor(() =>
      expect(mocks.api.mock.calls.some(([path]) => String(path).startsWith('/users/audit'))).toBe(
        true,
      ),
    );
  });
  it('does not render or fetch connection management for an ordinary member', () => {
    mocks.admin = false;
    mocks.role = 'VIEWER';
    mount(<Connections />);
    expect(screen.queryByRole('button', { name: '新建连接' })).toBeNull();
    expect(mocks.api).not.toHaveBeenCalled();
  });
  it('uses the installed connection descriptor to show configuration fields', async () => {
    mocks.api.mockImplementation(async (path: string) => {
      if (path === '/connections/types')
        return [
          {
            id: 'custom-catalog',
            name: '自定义目录',
            kind: 'CATALOG',
            protocol: 'HTTP',
            auxiliaryEndpoint: false,
            catalogScope: true,
            capabilities: ['CATALOG_DISCOVERY'],
          },
        ];
      return { items: [], page: 1, size: 10, total: 0 };
    });
    mount(<Connections />);
    const create = screen.getByRole('button', { name: '新建连接' }) as HTMLButtonElement;
    await waitFor(() => expect(create.disabled).toBe(false));
    fireEvent.click(create);
    expect(await screen.findByText('自定义目录')).toBeTruthy();
    expect(await screen.findByLabelText('允许管理的 Metalake')).toBeTruthy();
    expect(screen.queryByLabelText('状态服务地址（可选）')).toBeNull();
  });
  it('editing a connection keeps the credential blank and submits the expected revision', async () => {
    mocks.api.mockImplementation(async (path: string, options?: { method?: string }) => {
      if (path === '/connections/types')
        return [
          {
            id: 'swanlake',
            name: 'SwanLake',
            kind: 'QUERY_ENGINE',
            protocol: 'FLIGHT',
            auxiliaryEndpoint: true,
            catalogScope: false,
            capabilities: ['SQL_QUERY'],
          },
        ];
      return options?.method === 'PUT'
        ? { ...connection, version: 5 }
        : { items: [connection], page: 1, size: 10, total: 1 };
    });
    mount(<Connections />);
    fireEvent.click(await screen.findByRole('button', { name: /编\s*辑/ }));
    const secret = screen.getByLabelText('Authorization（留空保留原凭据）') as HTMLInputElement;
    expect(secret.type).toBe('password');
    expect(secret.value).toBe('');
    fireEvent.change(screen.getByLabelText('连接名称'), { target: { value: '已更新连接' } });
    fireEvent.click(screen.getByRole('button', { name: /确\s*定/ }));
    await waitFor(() =>
      expect(mocks.api).toHaveBeenCalledWith(
        '/connections/c1',
        expect.objectContaining({
          method: 'PUT',
          workspace: 'w1',
          body: expect.objectContaining({ version: 4, name: '已更新连接', credential: undefined }),
        }),
      ),
    );
  });
  it('a viewer can request view access but cannot approve, revoke or request unavailable SQL identities', async () => {
    mocks.admin = false;
    mocks.role = 'VIEWER';
    mocks.api.mockImplementation(async (path: string) => ({
      items: path.startsWith('/assets?')
        ? [{ id: 'asset-1', name: '客户订单', qualifiedName: 'lake.sales.orders' }]
        : [],
      page: 1,
      size: 20,
      total: 0,
    }));
    mount(<ResourceAccess />);
    fireEvent.click(screen.getByRole('button', { name: '申请权限' }));
    fireEvent.mouseDown(screen.getByLabelText('选择资产'));
    fireEvent.click(await screen.findByText('客户订单 · lake.sales.orders'));
    fireEvent.change(screen.getByLabelText('用途'), { target: { value: '团队分析' } });
    expect(screen.queryByRole('button', { name: '审批' })).toBeNull();
    expect(screen.queryByRole('button', { name: '撤销' })).toBeNull();
    fireEvent.mouseDown(screen.getByLabelText('动作'));
    expect(screen.queryByText('QUERY', { exact: true })).toBeNull();
    expect(screen.queryByText('EXPORT', { exact: true })).toBeNull();
    fireEvent.keyDown(screen.getByLabelText('动作'), { key: 'Escape' });
    fireEvent.click(screen.getByRole('button', { name: /确\s*定/ }));
    await waitFor(() =>
      expect(mocks.api).toHaveBeenCalledWith(
        '/access/requests',
        expect.objectContaining({
          method: 'POST',
          workspace: 'w1',
          body: expect.objectContaining({ assetId: 'asset-1', action: 'VIEW', reason: '团队分析' }),
        }),
      ),
    );
  });
});
describe('SQL and identity interactions', () => {
  it('keeps SQL editable but blocks execution until the execution profile is ready', async () => {
    mocks.api.mockResolvedValue([]);
    const execute = vi.fn();
    mount(
      <SqlEditor
        value="SELECT 1"
        workspaceId="w1"
        onChange={vi.fn()}
        onExecute={execute}
        canExecute={false}
      />,
    );
    const button = await screen.findByRole('button', { name: '执行查询' });
    expect(button.hasAttribute('disabled')).toBe(true);
    const content = await screen.findByRole('textbox', { name: 'SQL 编辑器' });
    fireEvent.keyDown(content, { key: 'Enter', code: 'Enter', keyCode: 13, ctrlKey: true });
    expect(execute).not.toHaveBeenCalled();
    expect(content.getAttribute('contenteditable')).toBe('true');
  });
  it('runs only the selection on Ctrl+Enter and prevents oversized editor documents', async () => {
    mocks.api.mockResolvedValue([]);
    const execute = vi.fn(),
      change = vi.fn();
    mount(
      <SqlEditor
        value={'SELECT 1;\nSELECT 2;'}
        workspaceId="w1"
        onChange={change}
        onExecute={execute}
      />,
    );
    const content = await screen.findByRole('textbox', { name: 'SQL 编辑器' });
    const view = EditorView.findFromDOM(content);
    expect(view).toBeTruthy();
    act(() => view!.dispatch({ selection: { anchor: 0, head: 9 } }));
    fireEvent.keyDown(content, { key: 'Enter', code: 'Enter', keyCode: 13, ctrlKey: true });
    expect(execute).toHaveBeenCalledWith('SELECT 1;');
    act(() =>
      view!.dispatch({
        changes: { from: 0, to: view!.state.doc.length, insert: 'x'.repeat(10001) },
      }),
    );
    expect(view!.state.doc.toString()).toBe('SELECT 1;\nSELECT 2;');
    expect(change).not.toHaveBeenCalled();
  });
  it('exchanges the single-use OIDC ticket only once under StrictMode', async () => {
    mocks.api.mockResolvedValue({ enabled: true, label: '企业登录' });
    let complete: () => void = () => {};
    mocks.completeSso.mockImplementation(
      () =>
        new Promise<void>((resolve) => {
          complete = resolve;
        }),
    );
    mount(
      <StrictMode>
        <MemoryRouter initialEntries={['/login?sso=complete']}>
          <Routes>
            <Route path="/login" element={<OidcEntry />} />
            <Route path="/" element={<div>登录完成页面</div>} />
          </Routes>
        </MemoryRouter>
      </StrictMode>,
    );
    await waitFor(() => expect(mocks.completeSso).toHaveBeenCalledTimes(1));
    await act(async () => complete());
    expect(await screen.findByText('登录完成页面')).toBeTruthy();
  });
  it('does not render an edge when authorized assets omit its target', async () => {
    const authorizedNodes = [
      {
        id: 'a',
        workspaceId: 'w1',
        name: '可见资产',
        qualifiedName: 'public.a',
        kind: 'TABLE',
        source: '',
        description: '',
        version: 0,
        createdAt: '2026-01-01',
        updatedAt: '2026-01-01',
      },
    ];
    mount(
      <LineageGraph
        assets={authorizedNodes}
        assetId="a"
        edges={[
          {
            id: 'e',
            workspaceId: 'w1',
            eventId: 'event',
            sourceId: 'a',
            targetId: 'hidden-asset',
            source: 'observed',
            observedAt: '2026-01-01',
          },
        ]}
      />,
    );
    expect(await screen.findByText('可见资产')).toBeTruthy();
    expect(screen.queryByText('hidden-asset')).toBeNull();
  });
});

describe('source discovery and canonical catalog forms', () => {
  it('shows connection setup instead of requesting a hardcoded metalake in an empty workspace', async () => {
    mocks.api.mockResolvedValue({ items: [], page: 1, size: 100, total: 0 });
    mount(
      <MemoryRouter>
        <DiscoveryPage />
      </MemoryRouter>,
    );
    expect(await screen.findByText('当前工作空间尚未配置可浏览的目录连接')).toBeTruthy();
    expect(screen.getByRole('link', { name: '前往数据连接配置来源' }).getAttribute('href')).toBe(
      '/services',
    );
    expect(mocks.api.mock.calls.every(([path]) => path === '/connections?size=100')).toBe(true);
  });
  it('does not fetch source connections for an administrator without workspace ownership', () => {
    mocks.role = 'VIEWER';
    mount(
      <MemoryRouter>
        <DiscoveryPage />
      </MemoryRouter>,
    );
    expect(screen.getByText('需要平台管理员及工作空间所有者权限')).toBeTruthy();
    expect(mocks.api).not.toHaveBeenCalled();
  });

  it('aborts the previous object listing when the schema selection changes', async () => {
    let previousSignal: AbortSignal | undefined;
    mocks.api.mockImplementation(
      async (
        path: string,
        options?: {
          signal?: AbortSignal;
          body?: { operationId: string; path?: { schema?: string } };
        },
      ) => {
        if (path === '/connections?size=100')
          return {
            items: [
              {
                ...connection,
                provider: 'gravitino',
                name: '目录测试来源',
                scopeMetalake: 'lake',
                scopeCatalog: 'catalog',
              },
            ],
          };
        if (options?.body?.operationId === 'listSchemas')
          return { response: { document: { names: ['sales', 'finance'] } } };
        if (options?.body?.path?.schema === 'sales') {
          previousSignal = options.signal;
          return new Promise((_, reject) =>
            previousSignal?.addEventListener(
              'abort',
              () => reject(new DOMException('aborted', 'AbortError')),
              { once: true },
            ),
          );
        }
        return { response: { document: { names: ['finance_result'] } } };
      },
    );
    mount(
      <MemoryRouter>
        <DiscoveryPage />
      </MemoryRouter>,
    );
    const selector = await screen.findByRole('combobox', { name: '目录连接' });
    fireEvent.mouseDown(selector);
    fireEvent.click(await screen.findByText('目录测试来源'));
    fireEvent.click(await screen.findByText('sales'));
    await waitFor(() => expect(previousSignal?.aborted).toBe(false));
    fireEvent.click(await screen.findByText('finance'));
    expect(await screen.findByText('finance_result')).toBeTruthy();
    expect(previousSignal?.aborted).toBe(true);
  });
  it('creates a schema in source management after explicit confirmation', async () => {
    mocks.api.mockImplementation(async (path: string, options?: { method?: string }) => {
      if (path === '/catalog/operations')
        return {
          ...manifest,
          operations: manifest.operations.filter((o) => o.id === 'createSchema'),
        };
      if (options?.method === 'POST')
        return { journalId: 'j', operationId: 'createSchema', response: { document: { code: 0 } } };
      return { items: [], page: 1, size: 20, total: 0 };
    });
    mount(
      <MemoryRouter initialEntries={['/catalog?metalake=lake&catalog=catalog']}>
        <CatalogPage />
      </MemoryRouter>,
    );
    fireEvent.change(await screen.findByRole('textbox', { name: '名称', exact: true }), {
      target: { value: 'new_schema' },
    });
    fireEvent.click(screen.getByRole('button', { name: '提交变更', exact: true }));
    expect(mocks.api.mock.calls.some(([, options]) => options?.method === 'POST')).toBe(false);
    fireEvent.click(await screen.findByRole('button', { name: '确认执行', exact: true }));
    await waitFor(() =>
      expect(mocks.api).toHaveBeenCalledWith(
        '/catalog/execute',
        expect.objectContaining({
          workspace: 'w1',
          method: 'POST',
          body: expect.objectContaining({
            operationId: 'createSchema',
            path: { metalake: 'lake', catalog: 'catalog' },
            body: expect.objectContaining({ name: 'new_schema' }),
          }),
        }),
      ),
    );
  });
});

it('opens the authorized analysis as a draft and waits for an execution configuration', async () => {
  const id = '11111111-1111-4111-8111-111111111111';
  mocks.api.mockImplementation(async (path: string) => {
    if (path === `/analyses/library/${id}`)
      return { id, name: '区域营收', sql: 'SELECT 42 AS revenue', maxRows: 25 };
    if (path === '/analyses/completions') return [];
    return { items: [], total: 0, page: 1, size: 20 };
  });
  mount(
    <MemoryRouter initialEntries={[`/sql?analysis=${id}`]}>
      <SqlPage />
    </MemoryRouter>,
  );
  expect(await screen.findByRole('heading', { name: '区域营收' })).toBeTruthy();
  const editor = await screen.findByRole('textbox', { name: 'SQL 编辑器' });
  expect(editor.textContent).toContain('SELECT 42 AS revenue');
  expect((screen.getByRole('spinbutton', { name: '预览行数' }) as HTMLInputElement).value).toBe(
    '25',
  );
  expect((screen.getByRole('button', { name: '执行查询' }) as HTMLButtonElement).disabled).toBe(
    true,
  );
  expect(mocks.api).toHaveBeenCalledWith(
    `/analyses/library/${id}`,
    expect.objectContaining({ workspace: 'w1' }),
  );
  expect(mocks.api.mock.calls.some(([, options]) => options?.method === 'POST')).toBe(false);
});

it('cancels only the current managed run and resets its selection on workspace change', async () => {
  const oldRun = { id: 'old', mode: 'PREVIEW', state: 'SUCCEEDED', resultAvailable: false };
  const newRun = { id: 'new', mode: 'PREVIEW', state: 'RUNNING', resultAvailable: false };
  const emptyPage = { items: [], total: 0, page: 1, size: 20 };
  let acceptRun!: (value: typeof newRun) => void;
  const pendingSubmission = new Promise<typeof newRun>((resolve) => {
    acceptRun = resolve;
  });
  mocks.api.mockImplementation(
    async (path: string, options: { method?: string; workspace: string }) => {
      if (path.startsWith('/analyses/completions')) return [];
      if (path === '/execution/preview') {
        if (options.workspace === 'w2') throw new Error('当前空间没有对应资源');
        return { profileId: 'p1', sql: 'SELECT 1' };
      }
      if (options.workspace === 'w2') return emptyPage;
      if (path === '/execution/profiles?size=100')
        return {
          items: [{ id: 'p1', name: '查询配置', state: 'READY', queryCatalog: 'demo', plan: '' }],
        };
      if (path === '/execution/runs') return pendingSubmission;
      if (path.startsWith('/execution/runs?')) return { ...emptyPage, items: [oldRun], total: 1 };
      if (path === '/execution/runs/old') return oldRun;
      if (path === '/execution/runs/new')
        return options.method === 'DELETE' ? { ...newRun, state: 'CANCELLED' } : newRun;
      return emptyPage;
    },
  );
  function WorkspaceHarness() {
    const [workspace, setWorkspace] = useState('w1');
    mocks.workspaceId = workspace;
    return (
      <>
        <button onClick={() => setWorkspace('w2')}>切换工作空间</button>
        <SqlPage />
      </>
    );
  }
  mount(
    <MemoryRouter initialEntries={['/sql?managedAsset=a1&profile=p1']}>
      <WorkspaceHarness />
    </MemoryRouter>,
  );
  fireEvent.click(await screen.findByRole('tab', { name: '查询历史与结果' }));
  fireEvent.click(await screen.findByRole('button', { name: /^查\s*看$/ }));
  await waitFor(() =>
    expect(mocks.api).toHaveBeenCalledWith(
      '/execution/runs/old',
      expect.objectContaining({ workspace: 'w1' }),
    ),
  );
  const execute = screen.getByRole('button', { name: '执行查询' }) as HTMLButtonElement;
  await waitFor(() => expect(execute.disabled).toBe(false));
  fireEvent.click(execute);
  await waitFor(() =>
    expect(mocks.api).toHaveBeenCalledWith(
      '/execution/runs',
      expect.objectContaining({ method: 'POST', workspace: 'w1' }),
    ),
  );
  const cancel = screen.getByRole('button', { name: '取消请求' }) as HTMLButtonElement;
  expect(cancel.disabled).toBe(true);
  await act(async () => acceptRun(newRun));
  await waitFor(() => expect(cancel.disabled).toBe(false));
  fireEvent.click(cancel);
  await waitFor(() =>
    expect(mocks.api).toHaveBeenCalledWith('/execution/runs/new', {
      method: 'DELETE',
      workspace: 'w1',
    }),
  );
  expect(
    mocks.api.mock.calls.some(
      ([path, options]) => path === '/execution/runs/old' && options?.method === 'DELETE',
    ),
  ).toBe(false);
  fireEvent.click(screen.getByRole('button', { name: '切换工作空间' }));
  await waitFor(() =>
    expect(mocks.api).toHaveBeenCalledWith(
      '/execution/profiles?size=100',
      expect.objectContaining({ workspace: 'w2' }),
    ),
  );
  expect(
    mocks.api.mock.calls.some(
      ([path, options]) =>
        /^\/execution\/runs\/(old|new)/.test(path) && options?.workspace === 'w2',
    ),
  ).toBe(false);
});

it('saves controlled SQL as a private analysis without submitting an engine task', async () => {
  mocks.api.mockResolvedValue({
    id: 'analysis-new',
    name: '只读汇总',
    sql: 'SELECT 1',
    maxRows: 100,
    version: 0,
  });
  mount(
    <ManagedLibrary
      workspaceId="w1"
      sql="SELECT 1"
      maxRows={100}
      disabled={false}
      onLoad={vi.fn()}
    />,
  );
  fireEvent.click(screen.getByRole('button', { name: '保存分析', exact: true }));
  fireEvent.change(screen.getByRole('textbox', { name: '受控分析名称' }), {
    target: { value: '只读汇总' },
  });
  fireEvent.click(screen.getByRole('button', { name: /确\s*定/ }));
  await waitFor(() =>
    expect(mocks.api).toHaveBeenCalledWith(
      '/analyses/saved',
      expect.objectContaining({
        method: 'POST',
        workspace: 'w1',
        body: expect.objectContaining({
          sql: 'SELECT 1',
          maxRows: 100,
          name: '只读汇总',
          version: undefined,
        }),
      }),
    ),
  );
  expect(mocks.api.mock.calls.some((call) => String(call[0]).startsWith('/execution/'))).toBe(
    false,
  );
});

it('requests a shared restricted asset by its supplied identifier without fetching hidden metadata', async () => {
  mocks.admin = false;
  mocks.role = 'VIEWER';
  const assetId = '11111111-1111-4111-8111-111111111111';
  mocks.api.mockResolvedValue({ items: [], page: 1, size: 20, total: 0 });
  mount(<ResourceAccess initialAsset={assetId} />);
  expect(await screen.findByRole('dialog', { name: '申请资源权限' })).toBeTruthy();
  fireEvent.change(screen.getByLabelText('用途'), { target: { value: '业务复核' } });
  fireEvent.click(screen.getByRole('button', { name: /确\s*定/ }));
  await waitFor(() =>
    expect(mocks.api).toHaveBeenCalledWith(
      '/access/requests',
      expect.objectContaining({
        workspace: 'w1',
        method: 'POST',
        body: expect.objectContaining({ assetId, action: 'VIEW', reason: '业务复核' }),
      }),
    ),
  );
  expect(mocks.api.mock.calls.some(([path]) => path === `/assets/${assetId}`)).toBe(false);
});
