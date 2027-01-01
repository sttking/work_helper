import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { setTimePrefs } from '../time';
import { addressOf, filtersOf, groupLines, stampParts } from './AuditLog';
import type { AuditLine } from './api';

// The behaviour is web_quvi's Audit Log (audit-log.js) — these are its node tests carried over to quring's lines.

const LINES: AuditLine[] = [
  { id: 'l5', at: Date.UTC(2026, 0, 2, 9, 5), by: 'user1', action: 'PRESET_CHANGED', kind: 'EDIT', target: 'preset:p-1:org', allowed: true, reason: 'update' },
  { id: 'l4', at: Date.UTC(2026, 0, 2, 9, 4), by: 'user2', action: 'LOGIN_REFUSED', kind: 'LOGIN', target: 'password', allowed: false, reason: 'auth.invalidCredentials' },
  { id: 'l3', at: Date.UTC(2026, 0, 2, 9, 3), by: 'user2', action: 'LOGIN_REFUSED', kind: 'LOGIN', target: 'password', allowed: false, reason: 'auth.invalidCredentials' },
  { id: 'l2', at: Date.UTC(2026, 0, 2, 9, 2), by: 'user1', action: 'CONFIRMATION_APPROVED', kind: 'WRITE', target: 'sql.execute', allowed: true, reason: 'OK', sessionId: 's-41', argBytes: 214, basis: 'person', limitVersion: 37, tokenId: 'jti-9', callId: 'call-9' },
  { id: 'l1', at: Date.UTC(2026, 0, 2, 9, 1), by: 'user1', action: 'APP_CHANGED', kind: 'EDIT', target: 'app:sales', allowed: true, reason: 'delete' },
];
const COUNTS = { changes: 5, all: 30, kinds: { EDIT: 2, ROLE: 0, WRITE: 1, LOGIN: 25, READ: 2, OTHER: 0 }, blocked: 2 };

let status = 200;
let counts: typeof COUNTS = COUNTS;
let hold: ((url: string) => Promise<void> | undefined) | null = null;
const calls: string[] = [];

function answer(url: string): unknown {
  if (url === '/health') return { status: 'UP' };
  if (url === '/api/sessions') return { items: [] };
  if (url.startsWith('/api/admin/audit-log/counts')) return counts;
  if (url.startsWith('/api/admin/audit-log')) {
    const actor = new URLSearchParams(url.split('?')[1]).get('actor');
    return { items: actor ? LINES.filter((l) => l.by === actor) : LINES, page: 0, size: 50, more: false };
  }
  return {};
}

const lineReads = () => calls.filter((u) => u.startsWith('/api/admin/audit-log?') && u.includes('page='));
const lastRead = () => new URLSearchParams(lineReads().pop()!.split('?')[1]);

