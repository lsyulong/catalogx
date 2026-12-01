import { navigate } from './navigation';
import { expect, test } from '@playwright/test';
import type { APIRequestContext, Page } from '@playwright/test';

const username = process.env.CATALOGX_BOOTSTRAP_USERNAME ?? 'admin';
const password = process.env.CATALOGX_BOOTSTRAP_PASSWORD;
const realUpstreams = process.env.CATALOGX_E2E_UPSTREAMS === 'true';
if (!password) throw new Error('CATALOGX_BOOTSTRAP_PASSWORD is required for local E2E tests');

async function login(page: Page, user = username, secret = password!) {
  await page.goto('/login');
  await page.getByLabel('用户名', { exact: true }).fill(user);
  await page.getByLabel('密码', { exact: true }).fill(secret);
  await page.getByRole('button', { name: '登录工作空间', exact: true }).click();
  await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible();
}
async function adminToken(request: APIRequestContext) {
  const response = await request.post('/api/v1/auth/login', { data: { username, password } });
  expect(response.ok()).toBeTruthy();
  return ((await response.json()) as { token: string }).token;
}

test('account search and remote member selection use paged users', async ({ page, request }) => {
  const token = await adminToken(request);
  const username = `search-${Date.now()}`;
  const displayName = `检索成员 ${Date.now()}`;
  const created = await request.post('/api/v1/users', {
    headers: { Authorization: `Bearer ${token}` },
    data: { username, displayName, password },
  });
  expect(created.status()).toBe(201);
  await login(page);
  await navigate(page, '账号管理');
  await page.getByRole('searchbox', { name: '搜索账号' }).fill(username);
  await page.getByRole('searchbox', { name: '搜索账号' }).press('Enter');
  await expect(page.getByRole('row').filter({ hasText: username })).toBeVisible();
  await navigate(page, '成员与访问');
  await page.getByRole('button', { name: /添加成员/ }).click();
  await page.getByLabel('平台账号', { exact: true }).fill(username);
  await page.getByText(`${displayName} · ${username}`, { exact: true }).last().click();
  await page.getByRole('button', { name: '保存成员权限', exact: true }).click();
  await expect(page.getByRole('row').filter({ hasText: username })).toBeVisible();
});

test('real Gravitino discovery registers the shared sample table', async ({ page, request }) => {
  test.skip(!realUpstreams, 'Requires tools/demo.ps1 and real local upstream services');
  await login(page);
  await navigate(page, '接入数据');
  const token = await adminToken(request);
  const me = await request.get('/api/v1/auth/me', {
    headers: { Authorization: `Bearer ${token}` },
  });
  const session = (await me.json()) as { workspaces: { id: string; slug: string }[] };
  const workspace = session.workspaces.find((item) => item.slug === 'default')!;
  const headers = { Authorization: `Bearer ${token}`, 'X-Workspace-Id': workspace.id };
  const connectionName = `发现测试 ${Date.now()}`;
  const created = await request.post('/api/v1/connections', {
    headers,
    data: {
      name: connectionName,
      provider: 'gravitino',
      endpoint: process.env.CATALOGX_E2E_GRAVITINO_URL ?? 'http://gravitino:8090',
      scopeMetalake: 'catalogx',
      scopeCatalog: 'demo',
      enabled: true,
    },
  });
  expect(created.status()).toBe(201);
  await page.reload();
  await page.getByRole('combobox', { name: '目录连接', exact: true }).click();
  await page.getByText(connectionName, { exact: true }).last().click();
  await page.getByRole('treeitem', { name: 'sales', exact: true }).click();
  await page.getByRole('button', { name: 'orders', exact: true }).click();
  await page.getByRole('button', { name: '登记到空间', exact: true }).click();
  await expect(page.getByRole('button', { name: '已登记并采集详情', exact: true })).toBeVisible();
  await page.screenshot({ path: 'test-results/discovery.png', fullPage: true });
  await navigate(page, '资产目录');
  const row = page.getByRole('row').filter({ hasText: 'catalogx.demo.sales.orders' });
  await expect(row).toBeVisible();
  await row.getByRole('button', { name: 'orders', exact: true }).click();
  await expect(
    page.getByText('gravitino://catalogx/demo/sales/orders', { exact: true }),
  ).toBeVisible();
});

