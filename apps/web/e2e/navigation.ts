import type { Page } from '@playwright/test';

export async function navigate(page: Page, name: string) {
  const menu = page.getByRole('button', { name: '展开导航菜单', exact: true });
  if (await menu.isVisible()) await menu.click();
  const nav = page.getByRole('navigation', { name: '主导航' });
  const link = nav.locator(`a[title="${name}"]`);
  if (!(await link.isVisible())) {
    const panel = await link.locator('..').getAttribute('id');
    await nav.locator(`button[aria-controls="${panel}"]`).click();
  }
  await link.click();
}
