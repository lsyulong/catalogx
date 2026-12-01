import assert from 'node:assert/strict';
import { readFileSync, writeFileSync, mkdirSync, existsSync } from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
import { previewApi, workspaceId } from '../apps/web/tests/preview/fixtures.mjs';
const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const require = createRequire(path.join(root, 'apps/web/package.json'));
const { chromium } = require('playwright');
const output = path.resolve(root, process.env.CATALOGX_PREVIEW_OUTPUT ?? 'out/ui-c-20261121');
const dist = path.resolve(root, 'apps/web/dist');
assert.ok(
  existsSync(path.join(dist, 'index.html')),
  'Build the frontend before generating screenshots',
);
mkdirSync(output, { recursive: true });
const origin = 'https://catalogx.preview.invalid';
const pages = [
  ['login', '/login', '登录'],
  ['workbench', '/', '工作台'],
  ['assets', '/assets', '资产目录'],
  ['discovery', '/discovery', '接入数据'],
  ['catalog', '/catalog', '数据源目录'],
  ['governance', '/governance', '标签与权限'],
  ['sync', '/sync', '数据源同步'],
  ['sql', '/sql', 'SQL 查询'],
  ['semantic', '/semantic', '数据问答'],
  ['analyses', '/analyses', '已保存分析'],
  ['operations', '/operations', '运行监控'],
  ['members', '/members', '成员与访问'],
  ['audit', '/audit', '审计日志'],
  ['services', '/services', '数据连接'],
  ['connector-center', '/services?tab=connectors', '连接器中心'],
  ['paimon-setup', '/catalog?connector=paimon', 'Paimon 目录配置'],
  ['workspaces', '/workspaces', '工作空间设置'],
  ['account', '/account', '账号安全'],
  ['users', '/users', '账号管理'],
];
const results = [];
const unhandled = [];
const browser = await chromium.launch({
  channel: process.env.CATALOGX_BROWSER_CHANNEL ?? 'msedge',
  headless: true,
});
const banner =
  '<style>body{padding-top:28px!important}#workspace-navigation{top:28px!important;height:calc(100dvh - 28px)!important}#preview-note{position:fixed;inset:0 0 auto;height:28px;z-index:10000;display:flex;align-items:center;justify-content:center;font:12px/1.4 system-ui;background:#1d3158;color:#fff;letter-spacing:.4px}</style><div id="preview-note" role="note">离线界面预览 · 所有内容均为示例数据</div>';
