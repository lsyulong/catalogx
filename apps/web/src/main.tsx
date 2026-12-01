import React from 'react';
import ReactDOM from 'react-dom/client';
import { App as AntApp, ConfigProvider, Empty } from 'antd';
import zhCN from 'antd/locale/zh_CN';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { createBrowserRouter, RouterProvider } from 'react-router-dom';
import { AuthProvider } from './app/auth';
import { Layout, RouteError } from './app/Layout';
import LoginPage from './features/login/LoginPage';
import { ApiError } from './services/api';
import { catalogTheme } from './features/branding/theme';
import './styles/global.css';

const client = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 10_000,
      retry: (count, error) => count < 1 && (!(error instanceof ApiError) || error.status >= 500),
    },
  },
});
const router = createBrowserRouter([
  { path: '/login', Component: LoginPage, errorElement: <RouteError /> },
  {
    path: '/',
    Component: Layout,
    errorElement: <RouteError />,
    children: [
      {
        path: 'workspaces',
        lazy: async () => ({
          Component: (await import('./features/workspaces/WorkspacesPage')).default,
        }),
      },
      {
        path: 'account',
        lazy: async () => ({ Component: (await import('./features/access/AccountPage')).default }),
      },
      {
        path: 'catalog',
        lazy: async () => ({ Component: (await import('./features/catalog/CatalogPage')).default }),
      },
      {
        path: 'governance',
        lazy: async () => ({ Component: (await import('./features/catalog/CatalogPage')).default }),
      },
      {
        path: 'operations',
        lazy: async () => ({
          Component: (await import('./features/operations/OperationsPage')).default,
        }),
      },
      {
        path: 'sync',
        lazy: async () => ({ Component: (await import('./features/sync/SyncPage')).default }),
      },
      {
        path: 'discovery',
        lazy: async () => ({
          Component: (await import('./features/discovery/DiscoveryPage')).default,
        }),
      },
      {
        path: 'analyses',
        lazy: async () => ({ Component: (await import('./features/sql/TeamAnalyses')).default }),
      },
      {
        path: 'semantic',
        lazy: async () => ({
          Component: (await import('./features/semantic/SemanticPage')).default,
        }),
      },
      {
        path: 'sql',
        lazy: async () => ({ Component: (await import('./features/sql/SqlPage')).default }),
      },
      {
        index: true,
        lazy: async () => ({
          Component: (await import('./features/workbench/WorkbenchPage')).default,
        }),
      },
      {
        path: 'assets',
        lazy: async () => ({ Component: (await import('./features/assets/AssetsPage')).default }),
      },
      {
        path: 'members',
        lazy: async () => ({ Component: (await import('./features/access/MembersPage')).default }),
      },
      {
        path: 'audit',
        lazy: async () => ({ Component: (await import('./features/audit/AuditPage')).default }),
      },
      {
        path: 'services',
        lazy: async () => ({
          Component: (await import('./features/services/ServicesPage')).default,
        }),
      },
      {
        path: 'users',
        lazy: async () => ({ Component: (await import('./features/access/UsersPage')).default }),
      },
      { path: '*', Component: RouteError },
    ],
  },
]);
ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <ConfigProvider
      locale={zhCN}
      renderEmpty={() => <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无数据" />}
      theme={catalogTheme}
    >
      <AntApp>
        <QueryClientProvider client={client}>
          <AuthProvider>
            <RouterProvider router={router} />
          </AuthProvider>
        </QueryClientProvider>
      </AntApp>
    </ConfigProvider>
  </React.StrictMode>,
);
