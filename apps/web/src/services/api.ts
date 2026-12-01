import type { LoginResponse } from './types';
export const TOKEN_KEY = 'catalogx.session.token';
export const WORKSPACE_KEY = 'catalogx.workspace';
function requireSameSession(token: string | null) {
  if (token !== sessionStorage.getItem(TOKEN_KEY))
    throw new ApiError(0, '账号会话已变化，请重新操作');
}
function responseError(
  response: Response,
  token: string | null,
  payload: unknown,
  fallback: string,
) {
  if (response.status === 401 && token) window.dispatchEvent(new Event('catalogx:unauthorized'));
  const message =
    typeof payload === 'object' &&
    payload !== null &&
    'message' in payload &&
    typeof payload.message === 'string'
      ? payload.message
      : fallback;
  return new ApiError(response.status, message, response.headers.get('X-Request-ID') ?? undefined);
}

async function saveDownload(response: Response, token: string | null, filename: string) {
  const blob = await response.blob();
  requireSameSession(token);
  requireCompleteDownload(response, blob.size);
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}

function requireCompleteDownload(response: Response, size: number) {
  const expected =
    response.headers.get('X-Result-Bytes') ??
    (response.headers.has('Content-Encoding') ? null : response.headers.get('Content-Length'));
  if (expected !== null && size !== Number(expected))
    throw new ApiError(0, '下载未完整，请重新操作');
}

type CsvFilePicker = (options: { suggestedName: string }) => Promise<FileSystemFileHandle>;

async function pickCsvFile(filename: string) {
  const picker = (window as Window & { showSaveFilePicker?: CsvFilePicker }).showSaveFilePicker;
  if (!picker) return undefined;
  try {
    return await picker.call(window, { suggestedName: filename });
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') return null;
    if (error instanceof DOMException && error.name === 'SecurityError') return undefined;
    throw error;
  }
}

async function writeCsvFile(
  response: Response,
  token: string | null,
  file: FileSystemFileHandle,
  fallback: string,
) {
  if (!response.body) throw new ApiError(0, fallback);
  const reader = response.body.getReader();
  let size = 0;
  let output: FileSystemWritableFileStream | undefined;
  try {
    output = await file.createWritable();
    for (;;) {
      const { value, done } = await reader.read();
      requireSameSession(token);
      if (done) break;
      await output.write(value);
      size += value.byteLength;
    }
    requireCompleteDownload(response, size);
    requireSameSession(token);
    await output.close();
  } catch (error) {
    await Promise.allSettled([reader.cancel(), output?.abort()]);
    throw error;
  } finally {
    reader.releaseLock();
  }
}

async function downloadResult(
  path: string,
  id: string,
  workspace: string,
  fallback: string,
  streamed = false,
) {
  const token = sessionStorage.getItem(TOKEN_KEY);
  const filename = `catalogx-${id}.csv`;
  const file = streamed ? await pickCsvFile(filename) : undefined;
  if (file === null) return;
  requireSameSession(token);
  const headers = new Headers({ 'X-Workspace-Id': workspace });
  if (token) headers.set('Authorization', `Bearer ${token}`);
  const response = await fetch(path, { headers, credentials: 'omit' });
  requireSameSession(token);
  if (!response.ok) {
    const payload: unknown = await response.json().catch(() => null);
    requireSameSession(token);
    throw responseError(response, token, payload, fallback);
  }
  if (file) await writeCsvFile(response, token, file, fallback);
  else await saveDownload(response, token, filename);
}

export function downloadCsv(id: string, workspace: string): Promise<void> {
  return downloadResult(
    `/api/v1/queries/${encodeURIComponent(id)}/export`,
    id,
    workspace,
    '导出未完成',
  );
}

export function downloadManagedResult(id: string, workspace: string): Promise<void> {
  return downloadResult(
    `/api/v1/execution/runs/${encodeURIComponent(id)}/download`,
    id,
    workspace,
    '下载未完成',
    true,
  );
}

export async function completeOidcLogin(): Promise<LoginResponse> {
  const token = sessionStorage.getItem(TOKEN_KEY);
  const response = await fetch('/api/v1/auth/oidc/session', {
    method: 'POST',
    credentials: 'same-origin',
    headers: { 'Content-Type': 'application/json', Accept: 'application/json' },
    body: '{}',
  });
  requireSameSession(token);
  const payload = (await response.json()) as LoginResponse & { message?: string };
  requireSameSession(token);
  if (!response.ok)
    throw new ApiError(response.status, payload.message ?? '企业登录未完成，请重新发起登录');
  return payload;
}

export async function downloadDiagnostics(): Promise<void> {
  const token = sessionStorage.getItem(TOKEN_KEY);
  const headers = new Headers();
  if (token) headers.set('Authorization', `Bearer ${token}`);
  const response = await fetch('/api/v1/operations/diagnostics', { headers, credentials: 'omit' });
  requireSameSession(token);
  if (!response.ok) throw new ApiError(response.status, '诊断包暂不可用');
  await saveDownload(response, token, 'catalogx-diagnostics.zip');
}

export class ApiError extends Error {
  constructor(
    public readonly status: number,
    message: string,
    public readonly requestId?: string,
  ) {
    super(message);
  }
}
interface Options {
  method?: string;
  body?: unknown;
  workspace?: string;
  signal?: AbortSignal;
}

export async function api<T>(path: string, options: Options = {}): Promise<T> {
  const headers = new Headers({ Accept: 'application/json' });
  const token = sessionStorage.getItem(TOKEN_KEY);
  if (token) headers.set('Authorization', `Bearer ${token}`);
  if (options.workspace) headers.set('X-Workspace-Id', options.workspace);
  if (options.body !== undefined) headers.set('Content-Type', 'application/json');
  let response: Response;
  try {
    response = await fetch(`/api/v1${path}`, {
      method: options.method ?? 'GET',
      headers,
      signal: options.signal,
      body: options.body === undefined ? undefined : JSON.stringify(options.body),
      credentials: 'omit',
    });
  } catch (error) {
    if (error instanceof Error && error.name === 'AbortError') throw error;
    throw new ApiError(0, '无法连接平台服务，请检查网络后重试');
  }
  requireSameSession(token);
  const payload: unknown = await response.json().catch(() => null);
  requireSameSession(token);
  if (!response.ok) throw responseError(response, token, payload, '请求未完成，请稍后重试');
  return payload as T;
}
