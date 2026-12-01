import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { App, ConfigProvider } from 'antd';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { WorkspaceSearch } from '../../src/features/navigation/WorkspaceSearch';

const mocks = vi.hoisted(() => ({ api: vi.fn(), workspace: { id: 'w1', name: '分析空间' } }));
vi.mock('../../src/app/auth', () => ({ useAuth: () => ({ workspace: mocks.workspace }) }));
vi.mock('../../src/services/api', () => ({ api: mocks.api }));
const clients: QueryClient[] = [];
function mount() {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } });
  clients.push(client);
  return render(
    <QueryClientProvider client={client}>
      <ConfigProvider>
        <App>
          <MemoryRouter>
            <WorkspaceSearch />
            <Routes>
              <Route path="/" element={<span>工作台内容</span>} />
              <Route path="/assets" element={<span>资产目录内容</span>} />
            </Routes>
          </MemoryRouter>
        </App>
      </ConfigProvider>
    </QueryClientProvider>,
  );
}
beforeEach(() => {
  mocks.workspace = { id: 'w1', name: '分析空间' };
  mocks.api.mockReset().mockResolvedValue({
    items: [{ id: 'a1', name: '订单表', qualifiedName: 'sales.orders', kind: 'TABLE' }],
    total: 1,
  });
});
afterEach(() => {
  clients.splice(0).forEach((client) => client.clear());
});

describe('workspace asset search', () => {
  it('queries only when opened and always sends the active workspace', async () => {
    mount();
    expect(mocks.api).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: '搜索当前工作空间资产' }));
    expect(await screen.findByRole('link', { name: /订单表/ })).toBeTruthy();
    expect(mocks.api.mock.calls[0][1].workspace).toBe('w1');
    fireEvent.change(screen.getByRole('searchbox', { name: '全局资产搜索' }), {
      target: { value: 'customer' },
    });
    await waitFor(() =>
      expect(mocks.api.mock.calls.some(([path]) => String(path).includes('search=customer'))).toBe(
        true,
      ),
    );
    expect(mocks.api.mock.calls.every(([, options]) => options.workspace === 'w1')).toBe(true);
  });
  it('navigates to the selected asset without duplicating an asset mutation', async () => {
    mount();
    fireEvent.click(screen.getByRole('button', { name: '搜索当前工作空间资产' }));
    const result = await screen.findByRole('link', { name: /订单表/ });
    expect(result.getAttribute('href')).toBe('/assets?search=sales.orders');
    fireEvent.click(result);
    expect(await screen.findByText('资产目录内容')).toBeTruthy();
    expect(mocks.api.mock.calls.every(([, options]) => !options.method)).toBe(true);
  });
  it('uses a different cache scope for a different workspace', async () => {
    mocks.workspace = { id: 'w2', name: '客户空间' };
    mount();
    fireEvent.keyDown(window, { key: 'k', ctrlKey: true });
    expect(await screen.findByRole('link', { name: /订单表/ })).toBeTruthy();
    expect(mocks.api.mock.calls[0][1].workspace).toBe('w2');
    expect([...clients[0].getQueryCache().getAll()][0].queryKey).toEqual([
      'assets',
      'w2',
      '',
      1,
      8,
    ]);
  });
});
