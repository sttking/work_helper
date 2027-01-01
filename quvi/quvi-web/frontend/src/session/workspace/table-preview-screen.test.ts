// Purpose: invariant — the screen quvi-data carries for TablePreview (MCP Apps) reads a table's pages only by calling the tool again with
// the call's own arguments, sorts and reads on through that same call, drops a page that comes back after the person has moved on, shows
// nothing it was handed as markup, and calls nothing outside itself. The page is run as it ships, the host's messages sent to it.
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

// 저장소에서는 ../../quvi-data, 이미지의 js-test 스테이지에서는 /quvi-data — 계약 예제와 같은 자리 규칙이다.
const PAGE = readFileSync(resolve(process.cwd(), '../../quvi-data/src/main/resources/mcp/ui/table-preview.html'), 'utf8');
const SCRIPT = /<script>([\s\S]*)<\/script>/.exec(PAGE)![1];

const COLUMNS = [{ name: 'region', dataType: 'varchar', numeric: false }, { name: 'sales', dataType: 'int', numeric: true }];
const page = (rows: unknown[][], over: Record<string, unknown> = {}) => ({
  isError: false, content: [],
  structuredContent: { tableName: 'orders', columns: COLUMNS, rows, truncated: false, accessApplied: true, accessNotices: [], ...over },
});

let posted: any[];
let added: Array<[string, EventListener]>;

beforeEach(() => {
  document.body.innerHTML = '<div id="box" hidden></div>';
  document.documentElement.removeAttribute('data-theme');
  posted = [];
  added = [];
  vi.spyOn(window.parent, 'postMessage').mockImplementation(((message: unknown) => { posted.push(message); }) as never);
  const add = window.addEventListener.bind(window);
  vi.spyOn(window, 'addEventListener').mockImplementation(((type: string, listener: EventListener) => {
    added.push([type, listener]);
    add(type, listener);
  }) as never);
});
afterEach(() => {
  added.forEach(([type, listener]) => window.removeEventListener(type, listener));
  vi.restoreAllMocks();
});

const say = (data: unknown) => window.dispatchEvent(new MessageEvent('message', { data }));
const tick = () => new Promise((r) => setTimeout(r, 0));
const calls = () => posted.filter((m) => m.method === 'tools/call');

/** The page is up and has been told the call it draws. */
async function open(input: Record<string, unknown> = { table: 'Orders' }, context: Record<string, unknown> = { theme: 'light', lang: 'en' }) {
  new Function(SCRIPT)();
  say({ jsonrpc: '2.0', id: posted.find((m) => m.method === 'ui/initialize').id, result: { hostContext: context } });
  await tick();
  say({ jsonrpc: '2.0', method: 'ui/notifications/tool-input', params: { arguments: input } });
}
/** The host answers the page's n-th tool call. */
async function answer(n: number, result: unknown) {
  say({ jsonrpc: '2.0', id: calls()[n].id, result });
  await tick();
}

const box = () => document.getElementById('box')!;
const cells = () => [...box().querySelectorAll('tbody tr')].map((tr) => [...tr.children].map((c) => c.textContent));

test('it asks for the call’s own table, draws what comes back, and tells the host its size', async () => {
  await open({ table: 'Orders', filters: [{ column: 'region', values: ['East'] }] });
  expect(calls()).toHaveLength(1);
  expect(calls()[0].params).toEqual({ name: 'TablePreview', arguments: { table: 'Orders', limit: 300,
    filters: [{ column: 'region', values: ['East'] }] } });

  await answer(0, page([['East', 10], ['West', null]]));

  expect(cells()).toEqual([['East', '10'], ['West', 'NULL']]);
  expect(box().querySelector('td.num')!.textContent).toBe('10');
  expect(box().querySelector('td.null')!.textContent).toBe('NULL');
  expect(box().querySelector('.name')!.textContent).toBe('orders');
  expect(box().querySelector('.count')!.textContent).toBe('2 rows shown');
  expect(posted.some((m) => m.method === 'ui/notifications/size-changed')).toBe(true);
  expect(posted.some((m) => m.method === 'ui/notifications/initialized')).toBe(true);
});

