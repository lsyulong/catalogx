import { createContext, useCallback, useContext, useEffect, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { api, TOKEN_KEY, WORKSPACE_KEY, completeOidcLogin } from '../services/api';
import type { LoginResponse, Session, Workspace } from '../services/types';

interface AuthState {
  session?: Session;
  workspace?: Workspace;
  loading: boolean;
  error: Error | null;
  login: (username: string, password: string) => Promise<void>;
  logout: () => Promise<void>;
  completeSso: () => Promise<void>;
  chooseWorkspace: (id: string) => void;
  refreshSession: () => Promise<void>;
  authenticated: boolean;
  clearSession: () => void;
}
const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const client = useQueryClient();
  const [authenticated, setAuthenticated] = useState(() =>
    Boolean(sessionStorage.getItem(TOKEN_KEY)),
  );
  const [workspaceId, setWorkspaceId] = useState(() => sessionStorage.getItem(WORKSPACE_KEY) ?? '');
  const query = useQuery({
    queryKey: ['session'],
    queryFn: ({ signal }) => api<Session>('/auth/me', { signal }),
    enabled: authenticated,
    staleTime: 15_000,
    retry: false,
  });
  const clear = useCallback(() => {
    sessionStorage.removeItem(TOKEN_KEY);
    sessionStorage.removeItem(WORKSPACE_KEY);
    for (const key of Object.keys(sessionStorage))
      if (key.startsWith('catalogx.drafts.')) sessionStorage.removeItem(key);
    setAuthenticated(false);
    setWorkspaceId('');
    client.clear();
  }, [client]);
  useEffect(() => {
    window.addEventListener('catalogx:unauthorized', clear);
    return () => window.removeEventListener('catalogx:unauthorized', clear);
  }, [clear]);
  const workspace =
    query.data?.workspaces.find((w) => w.id === workspaceId) ??
    query.data?.workspaces.find((w) => w.slug === 'default') ??
    query.data?.workspaces[0];
  useEffect(() => {
    if (workspace && workspace.id !== workspaceId) {
      sessionStorage.setItem(WORKSPACE_KEY, workspace.id);
      setWorkspaceId(workspace.id);
    }
  }, [workspace, workspaceId]);
  const state = useMemo<AuthState>(
    () => ({
      session: authenticated ? query.data : undefined,
      workspace,
      authenticated,
      clearSession: clear,
      loading: authenticated && query.isPending,
      error: query.error,
      async login(username, password) {
        const result = await api<LoginResponse>('/auth/login', {
          method: 'POST',
          body: { username, password },
        });
        client.clear();
        sessionStorage.setItem(TOKEN_KEY, result.token);
        client.setQueryData(['session'], result.session);
        setAuthenticated(true);
      },
      async completeSso() {
        const result = await completeOidcLogin();
        client.clear();
        for (const key of Object.keys(sessionStorage))
          if (key.startsWith('catalogx.drafts.')) sessionStorage.removeItem(key);
        sessionStorage.removeItem(WORKSPACE_KEY);
        setWorkspaceId('');
        sessionStorage.setItem(TOKEN_KEY, result.token);
        client.setQueryData(['session'], result.session);
        setAuthenticated(true);
      },
      async logout() {
        try {
          await api('/auth/logout', { method: 'POST' });
        } finally {
          clear();
        }
      },
      chooseWorkspace(id) {
        if (!client.getQueryData<Session>(['session'])?.workspaces.some((w) => w.id === id)) return;
        sessionStorage.setItem(WORKSPACE_KEY, id);
        setWorkspaceId(id);
      },
      async refreshSession() {
        await client.invalidateQueries({ queryKey: ['session'] });
      },
    }),
    [authenticated, query.data, query.error, query.isPending, workspace, client, clear],
  );
  return <AuthContext.Provider value={state}>{children}</AuthContext.Provider>;
}
export function useAuth() {
  const value = useContext(AuthContext);
  if (!value) throw new Error('AuthProvider is missing');
  return value;
}