beforeEach(() => {
  status = 200;
  counts = COUNTS;
  hold = null;
  calls.length = 0;
  window.history.replaceState(null, '', '/audit-log');
  setTimePrefs({ timeDisplay: 'absolute', clock: '24h', timeZone: 'UTC' });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    calls.push(url);
    await hold?.(url);
    const refused = url.startsWith('/api/admin/audit-log') && status !== 200;
    return new Response(JSON.stringify(refused ? { code: 'auth.forbidden', message: 'no' } : answer(url)),
      { status: refused ? status : 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  setTimePrefs({ timeDisplay: 'absolute', clock: '24h' });
});

test('with no filter in the address the screen opens on changes and blocked from 30 days back, and the address stays bare', async () => {
  render(<App />);
  expect(await screen.findByText('Preset changed')).toBeTruthy();

  const q = lastRead();
  expect(q.get('view')).toBe('changes');
  expect(q.get('to')).toBeNull();
  expect(Date.now() - Number(q.get('from'))).toBeGreaterThanOrEqual(29 * 86_400_000);
  expect(window.location.search).toMatch(/^\?from=\d{4}-\d{2}-\d{2}$/);
  expect(filtersOf('', new Date(2026, 0, 31))).toMatchObject({ from: '2026-01-02', to: '' });
  expect(filtersOf('?actor=user1')).toMatchObject({ from: '', to: '', actor: 'user1', view: 'changes', page: 0 });
});

// invariant — the same count is read in one place only, and the period boxes show their format while empty.
test('counts stand on the scope options only, and the period boxes say YYYY-MM-DD', async () => {
  render(<App />);
  await screen.findByText('Preset changed');
  const scope = screen.getByRole('group', { name: 'Scope' });
  expect(within(scope).getByText('5')).toBeTruthy();
  expect(within(scope).getByText('30')).toBeTruthy();
  expect(document.querySelector('.admin-filter-count')).toBeNull();
  expect(screen.getByLabelText('From').getAttribute('placeholder')).toBe('YYYY-MM-DD');
  expect(screen.getByLabelText('To').getAttribute('placeholder')).toBe('YYYY-MM-DD');
});

test('the blocked chip stands first, the quiet kinds are counted under the i and not as chips, and a chip filters', async () => {
  render(<App />);
  await screen.findByText('Preset changed');
  const chips = within(screen.getByRole('group', { name: 'By action' })).getAllByRole('button');
  expect(chips.map((b) => b.textContent)).toEqual(['blocked 2', 'Edit 2', 'Write 1']);
  const tip = document.getElementById(screen.getByRole('button', { name: 'Description' }).getAttribute('aria-describedby')!)!;
  expect(tip.textContent).toBe('Login · Logout 25 · Read 2 are under All');

  fireEvent.click(chips[0]);
  await waitFor(() => expect(lastRead().get('allowed')).toBe('false'));
  expect(window.location.search).toContain('allowed=false');
});

test('choosing a quiet kind goes to All with that kind', async () => {
  render(<App />);
  await screen.findByText('Preset changed');
  fireEvent.change(screen.getByLabelText('Action'), { target: { value: 'LOGIN' } });

  await waitFor(() => {
    const q = lastRead();
    expect(q.get('kind')).toBe('LOGIN');
    expect(q.get('view')).toBe('all');
  });
  expect(window.location.search).toContain('actionKind=LOGIN');
  expect(window.location.search).toContain('view=all');
});

test('a scope option is a link to the filtered address, and a plain click stays on the page', async () => {
  render(<App />);
  await screen.findByText('Preset changed');
  const all = within(screen.getByRole('group', { name: 'Scope' })).getByRole('link', { name: /All/ });
  expect(all.getAttribute('href')).toMatch(/^\/audit-log\?from=.*&view=all$/);

  const click = new MouseEvent('click', { bubbles: true, cancelable: true, button: 0 });
  act(() => { all.dispatchEvent(click); });
  expect(click.defaultPrevented).toBe(true);
  await waitFor(() => expect(lastRead().get('view')).toBe('all'));
});

test('a column head sorts on the server, from the first page, and the address carries it', async () => {
  counts = { ...COUNTS, changes: 400 };
  window.history.replaceState(null, '', '/audit-log?page=2');
  render(<App />);
  await screen.findByText('Preset changed');
  expect(lastRead().get('page')).toBe('2');

  fireEvent.click(screen.getByRole('button', { name: 'Actor' }));
  await waitFor(() => expect(lastRead().get('sort')).toBe('actor,asc'));
  expect(lastRead().get('page')).toBe('0');
  expect(window.location.search).toContain('sort=actor,asc');
  expect(screen.getByRole('columnheader', { name: 'Actor' }).getAttribute('aria-sort')).toBe('ascending');
  expect(filtersOf('?sort=reason,asc').sort).toEqual({ col: 'time', dir: 'desc' });
  expect(addressOf(filtersOf('?actor=user1&sort=time,desc'))).toBe('/audit-log?actor=user1');
});

// invariant — identical lines in a row fold into one with their count and first – last time; opening it shows each.
test('repeats fold into one row with a count, and opening the folded row shows each line as it is', async () => {
  render(<App />);
  await screen.findByText('Preset changed');
  expect(screen.getAllByText('Sign-in refused')).toHaveLength(1);
  const repeat = document.querySelector('td.audit-log__reason .audit-log__repeat')!;
  expect(repeat.textContent).toBe('×2');
  const folded = repeat.closest('tr')!;
  expect(folded.querySelector('.audit-log__time')!.textContent).toContain('09:03:00 – 09:04:00');

  fireEvent.click(folded);
  expect(screen.getAllByText('Sign-in refused')).toHaveLength(3);
  expect(document.querySelectorAll('tr[data-member]')).toHaveLength(2);

  const [a, b, c, d] = LINES;
  expect(groupLines([a, b, c, d]).map((g) => g.length)).toEqual([1, 2, 1]);
  expect(groupLines([b, a, c]).map((g) => g.length)).toEqual([1, 1, 1]);
  expect(groupLines([b, { ...c, action: 'LOGIN' }]).map((g) => g.length)).toEqual([1, 1]);
  expect(groupLines([b, { ...c, basis: 'limit' }]).map((g) => g.length)).toEqual([1, 1]);
});

test('an opened line shows its reason, where its request would be, and its codes and sizes — never a value', async () => {
  render(<App />);
  await screen.findByText('Preset changed');
  const row = screen.getByText('Write approved').closest('tr')!;

  fireEvent.click(within(row).getByRole('button', { name: 'Expand' }));

  const detail = row.nextElementSibling!;
  expect(detail.className).toBe('audit-log__detail');
  expect(within(detail as HTMLElement).getByText('s-41')).toBeTruthy();
  expect(within(detail as HTMLElement).getByText('214')).toBeTruthy();
  expect(within(detail as HTMLElement).getByText('The person decided')).toBeTruthy();
  expect(within(detail as HTMLElement).getByText('37')).toBeTruthy();
  // quvi-data 의 줄과 잇는 두 id — 그쪽 줄이 Token ID·요청 ID 로 든다.
  expect(within(detail as HTMLElement).getByText('jti-9')).toBeTruthy();
  expect(within(detail as HTMLElement).getByText('call-9')).toBeTruthy();
  expect(within(detail as HTMLElement).getByText(/never a tool's arguments/)).toBeTruthy();
  expect(within(row).getByRole('button', { name: 'Collapse' }).getAttribute('aria-expanded')).toBe('true');
});

// invariant — a browser translator leaves the product vocabulary of the table and of an opened line alone, and the prose open.
// Rule: UX-I17
test('the headings and labels that are product vocabulary are closed to a browser translator, and the prose is not', async () => {
  render(<App />);
  const row = (await screen.findByText('Write approved')).closest('tr')!;
  const open = (el: Element) => el.closest('[translate="no"]') === null;
  const heads = [...document.querySelectorAll('thead th')].filter((th) => th.textContent);
  expect(heads.filter((th) => !open(th)).map((th) => th.textContent)).toEqual(['Actor', 'Action', 'Target', 'Allowed', 'Reason']);

  fireEvent.click(within(row).getByRole('button', { name: 'Expand' }));
  const detail = row.nextElementSibling as HTMLElement;
  for (const name of ['Reason', 'Action', 'Target', 'Basis', 'Limit Version', 'Session']) expect(open(within(detail).getByText(name))).toBe(false);
  expect(open(within(detail).getByText('The person decided'))).toBe(true);
  expect(open(within(detail).getByText(/^A line keeps names/))).toBe(true);
});

test('a deletion reads as Delete, and a Target of a known kind is a kind chip and its name', async () => {
  render(<App />);
  await screen.findByText('Preset changed');
  const row = screen.getByText('App changed').closest('tr')!;
  expect(row.querySelector('td.audit-log__col-wide .pill')!.textContent).toBe('Delete');
  expect(row.querySelector('td.audit-log__col-wide .pill')!.className).toContain('pill--red');
  const target = row.querySelector('.audit-log__target')!;
  expect(target.getAttribute('title')).toBe('app:sales');
  expect(target.querySelector('.audit-log__target-kind')!.textContent).toBe('App');
  expect(target.textContent).toBe('Appsales');
});

// incident — at phone width the seven columns pushed allowed/blocked and the reason off the right edge (web_quvi UX-1126-23).
test('the time cell carries the action, verdict and reason for phone width, and the stylesheet folds the wide columns there', async () => {
  render(<App />);
  await screen.findByText('Preset changed');
  const meta = screen.getByText('Write approved').closest('tr')!.querySelector('.audit-log__time .audit-log__row-meta')!;
  expect(meta.querySelector('.pill')!.textContent).toBe('Write');
  expect(meta.querySelector('.status-badge')!.textContent).toBe('allowed');
  expect(meta.textContent).toContain('OK');
  const css = readFileSync(join(__dirname, 'audit.css'), 'utf8');
  expect(css).toMatch(/@media \(max-width: 767px\)[\s\S]*\.audit-log__col-wide \{\s*display: none;/);
});

// incident — a late answer to an earlier filter drew the old lines under the new address and filters (web_quvi #2758).
test('a late answer to an earlier filter does not draw over the current one', async () => {
  let release: () => void = () => {};
  hold = (url) => (url.startsWith('/api/admin/audit-log?') && url.includes('page=') && !url.includes('actor=') ? new Promise((r) => { release = r; }) : undefined);
  render(<App />);
  const actor = await screen.findByLabelText('Actor — user ID');
  fireEvent.change(actor, { target: { value: 'user2' } });
  fireEvent.keyDown(actor, { key: 'Enter' });
  expect(await screen.findByText('Sign-in refused')).toBeTruthy();

  hold = null;
  await act(async () => { release(); });
  expect(screen.queryByText('Preset changed')).toBeNull();
  expect(window.location.search).toContain('actor=user2');
});

// incident — an inverted period was read and showed 0 and "No records", as if the period were empty (web_quvi #8895).
test('an inverted period is refused on the screen, not read, and the counts are unknown rather than 0', async () => {
  window.history.replaceState(null, '', '/audit-log?from=2026-02-01&to=2026-01-01');
  render(<App />);
  expect(await screen.findByText('The period ends before it starts.')).toBeTruthy();
  expect(lineReads()).toHaveLength(0);
  expect(within(screen.getByRole('group', { name: 'Scope' })).getAllByText('–')).toHaveLength(2);
  expect(screen.queryByText('No records.')).toBeNull();
});

test('pages step back and forth with the place on the page, and an address past the last page reads the last', async () => {
  counts = { ...COUNTS, changes: 120 };
  window.history.replaceState(null, '', '/audit-log?page=9');
  render(<App />);
  await waitFor(() => expect(lastRead().get('page')).toBe('2'));
  expect(await screen.findByText('3 / 3')).toBeTruthy();
  expect((screen.getByRole('button', { name: 'Next page' }) as HTMLButtonElement).disabled).toBe(true);

  fireEvent.click(screen.getByRole('button', { name: 'Previous page' }));
  await waitFor(() => expect(lastRead().get('page')).toBe('1'));
});

test('times are written in the zone of the person\'s settings, to the second, and the filter row names that zone', async () => {
  setTimePrefs({ timeDisplay: 'absolute', clock: '24h', timeZone: 'Asia/Seoul' });
  render(<App />);
  await screen.findByText('Preset changed');
  expect(screen.getByText('Times in Asia/Seoul')).toBeTruthy();
  expect(screen.getByText('Preset changed').closest('tr')!.querySelector('.audit-log__time')!.textContent).toContain('18:05:00');

  const now = Date.UTC(2026, 0, 2, 12);
  const utc = { timeDisplay: 'absolute', clock: '24h', timeZone: 'UTC' } as const;
  expect(stampParts(Date.UTC(2026, 0, 2, 9, 5), utc, now).date).toBe('');
  expect(stampParts(Date.UTC(2026, 0, 1, 9, 5), utc, now).date).toBe('Jan 1');
  expect(stampParts(Date.UTC(2025, 11, 31, 9, 5), utc, now).date).toBe('Dec 31, 2025');
});

test('a person who may not read gets the reason, not an empty list', async () => {
  status = 403;
  render(<App />);

  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(screen.getAllByText(/needs System Admin, Access Admin, Auditor or Universe Admin/).length).toBeGreaterThan(0);
  expect(screen.queryByText('No records.')).toBeNull();
  expect(screen.queryByTestId('rail-audit-log')).toBeNull();
});

test('the rail shows the Audit Log to a person the server lets read it', async () => {
  window.history.replaceState(null, '', '/');
  render(<App />);
  expect((await screen.findByTestId('rail-audit-log')).getAttribute('href')).toBe('/audit-log');
});

test('a deployment that keeps the screen off has no rail row and no screen at the address, and the screen reads nothing', async () => {
  status = 404;
  render(<App />);

  expect(await screen.findByText('This deployment has no Audit Log screen.')).toBeTruthy();
  expect(screen.queryByRole('region', { name: 'Audit Log' })).toBeNull();
  expect(screen.queryByTestId('rail-audit-log')).toBeNull();
  // 제목은 Shell 이 화면이 바뀐 뒤 효과로 되돌린다 — 안내 문장이 선 것과 같은 순간이 아니다.
  await waitFor(() => expect(document.title).toBe('QUVI'));
  expect(lineReads()).toEqual([]);
  expect(calls.some((u) => u.startsWith('/api/admin/audit-log/counts'))).toBe(false);
});
