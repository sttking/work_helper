import { afterEach, expect, test, vi } from 'vitest';
import { fetchApp, fetchAppPage, fetchAppStar, fetchRail, fetchShareGroups, noteAppOpened, pinApp, saveAppFolders, starApp, unpinApp, unstarApp } from './apps';

// boundary — the console's calls to the server for apps: reads are GET with the page, search and order as query values; a missing
// app is null, not an error; the star is one app or none; a Group id goes and comes as the text the server wrote; the folder slot
// goes whole in one POST. Nothing the console sends or asks for an app names a Universe — an app has none.

const calls: { url: string; init?: RequestInit }[] = [];
const reply = (status: number, body: unknown) => {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (!url.startsWith('/api/auth/')) calls.push({ url, init });
    return new Response(body === null ? null : JSON.stringify(body), { status });
  }));
};
afterEach(() => {
  calls.length = 0;
  vi.unstubAllGlobals();
});

test('a page is asked for with its query values, a blank search left out', async () => {
  reply(200, { items: [], total: 0, page: 3, size: 20, folders: [], counts: { all: 0 } });
  const page = await fetchAppPage({ q: '  ', group: 'shared', folder: 'none', order: 'changed', page: 3 });

  const url = new URL(calls[0].url, 'http://x');
  expect(calls[0].init?.method).toBeUndefined();
  expect(Object.fromEntries(url.searchParams)).toEqual({ group: 'shared', folder: 'none', order: 'changed', page: '3' });
  expect(page.counts.mine).toBe(0);
});

test('an app the server has no answer for is null; any other failure throws', async () => {
  reply(404, {});
  expect(await fetchApp('gone')).toBeNull();
  expect(calls[0].url).toBe('/api/apps/gone');
  reply(500, {});
  await expect(fetchApp('x')).rejects.toThrow('HTTP 500');
});

test('an open sends an empty body, and the rail is asked for at its own address', async () => {
  reply(204, null);
  await noteAppOpened('ledger');
  reply(200, { items: [] });
  await fetchRail();

  expect(calls.map((c) => [c.url, c.init?.method, c.init?.body])).toEqual([
    ['/api/apps/ledger/opens', 'POST', '{}'],
    ['/api/apps/rail', undefined, undefined],
  ]);
});

test('the star is one app or none: the answer {appId} is that app and {} is none; starring sends the app alone', async () => {
  reply(200, { appId: 'notes' });
  expect(await fetchAppStar()).toBe('notes');
  reply(200, {});
  expect(await fetchAppStar()).toBeNull();
  reply(500, {});
  await expect(fetchAppStar()).rejects.toThrow('HTTP 500');

  reply(200, { appId: 'ledger' });
  await starApp('ledger');
  reply(204, null);
  await unstarApp();

  const writes = calls.filter((c) => c.init?.method === 'POST');
  expect(writes.map((c) => [c.url, c.init?.body])).toEqual([
    ['/api/app-stars', '{"appId":"ledger"}'],
    ['/api/app-stars/delete', '{}'],
  ]);
});

test('a pin and a folder slot name no Universe', async () => {
  reply(200, {});
  await pinApp('ledger');
  await unpinApp('ledger');
  await saveAppFolders([]);

  expect(calls.map((c) => [c.url, c.init?.body])).toEqual([
    ['/api/app-pins', '{"appId":"ledger"}'],
    ['/api/app-pins/delete', '{"appId":"ledger"}'],
    ['/api/app-folders', '{"folders":[]}'],
  ]);
});

test('the Groups to pick are read from their own address, each id kept as the text the server wrote', async () => {
  // 8123456789012345678 is past what a JS number holds exactly — the id must never go through one.
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (!url.startsWith('/api/auth/')) calls.push({ url });
    return new Response('{"items":[{"id":"8123456789012345678","name":"Sales"},{"name":"no id"}]}', { status: 200 });
  }));

  const groups = await fetchShareGroups();

  expect(calls[0].url).toBe('/api/apps/share-groups');
  expect(groups).toEqual([{ id: '8123456789012345678', name: 'Sales' }]);
});

test('the folder slot is sent whole by POST and what the server kept is returned', async () => {
  reply(200, { folders: [{ id: 'a', name: 'A', appIds: ['x'] }] });
  const kept = await saveAppFolders([{ id: 'a', name: 'A', appIds: ['x'] }]);

  expect(calls[0].url).toBe('/api/app-folders');
  expect(calls[0].init?.method).toBe('POST');
  expect(JSON.parse(String(calls[0].init?.body))).toEqual({ folders: [{ id: 'a', name: 'A', appIds: ['x'] }] });
  expect(kept).toHaveLength(1);
});