test('real schema synchronization previews changes before registration', async ({
  page,
  request,
}) => {
  test.skip(!realUpstreams, 'Requires isolated real Gravitino services');
  test.setTimeout(60_000);
  const token = await adminToken(request);
  const suffix = Date.now();
  const name = `同步验收 ${suffix}`;
  const created = await request.post('/api/v1/workspaces', {
    headers: { Authorization: `Bearer ${token}` },
    data: { slug: `sync-${suffix}`, name },
  });
  expect(created.status()).toBe(201);
  await login(page);
  const chooser = page.getByRole('combobox', { name: '切换工作空间', exact: true });
  await chooser.click();
  await chooser.fill(name);
  await page.getByText(name, { exact: true }).last().click();
  await navigate(page, '数据源同步');
  await page.getByRole('button', { name: '新建同步任务', exact: true }).click();
  const modal = page.getByRole('dialog', { name: '新建同步任务', exact: true });
  await modal.getByLabel('任务名称', { exact: true }).fill(`订单目录 ${suffix}`);
  await modal.getByLabel('Metalake', { exact: true }).fill('catalogx');
  await modal.getByLabel('数据目录', { exact: true }).fill('demo');
  await modal.getByLabel('Schema', { exact: true }).fill('sales');
  await modal.getByRole('button', { name: '保存任务', exact: true }).click();
  await expect(modal).not.toBeVisible();
  await page
    .getByRole('row')
    .filter({ hasText: `订单目录 ${suffix}` })
    .getByRole('button', { name: '扫描差异', exact: true })
    .click();
  const drawer = page.getByRole('dialog', { name: '扫描与差异确认', exact: true });
  await expect(drawer.getByText('待确认', { exact: true })).toBeVisible({ timeout: 25_000 });
  await expect(drawer.getByRole('cell', { name: 'orders', exact: true })).toBeVisible();
  const workspaceId = ((await created.json()) as { id: string }).id;
  const before = await request.get('/api/v1/assets', {
    headers: { Authorization: `Bearer ${token}`, 'X-Workspace-Id': workspaceId },
  });
  expect(((await before.json()) as { total: number }).total).toBe(0);
  await drawer.getByRole('button', { name: '确认登记与更新', exact: true }).click();
  await page.getByRole('button', { name: '确认同步', exact: true }).last().click();
  await expect(drawer.getByText('已确认', { exact: true })).toBeVisible();
  const after = await request.get('/api/v1/assets', {
    headers: { Authorization: `Bearer ${token}`, 'X-Workspace-Id': workspaceId },
  });
  expect(((await after.json()) as { total: number }).total).toBe(1);
});

test('real SwanLake queries return analysis and enforce preview limits', async ({
  page,
  request,
}) => {
  test.skip(!realUpstreams, 'Requires tools/demo.ps1 and real local upstream services');
  test.setTimeout(60_000);
  const errors: string[] = [];
  page.on('pageerror', (error) => errors.push(error.message));
  await login(page);
  await navigate(page, 'SQL 查询');
  await page.getByRole('tab', { name: '部署默认连接', exact: true }).click();
  await page
    .getByRole('textbox', { name: 'SQL 编辑器' })
    .fill(
      'SELECT region, COUNT(*) AS order_count, SUM(amount) AS revenue FROM demo.sales.orders GROUP BY region ORDER BY revenue DESC',
    );
  await page.getByRole('button', { name: '执行查询', exact: true }).click();
  await expect(page.getByText('已完成', { exact: true })).toBeVisible({ timeout: 25_000 });
  await expect(page.getByRole('cell', { name: '华东', exact: true })).toBeVisible();
  await page.screenshot({ path: 'test-results/sql.png', fullPage: true });
  await page
    .getByRole('textbox', { name: 'SQL 编辑器' })
    .fill('SELECT * FROM demo.sales.orders ORDER BY id LIMIT 100');
  await page.getByRole('spinbutton', { name: '预览行数' }).fill('2');
  await page.getByRole('button', { name: '执行查询', exact: true }).click();
  await expect(page.getByText('已达到预览上限', { exact: true })).toBeVisible({ timeout: 25_000 });
  await expect(page.getByText('预览 2 行', { exact: true })).toBeVisible();
  const token = await adminToken(request);
  const authorization = { Authorization: `Bearer ${token}` };
  const me = await request.get('/api/v1/auth/me', { headers: authorization });
  const session = (await me.json()) as { workspaces: { id: string; slug: string }[] };
  const workspaceId = session.workspaces.find((w) => w.slug === 'default')!.id;
  const headers = { ...authorization, 'X-Workspace-Id': workspaceId };
  const before = await request.get('http://127.0.0.1:4215/status.json');
  const initialSessions = ((await before.json()) as { sessions: { total_sessions: number } })
    .sessions.total_sessions;
  for (let attempt = 0; attempt < 17; attempt++) {
    const submitted = await request.post('/api/v1/queries', {
      headers,
      data: { sql: 'SELECT 1 AS ready', maxRows: 1 },
    });
    expect(submitted.status()).toBe(202);
    const job = (await submitted.json()) as { id: string };
    await expect
      .poll(async () => {
        const response = await request.get(`/api/v1/queries/${job.id}`, { headers });
        return ((await response.json()) as { state: string }).state;
      })
      .toBe('SUCCEEDED');
  }
  const after = await request.get('http://127.0.0.1:4215/status.json');
  const finalSessions = ((await after.json()) as { sessions: { total_sessions: number } }).sessions
    .total_sessions;
  expect(finalSessions).toBeLessThanOrEqual(initialSessions + 1);
  expect(errors).toEqual([]);
});