async function context(viewport, options = {}) {
  const ctx = await browser.newContext({
    viewport,
    locale: 'zh-CN',
    serviceWorkers: 'block',
    reducedMotion: 'reduce',
  });
  await ctx.addInitScript(
    ({ workspaceId }) => {
      if (location.pathname !== '/login')
        sessionStorage.setItem('catalogx.session.token', 'offline-preview-only');
      sessionStorage.setItem('catalogx.workspace', workspaceId);
    },
    { workspaceId },
  );
  await ctx.route('**/*', async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin !== origin) {
      unhandled.push('Unexpected external request: ' + url.origin);
      return route.abort();
    }
    if (url.pathname.startsWith('/api/v1/')) {
      const reply = previewApi(request, root, options);
      if (!reply) {
        unhandled.push(request.method() + ' ' + url.pathname);
        return route.fulfill({ status: 501, json: { message: 'Offline fixture missing' } });
      }
      return route.fulfill({ status: reply.status, json: reply.json });
    }
    let file = path.resolve(dist, '.' + decodeURIComponent(url.pathname));
    assert.ok(file.startsWith(dist + path.sep) || file === dist, 'Unsafe preview path');
    if (request.isNavigationRequest()) file = path.join(dist, 'index.html');
    if (!existsSync(file) || file === dist) return route.fulfill({ status: 204, body: '' });
    const ext = path.extname(file);
    const types = {
      '.html': 'text/html',
      '.js': 'text/javascript',
      '.css': 'text/css',
      '.svg': 'image/svg+xml',
      '.png': 'image/png',
      '.json': 'application/json',
    };
    let body = readFileSync(file);
    if (ext === '.html') body = Buffer.from(body.toString().replace('<body>', '<body>' + banner));
    return route.fulfill({
      status: 200,
      contentType: types[ext] ?? 'application/octet-stream',
      body,
    });
  });
  return ctx;
}
async function visit(page, route) {
  await page.goto(origin + route);
  await page.waitForLoadState('networkidle');
  const url = new URL(page.url());
  assert.equal(url.pathname + url.search, route);
  await page.locator('h1').waitFor();
  assert.equal(await page.locator('h1').count(), 1, 'A route must have exactly one page heading');
}
async function capture(page, name, label) {
  await page.waitForLoadState('networkidle');
  await page.evaluate(() => document.fonts.ready);
  await page.evaluate(() => {
    window.scrollTo({ top: 0, left: 0, behavior: 'instant' });
    return new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)));
  });
  const size = await page.evaluate(() => ({
    viewport: innerWidth,
    width: document.documentElement.scrollWidth,
  }));
  await page.screenshot({
    path: path.join(output, name + '.png'),
    fullPage: true,
    animations: 'disabled',
  });
  assert.ok(size.width <= size.viewport, `${name} widens the page: ${JSON.stringify(size)}`);
  const heading = await page.locator('h1').innerText();
  results.push({ name, label, heading, ...size });
}
async function discovery(page) {
  await page.getByRole('combobox', { name: '目录连接', exact: true }).click();
  await page
    .locator('.ant-select-dropdown:visible')
    .getByText('企业数据目录', { exact: true })
    .click();
  await page.getByRole('treeitem', { name: 'sales', exact: true }).click();
  await page.getByRole('button', { name: 'orders', exact: true }).click();
  await page.getByRole('tab', { name: '字段（5）', exact: true }).click();
  await page.getByRole('cell', { name: 'customer_id', exact: true }).waitFor();
}
async function semanticWorkflow(page) {
  async function select(label, option) {
    const combo = page.getByRole('combobox', { name: label, exact: true });
    await combo.click();
    const list = await combo.getAttribute('aria-controls');
    assert.ok(list);
    await page
      .locator('.ant-select-dropdown:visible')
      .filter({ has: page.locator(`[id="${list}"]`) })
      .locator('.ant-select-item-option-content')
      .getByText(option, { exact: true })
      .click();
  }
  await select('已就绪执行配置', '商业数据 · 只读分析');
  await select('模型所在 Schema', 'sales');
  await select('语义模型', 'regional_sales');
  await page.getByRole('textbox', { name: '问题', exact: true }).fill('营收');
  await select('分组维度', 'region');
  await page.getByRole('button', { name: '生成查询草稿', exact: true }).click();
  await page.getByRole('button', { name: '确认并运行', exact: true }).click();
  await page.getByRole('cell', { name: '150', exact: true }).waitFor();
  await page.getByText('实际读取的来源', { exact: true }).waitFor();
  await page.getByText('智能追问', { exact: true }).click();
  const input = page.getByRole('textbox', { name: '问题', exact: true });
  const generate = page.getByRole('button', { name: '生成查询草稿', exact: true });
  await input.fill('按地区拆开看');
  await generate.click();
  await page.getByRole('status').filter({ hasText: '请补充要查看的指标' }).waitFor();
  await input.fill('总营收是多少？');
  await generate.click();
  await page.getByText('追问上下文', { exact: true }).waitFor();
  await input.fill('按地区拆开看');
  await generate.click();
  await page.getByText(/GROUP BY "region"/).waitFor();
  const submitting = page.waitForRequest(
    (request) => request.method() === 'POST' && request.url().endsWith('/semantic/runs'),
  );
  await page.getByRole('button', { name: '确认并运行', exact: true }).click();
  assert.equal((await submitting).postDataJSON().question.dimension, 'region');
  await page.getByRole('cell', { name: '150', exact: true }).waitFor();
  await page.getByText('占比分析', { exact: true }).click();
  await select('计数指标', 'customer_count');
  await select('分母范围字段', 'month_code');
  await page.getByRole('textbox', { name: '分母范围数值' }).fill('201202');
  await select('分子附加条件字段', 'consumption');
  await page.getByRole('textbox', { name: '分子附加条件数值' }).fill('528.30');
  await generate.click();
  await page.getByText(/WITH counts AS/).waitFor();
  await page.getByRole('button', { name: '确认并运行', exact: true }).click();
  await page.getByText('66.62%', { exact: true }).waitFor();
  await page.getByText('语义定义指纹', { exact: true }).waitFor();
}
try {
  for (const [prefix, viewport] of [
    ['desktop', { width: 1440, height: 1000 }],
    ['mobile', { width: 375, height: 812 }],
  ]) {
    const ctx = await context(viewport);
    const page = await ctx.newPage();
    const errors = [];
    page.on('pageerror', (error) => errors.push(error.message));
    for (const [name, route, label] of pages) {
      await visit(page, route);
      if (name !== 'login') {
        assert.equal(
          await page.getByRole('button', { name: '展开导航菜单', exact: true }).isVisible(),
          prefix === 'mobile',
        );
        if (prefix === 'desktop')
          assert.equal(
            await page.getByRole('button', { name: '关闭导航菜单', exact: true }).isVisible(),
            false,
          );
        if (prefix === 'desktop') {
          const footerBackground = await page
            .locator('#workspace-navigation footer')
            .evaluate((node) => getComputedStyle(node).backgroundColor);
          assert.equal(
            footerBackground,
            'rgba(0, 0, 0, 0)',
            'Sidebar footer must share the dark navigation surface',
          );
        }
      }
      if (name === 'discovery') await discovery(page);
      if (name === 'semantic') await semanticWorkflow(page);
      if (name === 'connector-center') {
        await page.getByRole('combobox', { name: '待检查的目录连接', exact: true }).click();
        await page
          .locator('.ant-select-dropdown:visible')
          .getByText('企业数据目录', { exact: true })
          .click();
        await page.getByRole('button', { name: '验证元数据', exact: true }).click();
        await page.getByText('元数据可读 · jdbc-postgresql', { exact: true }).waitFor();
      }
      if (name === 'paimon-setup') {
        await page.getByText('Paimon · 目录配置', { exact: true }).waitFor();
        assert.equal(await page.getByLabel('token-provider', { exact: true }).inputValue(), 'bear');
        assert.equal(
          await page.getByLabel('token', { exact: true }).getAttribute('type'),
          'password',
        );
      }
      await capture(page, `${prefix}-${name}`, label + (prefix === 'mobile' ? ' · 窄屏' : ''));
    }
    assert.deepEqual(errors, [], 'Runtime page errors');
    await ctx.close();
  }
  const ctx = await context({ width: 1440, height: 1000 });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  await visit(page, '/');
  await page.getByRole('button', { name: '搜索当前工作空间资产', exact: true }).click();
  await page.getByRole('searchbox', { name: '全局资产搜索', exact: true }).waitFor();
  await page
    .getByRole('dialog')
    .getByRole('link', { name: /订单明细/ })
    .waitFor();
  await capture(page, 'workspace-search', '当前空间资产搜索');
  await page.keyboard.press('Escape');
  await page.getByRole('dialog').waitFor({ state: 'hidden' });
  await visit(page, '/users');
  assert.equal(await page.getByRole('heading', { name: '企业身份绑定', exact: true }).count(), 0);
  const search = await page.getByRole('searchbox', { name: '搜索账号' }).boundingBox();
  const table = await page.getByRole('table').boundingBox();
  assert.ok(search.y < table.y);
  for (const [tab, name, label] of [
    ['企业身份', 'enterprise-identities', '企业身份绑定'],
    ['平台审计', 'platform-audit', '平台审计'],
  ]) {
    await page.getByRole('tab', { name: tab, exact: true }).click();
    assert.equal(await page.getByRole('searchbox', { name: '搜索账号' }).count(), 0);
    await capture(page, name, label);
  }
  await visit(page, '/members');
  await page.getByRole('tab', { name: '资源权限', exact: true }).click();
  await capture(page, 'resource-access', '资源权限');
  await page.getByRole('tab', { name: '空间授权', exact: true }).click();
  await capture(page, 'resource-grants', '资源授权');
  await visit(page, '/sync');
  await page.getByRole('tab', { name: '执行历史', exact: true }).click();
  await capture(page, 'sync-history', '同步历史');
  await page.getByRole('button', { name: '查看差异', exact: true }).first().click();
  await page.getByRole('dialog').waitFor();
  await capture(page, 'sync-details', '差异确认抽屉');
  await visit(page, '/operations');
  await page.getByRole('tab', { name: '上游作业', exact: true }).click();
  await capture(page, 'upstream-jobs', '上游作业');
  await visit(page, '/analyses');
  await page.getByRole('link', { name: '在 SQL 查询中打开', exact: true }).first().click();
  await page.getByRole('heading', { name: '区域营收分析', exact: true }).waitFor();
  const execute = page.getByRole('button', { name: '执行查询', exact: true });
  assert.ok(await execute.isDisabled(), 'Opened analysis must wait for an execution configuration');
  await capture(page, 'opened-analysis', '从资源库载入 SQL 草稿');
  await visit(page, '/sql');
  await page.getByRole('combobox', { name: '执行配置', exact: true }).click();
  await page.getByText('商业数据 · 只读分析 · 可用', { exact: true }).last().click();
  await page
    .getByRole('textbox', { name: 'SQL 编辑器', exact: true })
    .fill(
      'SELECT region, COUNT(*) AS order_count, SUM(amount) AS revenue\nFROM commerce.sales.orders\nGROUP BY region;',
    );
  await page.getByRole('button', { name: '执行查询', exact: true }).click();
  await page.getByRole('cell', { name: '48620.50', exact: true }).waitFor();
  await capture(page, 'sql-results', 'SQL 结果预览');
  await page.getByRole('tab', { name: '部署默认连接', exact: true }).click();
  await capture(page, 'sql-default', '默认连接分析');
  const dialogs = [
    ['/assets', '登记资产', 'asset-create', '登记资产抽屉'],
    ['/assets', '订单明细', 'asset-details', '资产详情与血缘'],
    ['/members', '添加成员', 'member-edit', '成员配置'],
    ['/services', '新建连接', 'connection-edit', '连接配置'],
    ['/sync', '新建同步任务', 'sync-edit', '同步任务配置'],
    ['/users', '创建账号', 'user-create', '创建账号'],
    ['/workspaces', '新建工作空间', 'workspace-create', '新建工作空间'],
    ['/workspaces', '转移工作空间所有权', 'ownership', '所有权交接'],
    ['/sql', '配置执行连接', 'execution-profile', '执行配置'],
  ];
  for (const [route, button, name, label] of dialogs) {
    await visit(page, route);
    await page.getByRole('button', { name: button, exact: true }).first().click();
    await page.getByRole('dialog').waitFor();
    if (name === 'asset-details') {
      await page.getByRole('tab', { name: '血缘与治理', exact: true }).click();
      const expand = page.getByRole('button', { name: /展开行|expand row/i }).first();
      await expand.click();
      const target = page.getByRole('cell', { name: 'total_revenue', exact: true });
      await target.scrollIntoViewIfNeeded();
    }
    await capture(page, name, label);
  }
  await visit(page, '/operations');
  await page.getByRole('tab', { name: '查询引擎', exact: true }).click();
  await page.getByRole('cell', { name: 'commerce', exact: true }).waitFor();
  await capture(page, 'ducklake-checkpoints', 'DuckLake 检查点');
  await visit(page, '/assets');
  await page.getByRole('button', { name: '商品图像向量', exact: true }).click();
  await page.getByRole('tab', { name: '向量检索', exact: true }).click();
  const vectorInput = page.getByRole('textbox', { name: /查询向量/ });
  await vectorInput.fill('[1.1]');
  await page.getByRole('button', { name: '检索近邻', exact: true }).click();
  await page.getByText('请输入 2 个有限数值。', { exact: true }).waitFor();
  await vectorInput.fill('[1.1, 1.1]');
  await page.getByRole('button', { name: '检索近邻', exact: true }).click();
  await page.getByRole('cell', { name: 'SKU-102', exact: true }).waitFor();
  await capture(page, 'lance-vector-search', 'Lance 向量检索');
  assert.deepEqual(errors, []);
  await ctx.close();
  const emptyContext = await context({ width: 1440, height: 1000 }, { empty: true, oidc: false });
  const emptyPage = await emptyContext.newPage();
  await visit(emptyPage, '/assets');
  await capture(emptyPage, 'assets-empty', '资产空状态');
  await visit(emptyPage, '/users');
  await emptyPage.getByRole('tab', { name: '企业身份', exact: true }).click();
  await emptyPage.getByText('企业登录尚未配置', { exact: true }).waitFor();
  assert.equal(await emptyPage.getByRole('table').count(), 0);
  await capture(emptyPage, 'identity-not-configured', '企业登录未配置');
  await emptyContext.close();
  const mobileContext = await context({ width: 375, height: 812 });
  const mobilePage = await mobileContext.newPage();
  await visit(mobilePage, '/');
  await mobilePage.getByRole('button', { name: '展开导航菜单', exact: true }).click();
  await capture(mobilePage, 'mobile-navigation', '窄屏导航菜单');
  await mobilePage.getByRole('link', { name: '资产目录', exact: true }).click();
  await mobilePage.getByRole('heading', { name: '资产目录', exact: true }).waitFor();
  assert.equal(
    await mobilePage.getByRole('button', { name: '展开导航菜单' }).getAttribute('aria-expanded'),
    'false',
  );
  for (const [route, button, name, label] of [
    ['/assets', '登记资产', 'mobile-asset-create', '窄屏登记资产'],
    ['/assets', '订单明细', 'mobile-asset-details', '窄屏资产详情'],
    ['/services', '新建连接', 'mobile-connection-edit', '窄屏连接配置'],
    ['/users', '创建账号', 'mobile-user-create', '窄屏创建账号'],
    ['/sql', '配置执行连接', 'mobile-execution-profile', '窄屏数据库分析配置'],
  ]) {
    await visit(mobilePage, route);
    await mobilePage.getByRole('button', { name: button, exact: true }).first().click();
    await mobilePage.getByRole('dialog').waitFor();
    await capture(mobilePage, name, label);
    const rect = await mobilePage.getByRole('dialog').boundingBox();
    assert.ok(rect.x >= 0 && rect.x + rect.width <= 376);
    if (name === 'mobile-execution-profile') {
      const confirm = mobilePage.locator('.ant-modal-footer .ant-btn-primary');
      await confirm.scrollIntoViewIfNeeded();
      const buttonBounds = await confirm.boundingBox();
      assert.ok(buttonBounds.y >= 0 && buttonBounds.y + buttonBounds.height <= 812);
      await capture(mobilePage, 'mobile-execution-profile-footer', '窄屏分析配置底部操作');
    }
  }
  await mobilePage.setViewportSize({ width: 1366, height: 600 });
  await visit(mobilePage, '/users');
  const navigation = mobilePage.getByRole('navigation', { name: '主导航' });
  await navigation.evaluate((node) => {
    node.scrollTop = node.scrollHeight;
  });
  const lastItem = await navigation
    .getByRole('link', { name: '账号管理', exact: true })
    .boundingBox();
  const navBounds = await navigation.boundingBox();
  assert.ok(
    lastItem.y >= navBounds.y && lastItem.y + lastItem.height <= navBounds.y + navBounds.height + 1,
  );
  await capture(mobilePage, 'short-navigation', '短屏导航');
  await mobileContext.close();
  assert.deepEqual(
    unhandled,
    [],
    'Every preview request must be intercepted and explicitly supported',
  );
  writeFileSync(
    path.join(output, 'results.json'),
    JSON.stringify(
      {
        mode: 'offline-fixtures',
        businessServicesStarted: false,
        externalRequests: 0,
        screenshots: results,
      },
      null,
      2,
    ),
  );
  const cards = results

    .map(
      (r) =>
        `<a href="${r.name}.png"><img src="${r.name}.png" alt="${r.label}"><strong>${r.label}</strong><small>${r.name}</small></a>`,
    )
    .join('');
  writeFileSync(
    path.join(output, 'gallery.html'),
    `<!doctype html><html lang="zh-CN"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>CatalogX 全模块页面预览</title><style>*{box-sizing:border-box}body{margin:0;padding:36px;background:#f3f6fb;color:#1b2d4d;font:14px/1.7 system-ui,"Microsoft YaHei"}h1{margin:0;font-size:28px}p{color:#52647c;margin-bottom:28px}.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(300px,1fr));gap:20px}a{background:white;border:1px solid #dfe6f0;border-radius:10px;overflow:hidden;text-decoration:none;color:inherit}img{display:block;width:100%;height:210px;object-fit:cover;object-position:top;border-bottom:1px solid #e4e9f1}strong,small{display:block;margin:12px 16px}small{color:#64748b;font-size:12px}</style><h1>CatalogX 全模块页面预览</h1><p>使用真实编译产物和离线测试数据生成，未启动或连接业务服务。点击查看完整截图；同目录含全部窄屏截图。</p><div class="grid">${cards}</div></html>`,
  );
  console.log(JSON.stringify({ screenshots: results.length, externalRequests: 0, output }));
} finally {
  await browser.close();
}