test('a header click sorts ascending, then descending, then not at all — each time from the first page, keeping the filters', async () => {
  await open({ table: 'Orders', filters: [{ column: 'region', values: ['East'] }] });
  await answer(0, page([['East', 1]]));
  const head = () => box().querySelector('th')! as HTMLElement;

  head().click();
  expect(calls()[1].params.arguments).toEqual({ table: 'Orders', limit: 300, sort: { column: 'region', direction: 'asc' },
    filters: [{ column: 'region', values: ['East'] }] });
  await answer(1, page([['East', 1]]));
  expect(head().textContent).toContain('▲');

  head().click();
  expect(calls()[2].params.arguments.sort).toEqual({ column: 'region', direction: 'desc' });
  await answer(2, page([['East', 1]]));

  head().click();
  expect(calls()[3].params.arguments.sort).toBeUndefined();
});

test('a table with more rows reads on with an offset of what it already has, and appends', async () => {
  await open();
  await answer(0, page([['East', 1], ['West', 2]], { truncated: true }));
  expect(box().querySelector('.count')!.textContent).toContain('more rows follow');

  (box().querySelector('.more') as HTMLButtonElement).click();
  expect(calls()[1].params.arguments).toEqual({ table: 'Orders', limit: 300, offset: 2 });
  await answer(1, page([['North', 3]]));

  expect(cells()).toEqual([['East', '1'], ['West', '2'], ['North', '3']]);
  expect(box().querySelector('.more'), 'nothing more to read on').toBeNull();
});

test('a page that comes back after the person sorted again is dropped', async () => {
  await open();
  await answer(0, page([['East', 1]]));
  (box().querySelector('th') as HTMLElement).click();           // sort — call 1 is still out
  say({ jsonrpc: '2.0', id: calls()[1].id, result: page([['sorted', 1]]) });
  await tick();
  expect(cells()).toEqual([['sorted', '1']]);

  (box().querySelector('th') as HTMLElement).click();           // sort again — call 2 out, then an old answer arrives first
  const late = calls()[2];
  (box().querySelector('th') as HTMLElement).click();           // and again — call 3 supersedes call 2
  say({ jsonrpc: '2.0', id: late.id, result: page([['late', 9]]) });
  await tick();

  expect(cells().flat()).not.toContain('late');
});

test('a refusal is shown as the server wrote it, and nothing handed over is read as markup', async () => {
  await open();
  await answer(0, { isError: true, content: [{ type: 'text', text: 'Not allowed: <b>orders</b>' }] });
  expect(box().querySelector('.error')!.textContent).toBe('Not allowed: <b>orders</b>');
  expect(box().querySelector('b')).toBeNull();

  await open({ table: 'Orders' });
  await answer(1, page([['<img src=x onerror=alert(1)>', 1]], { accessNotices: ['<script>x()</script>'] }));
  expect(box().querySelector('img, script')).toBeNull();
  expect(box().textContent).toContain('<script>x()</script>');
});

test('a later host context redraws in its language', async () => {
  await open();
  await answer(0, page([['East', 1]]));
  expect(box().querySelector('.count')!.textContent).toBe('1 rows shown');

  say({ jsonrpc: '2.0', method: 'ui/notifications/host-context-changed', params: { lang: 'ko', theme: 'dark' } });

  expect(box().querySelector('.count')!.textContent).toBe('1행 표시');
  expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
});

test('the page calls nothing outside itself', () => {
  expect(PAGE).not.toMatch(/https?:\/\//i);
  expect(PAGE).not.toMatch(/\b(fetch|XMLHttpRequest|WebSocket|EventSource|sendBeacon)\b/);
});
