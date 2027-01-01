// invariant — a System Admin sees the orchestrator account pool on the screen: each account's sign-in, pause, limit and number
// of conversations, said as what the state means for them, with every state an account is in and when a full one comes back; a deployment without a container is told in words that the pool does not stand; an account is added by name
// with a token that is sent once and never shown again; pausing, resuming, removing (asked first) and moving conversations act on
// the named account and a refusal shows its reason.
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { ClaudeAccountsPanel } from './ClaudeAccountsPanel';

interface Call {
  url: string;
  method: string;
  body?: Record<string, unknown>;
}

let calls: Call[] = [];
let overview: Record<string, unknown>;
let refuse: string | null;

const account = (name: string, extra: Record<string, unknown> = {}) => ({
  name, signIn: 'TOKEN', paused: false, sessions: 0, configDir: `/pool/.claude-${name}`, ...extra,
});

let adapterModel = '';

beforeEach(() => {
  adapterModel = 'old-model';
  calls = [];
  refuse = null;
  overview = {
    pool: { active: true, source: 'pool', sandboxTier: 'container', rootSet: true },
    accounts: [account('a', { sessions: 2, sevenDayUtil: 99, sevenDayReset: '2026-12-25T00:00:00Z' }), account('b', { signIn: 'SIGNED_OUT' })],
  };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    const method = init.method ?? 'GET';
    const body = typeof init.body === 'string' ? JSON.parse(init.body) as Record<string, unknown> : undefined;
    calls.push({ url, method, body });
    const json = (b: unknown, status = 200) => new Response(JSON.stringify(b), { status });
    if (url === '/api/auth/token') return json({ accessToken: 'tok', expiresIn: 300 });
    if (refuse && method === 'POST') return json({ code: refuse }, 400);
    if (/^\/api\/admin\/(claude|codex)-accounts$/.test(url) && method === 'POST') {
      overview = { ...overview, accounts: [...(overview.accounts as unknown[]), account(String(body?.name))] };
      return json(overview);
    }
    if (url.startsWith('/api/admin/orchestrator-adapters')) {
      if (method === 'POST') adapterModel = url.endsWith('/delete') ? '' : String(body?.model);
      return json({ items: [{ id: 'claude', model: adapterModel }, { id: 'codex', model: null }] });
    }
    if (url.endsWith('/pause') || url.endsWith('/resume')) {
      const name = url.split('/').slice(-2)[0];
      overview = { ...overview, accounts: (overview.accounts as { name: string }[]).map((a) => (a.name === name ? { ...a, paused: url.endsWith('/pause') } : a)) };
      return json(overview);
    }
    if (url.endsWith('/delete')) {
      const name = url.split('/').slice(-2)[0];
      overview = { ...overview, accounts: (overview.accounts as { name: string }[]).filter((a) => a.name !== name) };
      return json(overview);
    }
    return json(overview);
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const posts = (path: string) => calls.filter((c) => c.url === path && c.method === 'POST');

test('lists each account with its sign-in and conversations, and is silent about the pool when it stands', async () => {
  render(<ClaudeAccountsPanel />);
  const rows = await screen.findAllByTestId('claude-account');
  expect(rows).toHaveLength(2);
  expect(within(rows[0]).getByTestId('claude-account-sessions').textContent).toBe('2 conversation(s)');
  expect(within(rows[0]).getByTestId('claude-account-signin').textContent).toBe('Long-lived token');
  expect(within(rows[1]).getByTestId('claude-account-standing').textContent).toBe('Sign-in needed');
  expect(rows[1].textContent).toContain('/pool/.claude-b');
  expect(screen.queryByTestId('claude-pool-off')).toBeNull();
});

test('says in words that the pool does not stand where there is no container', async () => {
  overview = { ...overview, pool: { active: false, source: 'single', sandboxTier: 'none', why: 'SANDBOX_NONE', rootSet: true } };
  render(<ClaudeAccountsPanel />);
  expect((await screen.findByTestId('claude-pool-off')).textContent).toMatch(/sandbox tier is none/);
});

test('adds an account by name with a token that goes once and is not on the screen afterwards', async () => {
  render(<ClaudeAccountsPanel />);
  fireEvent.click(await screen.findByTestId('claude-account-add'));
  fireEvent.change(await screen.findByTestId('claude-account-name'), { target: { value: 'team-c' } });
  fireEvent.change(screen.getByTestId('claude-account-token'), { target: { value: 'sk-secret' } });
  fireEvent.click(screen.getByTestId('claude-account-save'));
  await waitFor(() => expect(posts('/api/admin/claude-accounts')).toHaveLength(1));
  expect(posts('/api/admin/claude-accounts')[0].body).toEqual({ name: 'team-c', token: 'sk-secret' });
  await waitFor(() => expect(screen.getAllByTestId('claude-account')).toHaveLength(3));
  expect(document.body.textContent).not.toContain('sk-secret');
});

test('a refused add stays in the window and says why', async () => {
  refuse = 'claudeAccount.exists';
  render(<ClaudeAccountsPanel />);
  fireEvent.click(await screen.findByTestId('claude-account-add'));
  fireEvent.change(await screen.findByTestId('claude-account-name'), { target: { value: 'a' } });
  fireEvent.click(screen.getByTestId('claude-account-save'));
  await waitFor(() => expect(document.body.textContent).toContain('An account of that name exists.'));
  expect(screen.getByTestId('claude-account-name')).toBeTruthy();
});

test('pauses and resumes the named account', async () => {
  render(<ClaudeAccountsPanel />);
  const first = (await screen.findAllByTestId('claude-account'))[0];
  fireEvent.click(within(first).getByTestId('claude-account-pause'));
  await waitFor(() => expect(posts('/api/admin/claude-accounts/a/pause')).toHaveLength(1));
  fireEvent.click(await screen.findByTestId('claude-account-resume'));
  await waitFor(() => expect(posts('/api/admin/claude-accounts/a/resume')).toHaveLength(1));
});

test('the Codex pool is another list on its own path and its form takes no token', async () => {
  render(<ClaudeAccountsPanel />);
  await screen.findAllByTestId('claude-account');
  fireEvent.click(screen.getByTestId('accounts-kind-codex'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/admin/codex-accounts' && c.method === 'GET')).toBe(true));
  fireEvent.click(await screen.findByTestId('claude-account-add'));
  expect(await screen.findByTestId('codex-signin-hint')).toBeTruthy();
  expect(screen.queryByTestId('claude-account-token')).toBeNull();
  fireEvent.change(screen.getByTestId('claude-account-name'), { target: { value: 'cx' } });
  fireEvent.click(screen.getByTestId('claude-account-save'));
  await waitFor(() => expect(posts('/api/admin/codex-accounts')).toHaveLength(1));
  expect(posts('/api/admin/codex-accounts')[0].body).toEqual({ name: 'cx' });
});

test('shows the 7-day window of an account that was read and nothing for one that was not', async () => {
  render(<ClaudeAccountsPanel />);
  const rows = await screen.findAllByTestId('claude-account');
  expect(within(rows[0]).getByTestId('claude-account-usage').textContent).toBe('7-day usage 99%');
  expect(within(rows[1]).queryByTestId('claude-account-usage')).toBeNull();
});

const RESET = '2026-12-25T00:00:00Z';
const words = (row: HTMLElement) => within(row).getByTestId('claude-account-standing').textContent?.replace(/\u00a0/g, ' ');

test.each<[string, Record<string, unknown>, string, boolean]>([
  ['nobody on it', {}, 'Ready', false],
  ['conversations on it', { sessions: 3, sevenDayUtil: 97, sevenDayReset: RESET }, 'In use', false],
  ['nearly full', { sevenDayUtil: 98, sevenDayReset: RESET }, 'Nearly used up', true],
  ['full, not yet held out', { sevenDayUtil: 100, sevenDayReset: RESET }, '7-day usage used up', true],
  ['held out', { limitedUntil: RESET, sevenDayUtil: 100, sevenDayReset: RESET }, 'Out on a limit', true],
  ['paused and held out', { paused: true, limitedUntil: RESET }, 'Paused · Out on a limit', true],
  ['signed out and paused', { signIn: 'SIGNED_OUT', paused: true }, 'Sign-in needed · Paused', false],
])('an account with %s says every state it is in, the one that keeps it out longest first', async (_, extra, standing, returns) => {
  overview = { ...overview, accounts: [account('a', extra)] };
  render(<ClaudeAccountsPanel />);
  const row = await screen.findByTestId('claude-account');
  expect(words(row)).toBe(standing);
  expect(within(row).queryByTestId('claude-account-frees') !== null).toBe(returns);
});

test('a nearly full account is passed over only while another has room, and is not said to be where it is out anyway', async () => {
  overview = { ...overview, accounts: [account('a', { sevenDayUtil: 98 }), account('b', { sevenDayUtil: 98, paused: true }), account('c', { sevenDayUtil: 100 })] };
  render(<ClaudeAccountsPanel />);
  const rows = await screen.findAllByTestId('claude-account');
  expect(within(rows[0]).getByTestId('claude-account-passed-over').textContent).toBe('takes no new conversation while another account has room');
  expect(within(rows[1]).queryByTestId('claude-account-passed-over')).toBeNull();
  expect(within(rows[2]).queryByTestId('claude-account-passed-over')).toBeNull();
});

test('no account is said to be in use where the deployment does not use the pool', async () => {
  overview = { pool: { active: false, source: 'single', sandboxTier: 'container', why: 'SOURCE', rootSet: true }, accounts: [account('a', { sessions: 2 })] };
  render(<ClaudeAccountsPanel />);
  expect(words(await screen.findByTestId('claude-account'))).toBe('Not used by this deployment');
});

test('each pool carries its number of accounts, and one that cannot be read carries none', async () => {
  const answer = globalThis.fetch;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => (url === '/api/admin/codex-accounts'
    ? new Response('{}', { status: 500 }) : answer(url, init))));
  // A toast of a test before stands in the page, outside what cleanup takes down.
  const before = screen.queryAllByRole('alert');
  render(<ClaudeAccountsPanel />);
  await screen.findAllByTestId('claude-account');
  expect(screen.getByTestId('accounts-kind-claude').textContent).toBe('Claude Code2');
  expect(screen.getByTestId('accounts-kind-codex').textContent).toBe('Codex–');
  expect(screen.queryAllByRole('alert').filter((el) => !before.includes(el))).toEqual([]);
});

test('without a place for a new account the button is held and the screen says why', async () => {
  overview = { ...overview, pool: { active: true, source: 'pool', sandboxTier: 'container', rootSet: false } };
  render(<ClaudeAccountsPanel />);
  expect((await screen.findByTestId('claude-account-add') as HTMLButtonElement).disabled).toBe(true);
  expect(screen.getByTestId('claude-root-missing')).toBeTruthy();
});

test('saves the model the adapter opens with, and puts the product defaults back', async () => {
  render(<ClaudeAccountsPanel />);
  const field = await screen.findByTestId('adapter-model-input') as HTMLInputElement;
  expect(field.value).toBe('old-model');
  expect(screen.getByLabelText('The model Claude Code uses')).toBe(field);
  expect((screen.getByTestId('adapter-model-save') as HTMLButtonElement).disabled).toBe(true);
  fireEvent.change(field, { target: { value: 'new-model' } });
  fireEvent.click(screen.getByTestId('adapter-model-save'));
  await waitFor(() => expect(posts('/api/admin/orchestrator-adapters/claude').map((c) => c.body)).toEqual([{ model: 'new-model' }]));
  // The button takes no press until the save is answered.
  await waitFor(() => expect((screen.getByTestId('adapter-restore') as HTMLButtonElement).disabled).toBe(false));
  fireEvent.click(screen.getByTestId('adapter-restore'));
  await waitFor(() => expect((screen.getByTestId('adapter-model-input') as HTMLInputElement).value).toBe(''));
});

test('a list that cannot be read says so in reading words, and the other pool can still be picked', async () => {
  const answer = globalThis.fetch;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => (url === '/api/admin/claude-accounts'
    ? new Response('{}', { status: 500 }) : answer(url, init))));
  render(<ClaudeAccountsPanel />);
  const failed = await screen.findByRole('alert');
  expect(failed.textContent).not.toContain('save');
  fireEvent.click(screen.getByTestId('accounts-kind-codex'));
  expect(await screen.findAllByTestId('claude-account')).toHaveLength(2);
});

