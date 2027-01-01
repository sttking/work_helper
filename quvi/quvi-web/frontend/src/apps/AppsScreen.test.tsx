import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { AppsScreen } from './AppsScreen';
import type { AppFolder, ListedApp } from '../apps';
import { formatTimestamp, getTimePrefs } from '../time';
import { takeHandoff } from '../session/chat/drafts';

// invariant — the list screen asks the server for one page at a time, with the search, the order, the group, the folder and the
// page as query values, and never filters or cuts the list in the browser; it draws the group each app comes from and the
// counts the server gave and, for an app of the person's own, how widely it is read; pin, star and copy are writes the server takes
// — for anyone, with no Universe named — and every request is a GET except those writes (POST). The import button holds no import:
// it opens a conversation, puts the chosen file there through the app-file upload (not the attachment upload, which refuses
// a file over 500KB) and asks the agent to import it.
// Rule: QAP-C8, QAP-C18

const app = (id: string, over: Partial<ListedApp> = {}): ListedApp => ({
  id, name: id[0].toUpperCase() + id.slice(1), icon: 'file', rail: 'main', bundleHash: 'a'.repeat(64),
  group: 'mine', starred: false, pinned: false, folderId: null, ...over,
});
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
const COUNTS = { all: 5, mine: 2, shared: 1, product: 1, organization: 1, managed: 0, hidden: 0 };

let calls: { url: string; init?: RequestInit }[];
let pageItems: ListedApp[];
let folders: AppFolder[];
let total: number;
let counts: typeof COUNTS;
let whole: { own: number; managed: number; hidden: number; filedAside: string[] } | undefined;

const pageCalls = () => calls.filter((c) => c.url.startsWith('/api/apps?') || c.url === '/api/apps');
const lastPage = () => new URL(pageCalls().at(-1)!.url, 'http://x').searchParams;

