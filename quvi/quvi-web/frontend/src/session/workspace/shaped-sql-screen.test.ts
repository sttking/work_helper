// Purpose: invariant — the screen quvi-data carries for ShapedSql (MCP Apps) paints only the places the server wrapped for an Access Rule,
// never what a string value or an unruled table merely looks like, shows nothing it was handed as markup, and draws in the language and theme
// the host tells. The page is run as it ships: its own script in this document, the host's messages sent to it.
// Rule: CW-C16
// 같은 일을 하던 db-shaped-views.ts(순수 함수)와 ShapedSqlView.tsx 의 시험을 옮긴 것.
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

// 저장소에서는 ../../quvi-data, 이미지의 js-test 스테이지에서는 /quvi-data — 계약 예제와 같은 자리 규칙이다.
const PAGE = readFileSync(resolve(process.cwd(), '../../quvi-data/src/main/resources/mcp/ui/shaped-sql.html'), 'utf8');
const SCRIPT = /<script>([\s\S]*)<\/script>/.exec(PAGE)![1];

const SHAPED = "SELECT n FROM (SELECT * FROM assets WHERE (branch_cd IN ('B01'))) assets WHERE x = :ph";
const RULES = [{ table: 'assets', semanticTable: 'Assets', type: 'where', description: 'own branch only' }];

let posted: any[];
let added: Array<[string, EventListener]>;