test.each([['a list', 200], ['a refusal', 500]])('%s that comes late does not land under the pool picked meanwhile', async (_, status) => {
  const answer = globalThis.fetch;
  let late: (r: Response) => void = () => undefined;
  vi.stubGlobal('fetch', vi.fn((url: string, init?: RequestInit) => {
    if (url === '/api/admin/claude-accounts') return new Promise<Response>((resolve) => { late = resolve; });
    if (url === '/api/admin/codex-accounts') return Promise.resolve(new Response(JSON.stringify({ ...overview, accounts: [account('of-codex')] })));
    return answer(url, init);
  }));
  render(<ClaudeAccountsPanel />);
  await waitFor(() => expect(globalThis.fetch).toHaveBeenCalledWith('/api/admin/claude-accounts', expect.anything()));
  fireEvent.click(screen.getByTestId('accounts-kind-codex'));
  await screen.findByText('of-codex');
  await act(async () => {
    late(new Response(JSON.stringify(overview), { status }));
    await new Promise((resolve) => { setTimeout(resolve, 20); });
  });
  expect(screen.getAllByTestId('claude-account')).toHaveLength(1);
  expect(screen.getByText('of-codex')).toBeTruthy();
  expect(screen.queryByText(/Try again in a moment/)).toBeNull();
});
