import { navigate } from './navigation';
import { randomUUID } from 'node:crypto';
import { expect, test } from '@playwright/test';
import type { APIRequestContext, Page } from '@playwright/test';

const adminName = process.env.CATALOGX_BOOTSTRAP_USERNAME ?? 'admin';
const adminPassword = process.env.CATALOGX_BOOTSTRAP_PASSWORD;
if (!adminPassword) throw new Error('CATALOGX_BOOTSTRAP_PASSWORD is required');
async function token(request: APIRequestContext, username = adminName, password = adminPassword!) {
  const response = await request.post('/api/v1/auth/login', { data: { username, password } });
  expect(response.status()).toBe(200);
  return ((await response.json()) as { token: string }).token;
}
async function signIn(page: Page, username: string, password: string) {
  await page.goto('/login');
  await page.getByLabel('用户名', { exact: true }).fill(username);
  await page.getByLabel('密码', { exact: true }).fill(password);
  await page.getByRole('button', { name: '登录工作空间', exact: true }).click();
}
async function account(request: APIRequestContext, force: boolean) {
  const admin = await token(request);
  const username = `e2e-${randomUUID()}`;
  const password = randomUUID() + 'Aa1!';
  const created = await request.post('/api/v1/users', {
    headers: { Authorization: `Bearer ${admin}` },
    data: { username, displayName: username, password, requirePasswordChange: force },
  });
  expect(created.status()).toBe(201);
  return { admin, id: ((await created.json()) as { id: string }).id, username, password };
}

test('first-login password change gates workspace pages and expires all old sessions', async ({
  page,
  request,
}) => {
  const user = await account(request, true);
  const oldToken = await token(request, user.username, user.password);
  const next = randomUUID() + 'Bb2!';
  await signIn(page, user.username, user.password);
  await expect(page.getByRole('heading', { name: '账号安全', exact: true })).toBeVisible();
  await page.goto('/assets');
  await expect(page.getByRole('heading', { name: '账号安全', exact: true })).toBeVisible();
  await expect(page.getByRole('button', { name: '保存个人资料', exact: true })).toBeDisabled();
  await page.getByLabel('当前密码', { exact: true }).fill(user.password);
  await page.getByLabel('新密码', { exact: true }).fill(next);
  await page.getByLabel('确认新密码', { exact: true }).fill(next);
  await page.getByRole('button', { name: '修改密码并重新登录', exact: true }).click();
  await expect(page.getByRole('heading', { name: '登录数据工作空间', exact: true })).toBeVisible();
  expect(
    (
      await request.get('/api/v1/auth/me', { headers: { Authorization: `Bearer ${oldToken}` } })
    ).status(),
  ).toBe(401);
  await signIn(page, user.username, next);
  await expect(page.getByRole('heading', { name: '工作台', exact: true })).toBeVisible();
});

test('administrator disables and reenables accounts without reviving old tokens', async ({
  page,
  request,
}) => {
  const user = await account(request, false);
  const oldToken = await token(request, user.username, user.password);
  await signIn(page, adminName, adminPassword!);
  await navigate(page, '账号管理');
  const search = page.getByRole('searchbox', { name: '搜索账号', exact: true });
  await search.fill(user.username);
  await search.press('Enter');
  const row = page.getByRole('row').filter({ hasText: user.username });
  await row.getByRole('button', { name: '管理', exact: true }).click();
  let modal = page.getByRole('dialog', { name: `管理账号 · ${user.username}`, exact: true });
  await modal.getByLabel('启用账号', { exact: true }).uncheck();
  await modal.getByRole('button', { name: '保存账号设置', exact: true }).click();
  await expect(modal).not.toBeVisible();
  await expect(row.getByText('停用', { exact: true })).toBeVisible();
  expect(
    (
      await request.get('/api/v1/auth/me', { headers: { Authorization: `Bearer ${oldToken}` } })
    ).status(),
  ).toBe(401);
  await row.getByRole('button', { name: '管理', exact: true }).click();
  modal = page.getByRole('dialog', { name: `管理账号 · ${user.username}`, exact: true });
  await modal.getByLabel('启用账号', { exact: true }).check();
  await modal.getByRole('button', { name: '保存账号设置', exact: true }).click();
  await expect(modal).not.toBeVisible();
  await expect(row.getByText('启用', { exact: true })).toBeVisible();
  expect(
    (
      await request.get('/api/v1/auth/me', { headers: { Authorization: `Bearer ${oldToken}` } })
    ).status(),
  ).toBe(401);
  await page.getByRole('tab', { name: '平台级审计', exact: true }).click();
  await expect(
    page.getByRole('cell', { name: '更新账号状态或平台角色并撤销登录会话', exact: true }).first(),
  ).toBeVisible();
});
