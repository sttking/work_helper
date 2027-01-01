// invariant - a page is loaded anew without a question only when nothing the person made is lost by it, and hands on what it can.
// Rule: QAP-C38
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

const confirm = vi.hoisted(() => vi.fn());
vi.mock('../components/ConfirmDialog', () => ({ confirmDialog: confirm }));

const KEY = 'quring.over-reload';
const opened = (type: string) => vi.spyOn(performance, 'getEntriesByType').mockReturnValue([{ type }] as unknown as PerformanceEntryList);
/** The page as it begins, with what the one before left in the tab. */
async function page(how = 'reload') {
  vi.resetModules();
  opened(how);
  return { ...await import('./reload'), ...await import('./overReload'), unsent: await import('../desktop/unsent') };
}
const left = () => JSON.parse(sessionStorage.getItem(KEY) ?? 'null') as { at: number; parts: Record<string, unknown> } | null;

beforeEach(() => { sessionStorage.clear(); confirm.mockResolvedValue(false); });
afterEach(() => { document.body.replaceChildren(); vi.restoreAllMocks(); confirm.mockReset(); });

it('hands over once, to the page the tab is reloaded into and to no other', async () => {
  (await page()).givesOver('drafts', () => ({ c1: '쓰던 글' }));
  window.dispatchEvent(new Event('pagehide'));
  expect(left()?.parts).toEqual({ drafts: { c1: '쓰던 글' } });
  const next = await page();
  expect(sessionStorage.getItem(KEY)).toBeNull();
  expect([next.handedOver('drafts'), next.handedOver('drafts')]).toEqual([{ c1: '쓰던 글' }, undefined]);

  next.givesOver('drafts', () => ({ c1: '다른 글' }));
  window.dispatchEvent(new Event('pagehide'));
  // The tab went to a page of its own, such as the sign-in: whoever comes next may be another person.
  expect((await page('navigate')).handedOver('drafts')).toBeUndefined();
  expect(sessionStorage.getItem(KEY)).toBeNull();
});

it('turns nothing on for a page that came late', async () => {
  sessionStorage.setItem(KEY, JSON.stringify({ at: Date.now() - 31_000, parts: { voice: { isOn: true } } }));
  expect((await page()).handedOver('voice', true)).toBeUndefined();
  sessionStorage.setItem(KEY, JSON.stringify({ at: Date.now(), parts: { voice: { isOn: true } } }));
  const soon = await page();
  vi.spyOn(Date, 'now').mockReturnValue(Date.now() + 31_000);
  expect(soon.handedOver('voice', true)).toBeUndefined();
});

it('goes without asking when all there is goes over, and asks for what does not', async () => {
  const { reload, unsent } = await page();
  const leaves = unsent.holdsUnsent(() => true, false, true);
  expect((await reload('page')).kind).toBe('ready');
  const loses = unsent.holdsUnsent(() => true);
  expect((await reload('page')).kind).toBe('asks');
  expect(confirm).toHaveBeenCalledOnce();
  loses();
  leaves();
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new DOMException('', 'QuotaExceededError'); });
  (await import('./overReload')).givesOver('drafts', () => ({ c1: '글' }));
  expect((await reload('page')).kind).toBe('asks');
});

it('asks before a drawing not saved in its file is lost, also when its tab is closed', async () => {
  const { reload, unsent } = await page();
  const { unsaved } = await import('../session/document/unsaved');
  unsaved.add('s/b.excalidraw');
  expect((await reload('page')).kind).toBe('asks');
  expect(confirm).toHaveBeenCalledOnce();
  // Another screen of this page loses nothing of it.
  expect(unsent.lostOnLeaving()).toBe(false);
  unsaved.clear();
  expect((await reload('page')).kind).toBe('ready');
});

it('does not go under a dialog, and says that an app or a Canvas is not there', async () => {
  const { reload } = await page();
  expect([(await reload('app')).kind, (await reload('canvas')).kind]).toEqual(['not-here', 'not-here']);
  document.body.innerHTML = '<div aria-modal="true"></div>';
  expect((await reload('page')).kind).toBe('held');
});

it('asks after all for what was made between the answer and the page going', async () => {
  const { reload, unsent } = await page();
  const did = await reload('page');
  if (did.kind !== 'ready') throw new Error(did.kind);
  unsent.holdsUnsent(() => true);
  did.go();
  await vi.waitFor(() => expect(confirm).toHaveBeenCalledOnce());
  // Nothing was handed over: the page stays.
  expect(left()).toBeNull();
});

it('fetches every file of its own again for a hard one, stands when the server gives no page, and knows the version it came to, whose server has the files of the one before no more', async () => {
  document.head.innerHTML = '<script type="module" src="/assets/index-1.js"></script>';
  const { reload } = await page();
  vi.spyOn(performance, 'getEntriesByType').mockReturnValue(['/assets/index-1.js', '/vendor/editor.js', '/vendor/gone.js', '/api/me', 'https://elsewhere.example/a.js'].map((name) => ({ name })) as unknown as PerformanceEntryList);
  const get = vi.fn(async (url: string, _how: RequestInit) => new Response('', { status: /gone|index-1/.test(url) ? 404 : 200, headers: { 'content-type': 'text/html' } }));
  vi.stubGlobal('fetch', get);
  expect((await reload('everything')).kind).toBe('ready');
  expect(get.mock.calls.map(([url, how]) => [new URL(url, 'http://localhost').pathname, how.cache])).toEqual([['/', 'reload'], ['/assets/index-1.js', 'reload'], ['/vendor/editor.js', 'reload'], ['/vendor/gone.js', 'reload']]);

  (await import('./overReload')).writeOver(true);
  document.head.innerHTML = '<script type="module" src="/assets/index-2.js"></script>';
  await page();
  expect((await import('./anew')).cameAnew).toEqual({ isNew: true, failed: 1 });

  get.mockRejectedValue(new TypeError('offline'));
  expect((await (await import('./reload')).reload('everything')).kind).toBe('no-server');
  vi.unstubAllGlobals();
  document.head.innerHTML = '';
});
