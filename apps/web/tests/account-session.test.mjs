import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import ts from 'typescript';

// Compile the real standalone API client; no browser or persistent service is started.
const source = fs.readFileSync(new URL('../src/services/api.ts', import.meta.url), 'utf8');
const javascript = ts.transpileModule(source, {
  compilerOptions: { target: ts.ScriptTarget.ES2022, module: ts.ModuleKind.ESNext },
}).outputText;
const { api, ApiError, downloadCsv, downloadManagedResult, TOKEN_KEY } = await import(
  `data:text/javascript;base64,${Buffer.from(javascript).toString('base64')}`
);
const original = {
  fetch: globalThis.fetch,
  sessionStorage: globalThis.sessionStorage,
  window: globalThis.window,
};
test.after(() => {
  for (const [key, value] of Object.entries(original)) {
    if (value === undefined) delete globalThis[key];
    else globalThis[key] = value;
  }
});
function session() {
  const storage = new Map([[TOKEN_KEY, 'token-A']]);
  const events = [];
  globalThis.sessionStorage = {
    getItem: (key) => storage.get(key) ?? null,
    setItem: (key, value) => storage.set(key, value),
  };
  globalThis.window = { dispatchEvent: (event) => events.push(event.type) };
  return { storage, events };
}
test('revoked current login triggers account cache invalidation', async () => {
  const { events } = session();
  globalThis.fetch = async (_, options) => {
    assert.equal(options.headers.get('Authorization'), 'Bearer token-A');
    assert.equal(options.credentials, 'omit');
    return new Response(JSON.stringify({ message: 'expired' }), { status: 401 });
  };
  await assert.rejects(
    () => api('/auth/me'),
    (e) => e instanceof ApiError && e.status === 401,
  );
  assert.deepEqual(events, ['catalogx:unauthorized']);
});
test('late unauthorized responses cannot log out a newly signed-in account', async () => {
  const { storage, events } = session();
  globalThis.fetch = async () => {
    storage.set(TOKEN_KEY, 'token-B');
    return new Response('{}', { status: 401 });
  };
  await assert.rejects(
    () => api('/auth/me'),
    (e) => e instanceof ApiError && e.status === 0,
  );
  assert.deepEqual(events, []);
  assert.equal(storage.get(TOKEN_KEY), 'token-B');
});
test('late successful private responses cannot populate the next account cache', async () => {
  const { storage, events } = session();
  globalThis.fetch = async () => ({
    ok: true,
    status: 200,
    headers: new Headers(),
    json: async () => {
      storage.set(TOKEN_KEY, 'token-B');
      return { private: 'account-A-only' };
    },
  });
  await assert.rejects(
    () => api('/analyses/saved', { workspace: 'space-A' }),
    (e) => e instanceof ApiError && e.status === 0,
  );
  assert.deepEqual(events, []);
});

for (const [download, path] of [
  [downloadCsv, '/api/v1/queries/run-1/export'],
  [downloadManagedResult, '/api/v1/execution/runs/run-1/download'],
]) {
  test(`${download.name} ignores a 401 body completed after an account switch`, async () => {
    const { storage, events } = session();
    globalThis.fetch = async (url, options) => {
      assert.equal(url, path);
      assert.equal(options.headers.get('Authorization'), 'Bearer token-A');
      assert.equal(options.headers.get('X-Workspace-Id'), 'space-A');
      assert.equal(options.credentials, 'omit');
      return {
        ok: false,
        status: 401,
        json: async () => {
          storage.set(TOKEN_KEY, 'token-B');
          return { message: 'expired' };
        },
      };
    };
    await assert.rejects(
      () => download('run-1', 'space-A'),
      (error) => error instanceof ApiError && error.status === 0,
    );
    assert.deepEqual(events, []);
    assert.equal(storage.get(TOKEN_KEY), 'token-B');
  });

  test(`${download.name} invalidates the current account on a 401`, async () => {
    const { events } = session();
    globalThis.fetch = async () => new Response('{"message":"expired"}', { status: 401 });
    await assert.rejects(
      () => download('run-1', 'space-A'),
      (error) => error instanceof ApiError && error.status === 401 && error.message === 'expired',
    );
    assert.deepEqual(events, ['catalogx:unauthorized']);
  });
}

test('unreadable download errors keep the fallback message and request ID', async () => {
  const { events } = session();
  globalThis.fetch = async () =>
    new Response('not JSON', { status: 503, headers: { 'X-Request-ID': 'req-1' } });
  await assert.rejects(
    () => downloadManagedResult('run-1', 'space-A'),
    (error) =>
      error instanceof ApiError &&
      error.status === 503 &&
      error.message === '下载未完成' &&
      error.requestId === 'req-1',
  );
  assert.deepEqual(events, []);
});

test('download data from a previous account is discarded before opening a file', async () => {
  const { storage, events } = session();
  globalThis.fetch = async () => ({
    ok: true,
    blob: async () => {
      storage.set(TOKEN_KEY, 'token-B');
      return new Blob(['result from account A']);
    },
  });
  await assert.rejects(
    () => downloadManagedResult('run-1', 'space-A'),
    (error) => error instanceof ApiError && error.status === 0,
  );
  assert.deepEqual(events, []);
  assert.equal(storage.get(TOKEN_KEY), 'token-B');
});

test('supported browsers stream verified CSV to a file and commit only a complete response', async () => {
  session();
  const calls = [];
  globalThis.window.showSaveFilePicker = async (options) => {
    calls.push(options.suggestedName);
    return {
      createWritable: async () => ({
        write: async (bytes) => calls.push(Buffer.from(bytes).toString()),
        close: async () => calls.push('saved'),
        abort: async () => calls.push('aborted'),
      }),
    };
  };
  globalThis.fetch = async () => new Response('abc', { headers: { 'Content-Length': '3' } });
  await downloadManagedResult('run-1', 'space-A');
  assert.deepEqual(calls, ['catalogx-run-1.csv', 'abc', 'saved']);
  calls.length = 0;
  globalThis.fetch = async () => new Response('abc', { headers: { 'Content-Length': '4' } });
  await assert.rejects(() => downloadManagedResult('run-1', 'space-A'), ApiError);
  assert.deepEqual(calls, ['catalogx-run-1.csv', 'abc', 'aborted']);
});

test('a session change aborts a partially written CSV', async () => {
  const { storage } = session();
  const calls = [];
  globalThis.window.showSaveFilePicker = async () => ({
    createWritable: async () => ({
      write: async () => {
        calls.push('write');
        storage.set(TOKEN_KEY, 'token-B');
      },
      close: async () => calls.push('saved'),
      abort: async () => calls.push('aborted'),
    }),
  });
  globalThis.fetch = async () => new Response('abc', { headers: { 'Content-Length': '3' } });
  await assert.rejects(() => downloadManagedResult('run-1', 'space-A'), ApiError);
  assert.deepEqual(calls, ['write', 'aborted']);
});