beforeEach(() => {
  document.body.innerHTML = '<section id="box" hidden></section>';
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

function say(data: unknown) {
  window.dispatchEvent(new MessageEvent('message', { data }));
}

/** The host side: the page asks to initialize, the host answers with its context, the page says it is up, then the result comes. */
function open(result: unknown, context: Record<string, unknown> = { theme: 'light', lang: 'en' }) {
  new Function(SCRIPT)();
  const init = posted.find((m) => m.method === 'ui/initialize');
  say({ jsonrpc: '2.0', id: init.id, result: { hostContext: context } });
  return Promise.resolve().then(() => {
    say({ jsonrpc: '2.0', method: 'ui/notifications/tool-result', params: { content: [], structuredContent: result } });
  });
}

const box = () => document.getElementById('box')!;
const views = () => [...box().querySelectorAll('.view')].map((v) => v.textContent);

test('the page speaks MCP Apps: it asks to initialize, then says it is initialized', async () => {
  await open({ sql: SHAPED, accessApplied: true, placeholders: [], rules: RULES }, { theme: 'dark', lang: 'ko' });

  expect(posted[0]).toMatchObject({ jsonrpc: '2.0', method: 'ui/initialize', params: { protocolVersion: '2026-01-26' } });
  expect(posted.some((m) => m.method === 'ui/notifications/initialized')).toBe(true);
  expect(posted.some((m) => m.method === 'ui/notifications/size-changed')).toBe(true);
  expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
  expect(box().querySelector('.title')!.textContent).toContain('권한 적용본');
});

test('the statement is shown as received, with the wrapped place, its rule and the placeholders left unfilled', async () => {
  await open({ sql: SHAPED, accessApplied: true, placeholders: [':ph'], rules: RULES });

  expect(box().querySelector('.sql')!.textContent, 'the statement is exactly what the server sent').toBe(SHAPED);
  expect(views()).toEqual(["(SELECT * FROM assets WHERE (branch_cd IN ('B01')))"]);
  expect(box().querySelector('mark.row')!.textContent).toBe("WHERE (branch_cd IN ('B01'))");
  expect(box().querySelector('.rule')!.textContent).toContain('own branch only');
  expect(box().querySelector('.note')!.textContent).toContain(':ph');
  expect(box().querySelector('[contenteditable]'), 'read-only').toBeNull();
});

test('a statement no rule touched says so and has no rules column', async () => {
  await open({ sql: 'SELECT 1', accessApplied: false, placeholders: [], rules: [] });

  expect(box().querySelector('.rules')).toBeNull();
  expect(box().querySelector('.note')).toBeNull();
  expect(box().querySelector('.sum')!.textContent).toContain('No Access Rule applied');
});

test('a place with a column rule and a row rule is painted in both parts, and a table without rules is not painted', async () => {
  const sql = "SELECT a.n FROM (SELECT asset_code, cust_id FROM sales.assets WHERE (branch_cd IN ('B01'))) a "
    + "JOIN (SELECT * FROM orders WHERE (x = 1)) o ON o.id = a.cust_id";
  await open({ sql, accessApplied: true, placeholders: [], rules: [
    { table: 'assets', type: 'where', semanticTable: 'Assets' }, { table: 'assets', type: 'column', semanticTable: 'Assets' }] });

  expect(views()).toHaveLength(1);
  expect(box().querySelector('mark.col')!.textContent).toBe('asset_code, cust_id');
  expect(box().querySelector('mark.row')!.textContent).toBe("WHERE (branch_cd IN ('B01'))");
});

test('what only looks like a wrapped place — inside a string value, or a physical-address rule — is not painted', async () => {
  const sql = "SELECT 'FROM (SELECT x FROM assets)' s FROM (SELECT * FROM assets WHERE (b IN ('B(2', 'x)'))) a";
  await open({ sql, accessApplied: true, placeholders: [], rules: RULES });
  expect(views()).toEqual(["(SELECT * FROM assets WHERE (b IN ('B(2', 'x)')))"]);

  await open({ sql: 'SELECT * FROM (SELECT * FROM assets) a', accessApplied: true, placeholders: [], rules: [{ table: 'assets', type: 'relation' }] });
  expect(views()).toEqual([]);
});

test('nothing the server sent is read as markup', async () => {
  await open({ sql: '<img src=x onerror=alert(1)> SELECT 1', accessApplied: true, placeholders: ['<b>x</b>'],
    rules: [{ table: 't', semanticTable: '<i>T</i>', type: 'where', description: '<script>boom()</script>' }] });

  expect(box().querySelector('img')).toBeNull();
  expect(box().querySelector('b, i, script')).toBeNull();
  expect(box().textContent).toContain('<script>boom()</script>');
});

test('pointing at a place lights its rule and the other way round', async () => {
  await open({ sql: SHAPED, accessApplied: true, placeholders: [], rules: RULES });

  box().querySelector('.view')!.dispatchEvent(new MouseEvent('mouseenter'));
  expect(box().querySelector('.rule')!.classList.contains('hl')).toBe(true);
  box().querySelector('.view')!.dispatchEvent(new MouseEvent('mouseleave'));
  expect(box().querySelector('.rule')!.classList.contains('hl')).toBe(false);
  box().querySelector('.rule')!.dispatchEvent(new MouseEvent('mouseenter'));
  expect(box().querySelector('.view')!.classList.contains('hl')).toBe(true);
});

test('copy writes the statement exactly as received', async () => {
  const writeText = vi.fn(async () => {});
  Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true });
  await open({ sql: SHAPED, accessApplied: true, placeholders: [], rules: RULES });

  (box().querySelector('.actions button') as HTMLButtonElement).click();

  expect(writeText).toHaveBeenCalledWith(SHAPED);
});

test('a later host context redraws in its language', async () => {
  await open({ sql: SHAPED, accessApplied: true, placeholders: [], rules: RULES });
  expect(box().querySelector('.title')!.textContent).toContain('With access applied');

  say({ jsonrpc: '2.0', method: 'ui/notifications/host-context-changed', params: { lang: 'ko', theme: 'dark' } });

  expect(box().querySelector('.title')!.textContent).toContain('권한 적용본');
  expect(document.documentElement.getAttribute('data-theme')).toBe('dark');
});

test('the page calls nothing outside itself', () => {
  expect(PAGE).not.toMatch(/https?:\/\//i);
  expect(PAGE).not.toMatch(/\b(fetch|XMLHttpRequest|WebSocket|EventSource|sendBeacon)\b/);
});