test('login, asset CRUD and audit use the real backend', async ({ page }) => {
  const errors: string[] = [];
  page.on('pageerror', (error) => errors.push(error.message));
  await login(page);
  await navigate(page, '资产目录');
  await expect(page).toHaveURL(/\/assets$/);
  await page.reload();
  await expect(page.getByRole('heading', { name: '资产目录', exact: true })).toBeVisible();
  const suffix = Date.now();
  const original = `浏览器订单 ${suffix}`;
  const updated = `已更新订单 ${suffix}`;
  await page.getByRole('button', { name: /登记资产/ }).click();
  await page.getByLabel('资产名称', { exact: true }).fill(original);
  await page.getByLabel('完整名称', { exact: true }).fill(`e2e.orders_${suffix}`);
  await page.getByLabel('资产描述', { exact: true }).fill('浏览器端到端验证');
  await page.getByRole('button', { name: '保存资产', exact: true }).click();
  let row = page.getByRole('row').filter({ hasText: original });
  await expect(row).toBeVisible();
  await row.getByRole('button', { name: original, exact: true }).click();
  await expect(page.getByText('浏览器端到端验证', { exact: true })).toBeVisible();
  await page.getByRole('button', { name: '关闭详情', exact: true }).click();
  await row.getByRole('button', { name: '编辑', exact: true }).click();
  await page.getByLabel('资产名称', { exact: true }).fill(updated);
  await page.getByRole('button', { name: '保存资产', exact: true }).click();
  row = page.getByRole('row').filter({ hasText: updated });
  await expect(row).toBeVisible();
  await navigate(page, '审计日志');
  await expect(page.getByRole('cell', { name: `登记资产 ${original}`, exact: true })).toBeVisible();
  await expect(page.getByRole('cell', { name: `更新资产 ${updated}`, exact: true })).toBeVisible();
  await navigate(page, '资产目录');
  await page
    .getByRole('row')
    .filter({ hasText: updated })
    .getByRole('button', { name: '移除', exact: true })
    .click();
  await page.getByRole('button', { name: '确认移除', exact: true }).click();
  await expect(page.getByRole('row').filter({ hasText: updated })).toHaveCount(0);
  await page.screenshot({ path: 'test-results/assets.png', fullPage: true });
  expect(errors).toEqual([]);
});