beforeEach(() => {
  calls = [];
  pageItems = [app('ledger'), app('notes', { group: 'shared', madeBy: 'user1' }), app('admin', { group: 'product' })];
  folders = [];
  total = 5;
  counts = COUNTS;
  whole = undefined;
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  window.localStorage.clear();
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (!url.startsWith('/api/auth/')) calls.push({ url, init });
    if (url === '/api/apps' || url.startsWith('/api/apps?')) {
      const page = Number(new URL(url, 'http://x').searchParams.get('page') ?? '1');
      return json({ items: pageItems, total, page, size: 3, folders, counts, openable: 5, whole });
    }
    if (url === '/api/app-folders') {
      const body = JSON.parse(String(init?.body)) as { folders: AppFolder[] };
      folders = body.folders;
      return json({ folders });
    }
    if (url === '/api/app-hides' || url === '/api/app-hides/delete') return new Response(null, { status: 204 });
    if (url === '/api/app-pins' || url === '/api/app-pins/delete' || url.endsWith('/copy')) return json({}, 200);
    return json({});
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const noop = () => Promise.resolve(true);

test('it asks the server for one page, and tells the first group from the others', async () => {
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);

  expect(await screen.findByTestId('apps-row-ledger')).toBeTruthy();
  const first = new URL(calls[0].url, 'http://x');
  expect(first.pathname).toBe('/api/apps');
  expect(first.searchParams.has('universeId')).toBe(false);
  expect(first.searchParams.get('order')).toBe('name');
  expect(first.searchParams.get('page')).toBe('1');

  expect(screen.getByTestId('apps-group-of-ledger').textContent).toBe('Mine');
  expect(screen.getByTestId('apps-group-of-notes').textContent).toBe('Shared with me');
  expect(screen.getByTestId('apps-group-of-admin').textContent).toBe('Product');
  // the counts are the server's
  expect(screen.getByTestId('apps-group-mine').textContent).toContain('2');
  expect(screen.getByTestId('apps-group-all').textContent).toContain('5');
  // each app opens as from anywhere
  expect(within(screen.getByTestId('apps-row-ledger')).getByRole('link', { name: 'Ledger' }).getAttribute('href')).toBe('/app/ledger');
});

test('search, order, group and page are query values of the next request, and the rows are exactly what the server sent', async () => {
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');

  // the server answers the same rows whatever was asked: the browser neither narrows nor reorders them
  pageItems = [app('zeta'), app('alpha')];
  total = 2;
  fireEvent.change(screen.getByTestId('apps-search'), { target: { value: ' led ' } });
  await waitFor(() => expect(lastPage().get('q')).toBe('led'));
  expect(lastPage().get('page')).toBe('1');
  const names = await waitFor(() => {
    const rows = Array.from(document.querySelectorAll('[data-testid^="apps-row-"]')).map((r) => r.getAttribute('data-testid'));
    expect(rows).toEqual(['apps-row-zeta', 'apps-row-alpha']);
    return rows;
  });
  expect(names).toHaveLength(2);

  fireEvent.change(screen.getByTestId('apps-order'), { target: { value: 'opened' } });
  await waitFor(() => expect(lastPage().get('order')).toBe('opened'));
  expect(lastPage().get('q')).toBe('led');

  fireEvent.click(screen.getByTestId('apps-group-shared'));
  await waitFor(() => expect(lastPage().get('group')).toBe('shared'));
});

test('a search shows what each group holds under it, says how many it found below the table, and puts nothing before the search box', async () => {
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');
  const row = screen.getByTestId('apps-search').closest('.admin-filters')!;
  const before = row.children.length;
  expect(screen.queryByTestId('apps-total')).toBeNull();

  pageItems = [app('ledger')];
  total = 1;
  counts = { all: 1, mine: 1, shared: 0, product: 0, organization: 0, managed: 0, hidden: 0 };
  fireEvent.change(screen.getByTestId('apps-search'), { target: { value: 'led' } });

  expect((await screen.findByTestId('apps-total')).textContent).toBe('Apps matching “led”: 1');
  expect(screen.getByTestId('apps-group-mine').textContent).toBe('Mine1');
  expect(screen.getByTestId('apps-group-shared').textContent).toBe('Shared with me0');
  expect(screen.getByTestId('apps-group-shared').className).toContain('segmented__option--faint');
  expect((screen.getByTestId('apps-group-shared') as HTMLButtonElement).disabled).toBe(false);
  expect(row.children.length).toBe(before);
  expect(row.firstElementChild!.contains(screen.getByTestId('apps-search'))).toBe(true);
});

test('a search nothing matches says so in the table and keeps the search box — the start guide is only for a person with no app', async () => {
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');

  pageItems = [];
  total = 0;
  counts = { all: 0, mine: 0, shared: 0, product: 0, organization: 0, managed: 0, hidden: 0 };
  fireEvent.change(screen.getByTestId('apps-search'), { target: { value: 'zzz' } });

  expect(await screen.findByText('No app matches.')).toBeTruthy();
  expect(screen.getByTestId('apps-search')).toBeTruthy();
  expect(screen.queryByTestId('apps-empty')).toBeNull();
  expect(screen.queryByTestId('apps-total')).toBeNull();
});

test('the pages come one at a time, and a new search starts from the first page', async () => {
  total = 7;
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');

  fireEvent.click(screen.getByRole('button', { name: 'Next page' }));
  await waitFor(() => expect(lastPage().get('page')).toBe('2'));

  fireEvent.change(screen.getByTestId('apps-search'), { target: { value: 'n' } });
  await waitFor(() => expect(lastPage().get('q')).toBe('n'));
  expect(lastPage().get('page')).toBe('1');
});

test('pin, star and copy go to the server; the page is read again and the rail told', async () => {
  const onStar = vi.fn(() => Promise.resolve(true));
  const onChanged = vi.fn();
  render(<AppsScreen onStar={onStar} onChanged={onChanged} />);
  await screen.findByTestId('apps-row-ledger');

  fireEvent.click(screen.getByTestId('apps-pin-ledger'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/app-pins')).toBe(true));
  expect(JSON.parse(String(calls.find((c) => c.url === '/api/app-pins')!.init?.body))).toEqual({ appId: 'ledger' });
  await waitFor(() => expect(onChanged).toHaveBeenCalledTimes(1));

  pageItems = [app('ledger', { pinned: true }), app('notes'), app('admin')];
  fireEvent.click(screen.getByTestId('apps-star-notes'));
  await waitFor(() => expect(onStar).toHaveBeenCalledWith(true, 'notes'));

  const reads = pageCalls().length;
  await waitFor(() => expect(screen.getByTestId('apps-pin-ledger').getAttribute('aria-pressed')).toBe('true'));
  fireEvent.click(screen.getByTestId('apps-pin-ledger'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/app-pins/delete')).toBe(true));
  expect(JSON.parse(String(calls.find((c) => c.url === '/api/app-pins/delete')!.init?.body))).toEqual({ appId: 'ledger' });
  await waitFor(() => expect(pageCalls().length).toBeGreaterThan(reads));

  fireEvent.click(screen.getByTestId('apps-copy-notes'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/apps/notes/copy')).toBe(true));
  expect(calls.find((c) => c.url === '/api/apps/notes/copy')!.init?.method).toBe('POST');
});

test('a copy that is refused says why, in the person\'s language', async () => {
  const answer = vi.mocked(fetch).getMockImplementation()!;
  vi.mocked(fetch).mockImplementation(async (url, init) => (String(url).endsWith('/copy')
    ? json({ code: 'app.notFound', message: 'no such app or bundle' }, 404) : answer(url, init)));
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');

  fireEvent.click(screen.getByTestId('apps-copy-notes'));

  expect(await screen.findByText(/Could not copy\. The app was not found\./)).toBeTruthy();
});

test('every request is a GET except the writes, which are POST', async () => {
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');
  fireEvent.click(screen.getByTestId('apps-pin-ledger'));
  fireEvent.click(screen.getByTestId('apps-copy-admin'));
  await waitFor(() => expect(calls.some((c) => c.url.endsWith('/copy'))).toBe(true));

  const methods = new Set(calls.map((c) => (c.init?.method ?? 'GET').toUpperCase()));
  expect([...methods].every((m) => m === 'GET' || m === 'POST')).toBe(true);
  expect(calls.filter((c) => c.init?.method === 'POST').map((c) => c.url).sort()).toEqual(['/api/app-pins', '/api/apps/admin/copy']);
  expect(pageCalls().every((c) => (c.init?.method ?? 'GET') === 'GET')).toBe(true);
});

test('a folder is made, an app is put in it, and the whole slot is saved each time; the folders are never part of the app', async () => {
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');

  fireEvent.click(screen.getByTestId('apps-new-folder'));
  fireEvent.change(await screen.findByLabelText('Folder name'), { target: { value: 'Close' } });
  fireEvent.click(screen.getByTestId('apps-folder-save'));
  await waitFor(() => expect(folders).toHaveLength(1));
  expect(folders[0].name).toBe('Close');
  expect(folders[0].appIds).toEqual([]);
  const created = calls.find((c) => c.url === '/api/app-folders')!;
  expect(created.init?.method).toBe('POST');
  expect(JSON.parse(String(created.init?.body))).toEqual({ folders: [{ id: expect.any(String), name: 'Close', appIds: [] }] });

  // the row's grip lists the folders — the way to move without dragging
  const row = await waitFor(() => {
    const r = screen.getByTestId('apps-row-ledger');
    expect(r.querySelector('.list-folder__grip')).not.toBeNull();
    return r;
  });
  fireEvent.click(row.querySelector('.list-folder__grip')!);
  fireEvent.click(await screen.findByRole('menuitemradio', { name: 'Close' }));
  await waitFor(() => expect(folders[0].appIds).toEqual(['ledger']));
  expect(calls.filter((c) => c.url === '/api/app-folders')).toHaveLength(2);
});

test('whoever is signed in is offered pin, star and folders, and nothing the screen asks names a Universe', async () => {
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');

  expect(screen.getByTestId('apps-pin-ledger')).toBeTruthy();
  expect(screen.getByTestId('apps-star-ledger')).toBeTruthy();
  expect(screen.getByTestId('apps-new-folder')).toBeTruthy();
  fireEvent.click(screen.getByTestId('apps-pin-ledger'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/app-pins')).toBe(true));
  expect(calls.filter((c) => /universe/i.test(c.url) || /universe/i.test(String(c.init?.body ?? '')))).toEqual([]);
});

test("a person's own app says how widely it is read; one only they read, and the apps of others, say nothing", async () => {
  pageItems = [
    app('solo', { visibility: 'PERSONAL' }),
    app('crew', { visibility: 'GROUPS' }),
    app('all', { visibility: 'ALL' }),
    app('picked', { visibility: 'USERS' }),
    app('theirs', { group: 'shared', visibility: 'ALL', madeBy: 'user1' }),
  ];
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-solo');

  expect(screen.queryByTestId('apps-visibility-of-solo')).toBeNull();
  expect(screen.getByTestId('apps-visibility-of-crew').textContent).toBe('Groups');
  expect(screen.getByTestId('apps-visibility-of-all').textContent).toBe('Everyone');
  expect(screen.getByTestId('apps-visibility-of-picked').textContent).toBe('People I picked');
  expect(screen.queryByTestId('apps-visibility-of-theirs')).toBeNull();
});

test('what kind an app is, who reads it, who made it and when it changed and was opened stand in one line under its name, and only what there is to say', async () => {
  pageItems = [
    app('solo', { visibility: 'PERSONAL', changedAt: '2026-03-12T10:20:00Z', openedAt: '2026-03-14T09:05:00Z' }),
    app('crew', { visibility: 'GROUPS', changedAt: '2026-03-11T16:42:00Z' }),
    app('theirs', { group: 'shared', madeBy: 'user1' }),
    app('guide', { group: 'product' }),
  ];
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-solo');

  const about = (id: string) => document.getElementById(`apps-about-${id}`)?.textContent;
  const at = (iso: string) => formatTimestamp(Date.parse(iso), getTimePrefs());
  expect(about('solo')).toBe(`Mine · Changed ${at('2026-03-12T10:20:00Z')} · Opened ${at('2026-03-14T09:05:00Z')}`);
  expect(about('crew')).toBe(`Mine · Read by Groups · Changed ${at('2026-03-11T16:42:00Z')} · Not opened yet`);
  expect(about('theirs')).toBe('Shared with me · Made by user1 · Not opened yet');
  expect(about('guide')).toBe('Product · Not opened yet');
  expect(screen.getAllByRole('columnheader').map((h) => h.textContent)).toEqual(['App', 'Actions']);
});

test('a list of one group does not say that group again on every row', async () => {
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');
  expect(screen.getByTestId('apps-group-of-ledger')).toBeTruthy();

  pageItems = [app('ledger', { visibility: 'GROUPS' })];
  fireEvent.click(screen.getByTestId('apps-group-mine'));

  await waitFor(() => expect(document.getElementById('apps-about-ledger')?.textContent).toBe('Read by Groups · Not opened yet'));
});

test('with no app to open the screen says so and how to get one; a failed read says it failed', async () => {
  pageItems = [];
  total = 0;
  const none = { all: 0, mine: 0, shared: 0, product: 0, organization: 0, managed: 0, hidden: 0 };
  vi.stubGlobal('fetch', vi.fn(async () => json({ items: [], total: 0, page: 1, size: 20, folders: [], counts: none })));
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  expect((await screen.findByTestId('apps-empty')).textContent).toContain('You have no app to open yet');
  cleanup();

  vi.stubGlobal('fetch', vi.fn(async () => json({}, 500)));
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  expect(await screen.findByText(/Could not load the apps/)).toBeTruthy();
});

test('a JSON file chosen for import goes to a new conversation by the app-file upload and the agent is asked to import it', async () => {
  const fetchMock = vi.fn(async (url: string, _init?: RequestInit) => {
    if (url === '/api/sessions') return json({ id: 'conv-1' });
    if (url.startsWith('/api/sessions/conv-1/files/app?')) return json({ items: [{ name: 'outputs/old report.json', size: 700 * 1024 }] });
    if (url === '/api/apps' || url.startsWith('/api/apps?')) return json({ items: pageItems, total, page: 1, size: 3, folders, counts: COUNTS });
    return json({});
  });
  vi.stubGlobal('fetch', fetchMock);
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');

  const big = new File([new Uint8Array(700 * 1024)], 'old report.json', { type: 'application/json' });
  fireEvent.change(screen.getByTestId('apps-import-input'), { target: { files: [big] } });

  await waitFor(() => expect(window.location.pathname).toBe('/session/conv-1'));
  const upload = fetchMock.mock.calls.find(([u]) => String(u).startsWith('/api/sessions/conv-1/files/app?'))!;
  expect(upload[0]).toContain('name=old%20report.json');
  expect(upload[1]?.method).toBe('POST');
  expect(fetchMock.mock.calls.some(([u]) => String(u).includes('/files?'))).toBe(false);
  expect(takeHandoff('conv-1')?.firstMessage).toContain('outputs/old report.json');
});

test('a file that is not JSON is told so and nothing is made', async () => {
  const fetchMock = vi.fn(async (url: string) => (url === '/api/apps' || url.startsWith('/api/apps?')
    ? json({ items: pageItems, total, page: 1, size: 3, folders, counts: COUNTS }) : json({})));
  vi.stubGlobal('fetch', fetchMock);
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');

  fireEvent.change(screen.getByTestId('apps-import-input'), { target: { files: [new File(['x'], 'report.csv')] } });

  expect(await screen.findByText(/Choose a JSON file/)).toBeTruthy();
  expect(fetchMock.mock.calls.some(([u]) => String(u).startsWith('/api/sessions'))).toBe(false);
});

test('apps read only as an operator and hidden ones have a place to be asked for, which stands only when there are any', async () => {
  const { unmount } = render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');
  expect(screen.queryByTestId('apps-group-managed')).toBeNull();
  expect(screen.queryByTestId('apps-group-hidden')).toBeNull();
  unmount();

  whole = { own: 5, managed: 10, hidden: 1, filedAside: [] };
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-ledger');
  pageItems = [app('theirs', { group: 'managed', madeBy: 'user1' })];
  fireEvent.click(screen.getByTestId('apps-group-managed'));
  await screen.findByTestId('apps-row-theirs');
  expect(lastPage().get('group')).toBe('managed');
  expect(document.getElementById('apps-about-theirs')?.textContent).toBe('Made by user1 · Not opened yet');
  expect(screen.queryByTestId('apps-hide-theirs')).toBeNull();
});

test('only a shared app is hidden from the list, and a hidden one is shown again', async () => {
  pageItems = [app('ledger'), app('notes', { group: 'shared' }), app('old', { group: 'shared', hidden: true })];
  render(<AppsScreen onStar={noop} onChanged={() => undefined} />);
  await screen.findByTestId('apps-row-notes');

  expect(screen.queryByTestId('apps-hide-ledger')).toBeNull();
  expect(screen.getByTestId('apps-hide-notes').querySelector('svg')).toBeTruthy();
  fireEvent.click(screen.getByTestId('apps-hide-notes'));
  await waitFor(() => expect(calls.find((c) => c.url === '/api/app-hides')?.init).toMatchObject({ method: 'POST', body: '{"appId":"notes"}' }));
  fireEvent.click(screen.getByTestId('apps-hide-old'));
  await waitFor(() => expect(calls.find((c) => c.url === '/api/app-hides/delete')?.init).toMatchObject({ method: 'POST', body: '{"appId":"old"}' }));
});