test('read-only membership is enforced in UI and API', async ({ page, request }) => {
  const token = await adminToken(request);
  const suffix = Date.now();
  const user = `reader-${suffix}`;
  const headers = { Authorization: `Bearer ${token}` };
  const userResponse = await request.post('/api/v1/users', {
    headers,
    data: { username: user, displayName: '浏览器只读成员', password },
  });
  expect(userResponse.status()).toBe(201);
  const userId = ((await userResponse.json()) as { id: string }).id;
  const wsResponse = await request.post('/api/v1/workspaces', {
    headers,
    data: { slug: `e2e-${suffix}`, name: `只读空间 ${suffix}` },
  });
  const workspaceId = ((await wsResponse.json()) as { id: string }).id;
  expect(
    (
      await request.put(`/api/v1/members/${userId}`, {
        headers: { ...headers, 'X-Workspace-Id': workspaceId },
        data: { role: 'VIEWER' },
      })
    ).status(),
  ).toBe(200);
  await login(page, user);
  await navigate(page, '资产目录');
  await expect(page.getByRole('button', { name: /登记资产/ })).toHaveCount(0);
  await navigate(page, '成员与访问');
  await expect(
    page.getByText('成员名单与角色由工作空间所有者管理；你可以在上方查看和申请资源权限。', {
      exact: true,
    }),
  ).toBeVisible();
  await expect(page.getByRole('button', { name: /添加成员/ })).toHaveCount(0);
  const readerLogin = await request.post('/api/v1/auth/login', {
    data: { username: user, password },
  });
  const readerToken = ((await readerLogin.json()) as { token: string }).token;
  const blocked = await request.post('/api/v1/assets', {
    headers: { Authorization: `Bearer ${readerToken}`, 'X-Workspace-Id': workspaceId },
    data: { name: '不可写入', qualifiedName: `denied.${suffix}`, kind: 'TABLE', description: '' },
  });
  expect(blocked.status()).toBe(403);
});

test('service capabilities are honest and logout clears access', async ({ page }) => {
  await login(page);
  await navigate(page, '数据连接');
  await page.getByRole('tab', { name: '平台默认服务', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Gravitino', exact: true })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'SwanLake', exact: true })).toBeVisible();
  await expect(page.getByText('普通成员 SQL 暂未开放。', { exact: false })).toBeVisible();
  await page.getByRole('button', { name: '退出', exact: true }).click();
  await expect(page.getByRole('heading', { name: '登录数据工作空间', exact: true })).toBeVisible();
  await page.goto('/assets');
  await expect(page.getByRole('heading', { name: '登录数据工作空间', exact: true })).toBeVisible();
});

test('workspace switching never displays another workspace cache', async ({ page, request }) => {
  const token = await adminToken(request);
  const suffix = Date.now();
  const headers = { Authorization: `Bearer ${token}` };
  const names = [`空间甲 ${suffix}`, `空间乙 ${suffix}`];
  for (let index = 0; index < 2; index++) {
    const ws = await request.post('/api/v1/workspaces', {
      headers,
      data: { slug: `switch-${suffix}-${index}`, name: names[index] },
    });
    const workspaceId = ((await ws.json()) as { id: string }).id;
    const created = await request.post('/api/v1/assets', {
      headers: { ...headers, 'X-Workspace-Id': workspaceId },
      data: {
        name: `专属资产${index}-${suffix}`,
        qualifiedName: `switch.${suffix}.${index}`,
        kind: 'TABLE',
        description: '',
      },
    });
    expect(created.status()).toBe(201);
  }
  await login(page);
  await navigate(page, '资产目录');
  for (let index = 0; index < 2; index++) {
    await page.getByRole('combobox', { name: '切换工作空间', exact: true }).click();
    await page.getByRole('combobox', { name: '切换工作空间', exact: true }).fill(names[index]);
    await page.getByText(names[index], { exact: true }).last().click();
    await expect(
      page.getByRole('row').filter({ hasText: `专属资产${index}-${suffix}` }),
    ).toBeVisible();
    await expect(
      page.getByRole('row').filter({ hasText: `专属资产${1 - index}-${suffix}` }),
    ).toHaveCount(0);
  }
  await page.setViewportSize({ width: 1366, height: 1000 });
  await navigate(page, '工作台');
  await expect(page.getByText(`专属资产1-${suffix}`, { exact: true })).toBeVisible();
  await page.screenshot({ path: 'test-results/workbench.png', fullPage: true });
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible();
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth),
  ).toBeTruthy();
  await page.screenshot({ path: 'test-results/workbench-mobile.png', fullPage: true });
});

test('named connection editing never reveals its stored credential', async ({ page, request }) => {
  await login(page);
  await navigate(page, '数据连接');
  const name = `受控连接-${Date.now()}`;
  await page.getByRole('button', { name: '新建连接', exact: true }).click();
  await page.getByLabel('连接名称', { exact: true }).fill(name);
  await page.getByLabel('协议地址', { exact: true }).fill('http://gravitino:8090');
  await page.getByLabel('允许管理的 Metalake', { exact: true }).fill('demo');
  await page.getByLabel('允许管理的 Catalog', { exact: true }).fill('sales');
  await page
    .getByLabel('Authorization（留空保留原凭据）', { exact: true })
    .fill('Bearer synthetic-e2e-only');
  await page.getByRole('button', { name: /确\s*定/ }).click();
  const row = page.getByRole('row').filter({ hasText: name });
  await expect(row).toBeVisible();
  await row.getByRole('button', { name: /编\s*辑/ }).click();
  await expect(page.getByLabel('Authorization（留空保留原凭据）', { exact: true })).toHaveValue('');
  await page.getByRole('button', { name: /取\s*消/, exact: true }).click();
  const token = await adminToken(request);
  const workspace = await page.evaluate(() => sessionStorage.getItem('catalogx.workspace'));
  expect(workspace).toBeTruthy();
  const result = await request.get('/api/v1/connections?size=100', {
    headers: { Authorization: `Bearer ${token}`, 'X-Workspace-Id': workspace! },
  });
  expect(result.ok()).toBeTruthy();
  expect(await result.text()).not.toContain('synthetic-e2e-only');
});

test('operations page reports real control-plane readiness and downloads diagnostics', async ({
  page,
}) => {
  await login(page);
  await navigate(page, '运行监控');
  await expect(page.getByText('控制面就绪', { exact: true })).toBeVisible();
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: '下载脱敏诊断包', exact: true }).click();
  expect((await download).suggestedFilename()).toBe('catalogx-diagnostics.zip');
});

test('navigation remains inside the viewport while long pages and menus scroll independently', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1366, height: 600 });
  await login(page);
  await expect(page.getByRole('button', { name: /登记资产|新建工作空间/ })).toHaveCount(0);
  const nav = page.getByRole('navigation', { name: '主导航' });
  await nav.getByRole('button', { name: '管理', exact: true }).click();
  const last = nav.getByRole('link', { name: '账号管理', exact: true });
  await nav.hover();
  await page.mouse.wheel(0, 1500);
  await expect(last).toBeInViewport();
  await last.click();
  await expect(page.getByRole('heading', { name: '账号管理', exact: true })).toBeVisible();
  await page.reload();
  await expect(last).toBeInViewport();
  const layout = await page.locator('aside').evaluate((sidebar) => {
    const nav = sidebar.querySelector('nav')!.getBoundingClientRect();
    const footer = sidebar.querySelector('footer')!.getBoundingClientRect();
    return {
      position: getComputedStyle(sidebar).position,
      navAboveFooter: nav.bottom <= footer.top + 1,
      footerVisible: footer.bottom <= innerHeight,
    };
  });
  expect(layout).toEqual({ position: 'fixed', navAboveFooter: true, footerVisible: true });
  await page.goto('/');
  await page.evaluate(() => window.scrollTo(0, document.documentElement.scrollHeight));
  expect(
    await page.locator('aside').evaluate((sidebar) => sidebar.getBoundingClientRect().top),
  ).toBe(0);
  await page.goto('/assets');
  await expect(page.getByRole('button', { name: /登记资产/ })).toHaveCount(1);
  await page.goto('/workspaces');
  await expect(page.getByRole('button', { name: '新建工作空间', exact: true })).toBeVisible();
});

test('mobile SQL controls wrap without widening the page', async ({ page }) => {
  await page.setViewportSize({ width: 375, height: 812 });
  await login(page);
  await navigate(page, 'SQL 查询');
  await expect(page.getByRole('heading', { name: 'SQL 查询', exact: true })).toBeVisible();
  const width = await page.evaluate(() => ({
    viewport: innerWidth,
    content: document.documentElement.scrollWidth,
  }));
  expect(width.content).toBeLessThanOrEqual(width.viewport);
  await expect(page.getByRole('button', { name: '配置执行连接', exact: true })).toBeInViewport();
});
