import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { App } from '../App';
import { needStrip } from '../desktop/nativeView';
import { isScreenPath } from '../shell/router';
import type { BoxesView, CustomerServer, ServersView } from './api';
import { ServersScreen } from './ServersScreen';

// q-play's web/src/servers/Servers.test.tsx · CustomerUsers.test.tsx · FleetTools.test.tsx, ported to what quring's 서버 holds:
// the list, the work space region, a customer domain's people, kept accounts, host key pins and always-ask patterns, and the
// internal boxes' switches and patterns.

const MANAGER = 'dm@example.com';

function view(over: Partial<ServersView> = {}): ServersView {
  return {
    reachAvailable: true,
    generatedAt: '2026-12-21T00:00:00Z',
    canManageDomains: false,
    canManageBoxes: false,
    rows: [
      { host: 'box-1', kind: 'internal', route: 'vpn', tier: 1, customer: null },
      {
        host: 'acme', kind: 'customer', route: 'customer_vpn', tier: null,
        customer: {
          name: 'acme', auth: 'key', targetHost: '192.0.2.50', targetDir: '/srv/acme', jumpHost: null, agentAllowed: true,
          users: { always: [{ userId: MANAGER, name: 'Dana' }], added: [{ userId: 'user1@example.com', name: 'User One', gone: false },
            { userId: 'gone@example.com', name: null, gone: true }], canEdit: false },
          hasAccount: false, account: null, agentAccount: null, hostKeyPinned: false, alwaysAsk: [],
        },
      },
    ],
    candidates: [],
    readOnlyCommands: ['ls', 'cat', 'grep'],
    ...over,
  };
}

function boxes(over: Partial<BoxesView> = {}): BoxesView {
  return {
    canManage: false, available: true, mine: true,
    boxes: [
      { host: 'box-1', tier: 1, account: 'me', usable: true, why: null, enabled: true, alwaysAsk: [] },
      { host: 'box-2', tier: 2, account: null, usable: false, why: 'no-account', enabled: true, alwaysAsk: [] },
    ],
    people: [],
    ...over,
  };
}

let servers: ServersView | number = view();
let boxAnswer: BoxesView | number = boxes();
let writes: { url: string; body: unknown }[] = [];
let writeAnswer: (url: string) => Response = () => new Response('{}', { status: 200 });

beforeEach(() => {
  document.documentElement.lang = 'ko';
  servers = view();
  boxAnswer = boxes();
  writes = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (init?.method === 'POST') {
      writes.push({ url, body: JSON.parse(String(init.body)) });
      return writeAnswer(url);
    }
    if (url === '/api/servers') return typeof servers === 'number' ? new Response('{}', { status: servers }) : Response.json(servers);
    if (url === '/api/servers/boxes') return typeof boxAnswer === 'number' ? new Response('{}', { status: boxAnswer }) : Response.json(boxAnswer);
    if (url === '/api/servers/presence') return Response.json({ shown: true });
    if (url === '/health') return Response.json({ status: 'UP' });
    if (url === '/api/apps') return Response.json({ items: [] });
    if (url === '/api/apps/host') return Response.json({ origin: '' });
    if (url.startsWith('/api/sessions')) return Response.json({ items: [] });
    return new Response('{}', { status: 200 });
  }));
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  delete (window as { quringNative?: unknown }).quringNative;
  document.documentElement.removeAttribute('data-theme');
});

function space() {
  const calls = { show: [] as unknown[], hide: 0, open: [] as string[], style: [] as { scheme: string; tokens: Record<string, string> }[] };
  (window as { quringNative?: unknown }).quringNative = {
    platform: 'desktop', version: '1.0.0',
    serverSpace: {
      show: (r: unknown) => calls.show.push(r),
      hide: () => { calls.hide++; },
      open: (h: string) => calls.open.push(h),
      style: (s: { scheme: string; tokens: Record<string, string> }) => calls.style.push(s),
    },
  };
  return calls;
}

describe('서버 list', () => {
  test('is one list of internal and customer servers, each with its kind, route and tier, and a customer row its target', async () => {
    render(<ServersScreen />);
    const rows = await screen.findByTestId('servers-rows');
    const box = within(rows).getByText('box-1').closest('tr')!;
    expect(within(box).getByText('사내')).toBeTruthy();
    expect(within(box).getByText('VPN')).toBeTruthy();
    expect(within(box).getByText('Tier 1')).toBeTruthy();
    const acme = within(rows).getByText('acme').closest('tr')!;
    expect(within(acme).getByText('고객사')).toBeTruthy();
    expect(within(acme).getByText('고객사 VPN')).toBeTruthy();
    expect(within(acme).getByText('192.0.2.50')).toBeTruthy();
    expect(within(acme).getByText('/srv/acme')).toBeTruthy();
    expect(within(acme).getByText('대화 에이전트 허용')).toBeTruthy();
  });

  test('says the reach file could not be read when the server cannot read it now', async () => {
    servers = view({ reachAvailable: false, rows: [] });
    render(<ServersScreen />);
    expect(await screen.findByText('누가 어느 서버에 닿는지 적힌 파일을 지금 읽지 못했어요')).toBeTruthy();
    expect(screen.queryByText('볼 수 있는 서버가 없어요')).toBeNull();
  });

  test('tells someone who sees no server that there is none they can see', async () => {
    servers = view({ rows: [] });
    boxAnswer = boxes({ boxes: [] });
    render(<ServersScreen />);
    expect(await screen.findByText('볼 수 있는 서버가 없어요')).toBeTruthy();
    expect(screen.queryByTestId('servers-boxes')).toBeNull();
  });

  test('a failed read says so where the list would be', async () => {
    servers = 500;
    render(<ServersScreen />);
    expect((await screen.findByRole('alert')).textContent).toContain('서버 목록을 불러오지 못했어요');
  });
});

describe('in a plain browser', () => {
  test('opens on the list, says terminals and files open in the desktop app, and the work space region says the app is needed', async () => {
    render(<ServersScreen />);
    expect(await screen.findByTestId('servers-rows')).toBeTruthy();
    const hint = screen.getAllByText(/터미널과 파일은 데스크톱 앱에서 열려요/).find((el) => el.tagName === 'P')!;
    expect(hint.querySelector('a')!.getAttribute('href')).toBe('/native');
    expect(screen.queryByRole('button', { name: /작업 공간에서 열기/ })).toBeNull();
    fireEvent.click(screen.getByTestId('servers-tab-workspace'));
    expect(screen.getByText('작업 공간은 데스크톱 앱에서 열려요')).toBeTruthy();
    expect(screen.getByText('데스크톱 앱 받기').closest('a')!.getAttribute('href')).toBe('/native');
  });
});

describe('서버\'s work space in the desktop app', () => {
  test('opens on the work space: leaves the room for the app\'s page and tells it where, and takes it down on leaving', () => {
    const calls = space();
    render(<ServersScreen />);
    expect(screen.getByTestId('servers-workspace')).toBeTruthy();
    expect(calls.show).toHaveLength(1);
    expect(calls.show[0]).toEqual(expect.objectContaining({ x: expect.any(Number), y: expect.any(Number) }));
    fireEvent.click(screen.getByTestId('servers-tab-list'));
    expect(calls.hide).toBe(1);
  });

  test('is taken down while a dialog covers it, and comes back when that closes', async () => {
    const calls = space();
    render(<ServersScreen />);
    const dialog = document.createElement('div');
    dialog.setAttribute('aria-modal', 'true');
    await act(async () => {
      document.body.appendChild(dialog);
      await new Promise((r) => requestAnimationFrame(() => r(null)));
    });
    expect(calls.hide).toBe(1);
    await act(async () => {
      dialog.remove();
      await new Promise((r) => requestAnimationFrame(() => r(null)));
    });
    expect(calls.show).toHaveLength(2);
  });

  test('leaves the bottom to the voice\'s panel, and gives way to notices that do not fit in the head row, without being taken down', async () => {
    const calls = space();
    render(<ServersScreen />);
    const whole = calls.show.at(-1) as { y: number; height: number };
    act(() => needStrip(204));
    expect(calls.show.at(-1)).toMatchObject({ y: whole.y, height: whole.height - 204 });
    act(() => needStrip(0));
    expect(calls.show.at(-1)).toEqual(whole);
    const frame = () => new Promise((r) => requestAnimationFrame(() => r(null)));
    const notices = document.createElement('div');
    notices.className = 'toast-container';
    notices.getBoundingClientRect = () => ({ height: whole.y + 150, bottom: whole.y + 150 }) as DOMRect;
    await act(async () => { document.body.appendChild(notices); await frame(); });
    expect(calls.show.at(-1)).toMatchObject({ y: whole.y + 158, height: whole.height - 158 });
    await act(async () => { notices.remove(); await frame(); });
    expect(calls.show.at(-1)).toEqual(whole);
    expect(calls.hide).toBe(0);
  });

  test('hands the space the console\'s theme — scheme and colour tokens — and again when it changes', async () => {
    document.documentElement.dataset.theme = 'light';
    const calls = space();
    render(<ServersScreen />);
    expect(calls.style[0].scheme).toBe('light');
    await act(async () => {
      document.documentElement.dataset.theme = 'dark';
      await Promise.resolve();
    });
    expect(calls.style.at(-1)!.scheme).toBe('dark');
  });

  test('the list keeps only the customer rows, and [열기] brings that host\'s tab forward in the space by its name only', async () => {
    const calls = space();
    render(<ServersScreen />);
    fireEvent.click(screen.getByTestId('servers-tab-list'));
    const rows = await screen.findByTestId('servers-rows');
    expect(within(rows).queryByText('box-1')).toBeNull();
    fireEvent.click(within(rows).getByRole('button', { name: 'acme 작업 공간에서 열기' }));
    expect(calls.open).toEqual(['acme']);
    expect(screen.getByTestId('servers-workspace')).toBeTruthy();
  });
});

describe('쓸 수 있는 사람', () => {
  test('is shown to everyone with the domain\'s settings as text: domain managers always, the added people, who can no longer sign in', async () => {
    render(<ServersScreen />);
    fireEvent.click(await screen.findByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    const dialog = await screen.findByTestId('servers-domain');
    expect(within(dialog).getByText('/srv/acme')).toBeTruthy();
    expect(within(dialog).queryByRole('textbox')).toBeNull();
    const users = within(dialog).getByTestId('servers-users');
    expect(within(users).getByText('Dana')).toBeTruthy();
    expect(within(users).getByText('도메인 관리자 · 항상')).toBeTruthy();
    expect(within(users).getByText('User One')).toBeTruthy();
    expect(within(users).getByText('로그인할 수 없는 계정 — 쓸 수 없어요')).toBeTruthy();
    expect(within(users).queryByRole('button', { name: /빼기/ })).toBeNull();
    expect(within(users).queryByRole('combobox')).toBeNull();
  });

  test('a domain manager adds from the accounts not on the list and removes; the list follows the server\'s answer', async () => {
    const base = view();
    servers = view({
      canManageDomains: true,
      candidates: [{ userId: MANAGER, name: 'Dana' }, { userId: 'user1@example.com', name: 'User One' }, { userId: 'user2@example.com', name: 'User Two' }],
      rows: base.rows.map((r) => (r.customer ? { ...r, customer: { ...r.customer, users: { ...r.customer.users, canEdit: true } } } : r)),
    });
    writeAnswer = (url) => Response.json({
      ok: true,
      users: url.endsWith('/delete')
        ? { always: [{ userId: MANAGER, name: 'Dana' }], added: [], canEdit: true }
        : { always: [{ userId: MANAGER, name: 'Dana' }], added: [{ userId: 'user2@example.com', name: 'User Two', gone: false }], canEdit: true },
    });
    render(<ServersScreen />);
    fireEvent.click(await screen.findByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    const users = await screen.findByTestId('servers-users');
    const select = within(users).getByRole('combobox') as HTMLSelectElement;
    expect([...select.options].map((o) => o.value)).toEqual(['', 'user2@example.com']);
    fireEvent.change(select, { target: { value: 'user2@example.com' } });
    fireEvent.click(within(users).getByRole('button', { name: '추가' }));
    await waitFor(() => expect(within(users).getByText('User Two')).toBeTruthy());
    expect(writes[0]).toEqual({ url: '/api/servers/domains/acme/users', body: { userId: 'user2@example.com' } });

    fireEvent.click(within(users).getByRole('button', { name: 'user2@example.com 빼기' }));
    await waitFor(() => expect(within(users).queryByText('User Two')).toBeNull());
    expect(writes[1].url).toBe('/api/servers/domains/acme/users/user2%40example.com/delete');
  });

  test('words a refusal and keeps the list as it was', async () => {
    const base = view();
    servers = view({
      canManageDomains: true, candidates: [{ userId: 'user2@example.com', name: null }],
      rows: base.rows.map((r) => (r.customer ? { ...r, customer: { ...r.customer, users: { ...r.customer.users, canEdit: true } } } : r)),
    });
    writeAnswer = () => Response.json({ ok: false, reason: 'not-found' }, { status: 400 });
    render(<ServersScreen />);
    fireEvent.click(await screen.findByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    const users = await screen.findByTestId('servers-users');
    fireEvent.change(within(users).getByRole('combobox'), { target: { value: 'user2@example.com' } });
    fireEvent.click(within(users).getByRole('button', { name: '추가' }));
    expect(await screen.findByText('찾을 수 없어요 · 새로 고쳐 주세요')).toBeTruthy();
    expect(within(users).getByText('User One')).toBeTruthy();
  });
});

describe('사내 서버 · 에이전트', () => {
  test('shows each box\'s tier, my account, whether it can be given to the agent and why not — read only to anyone else', async () => {
    render(<ServersScreen />);
    const table = await screen.findByTestId('servers-boxes');
    const one = within(table).getByText('box-1').closest('tr')!;
    expect(within(one).getByText('me')).toBeTruthy();
    expect(within(one).getByText('줄 수 있어요')).toBeTruthy();
    expect(within(one).getByText('켬')).toBeTruthy();
    const two = within(table).getByText('box-2').closest('tr')!;
    expect(within(two).getByText('내 계정이 없어요')).toBeTruthy();
    expect(within(table).queryByRole('switch')).toBeNull();
    expect(screen.queryByTestId('servers-people')).toBeNull();
  });

  test('says my switch is off when a box manager turned it off', async () => {
    boxAnswer = boxes({ mine: false, boxes: [{ host: 'box-1', tier: 1, account: 'me', usable: false, why: 'person-off', enabled: true, alwaysAsk: [] }] });
    render(<ServersScreen />);
    expect(await screen.findByText(/박스 관리자가 내 스위치를 껐어요/)).toBeTruthy();
    expect(screen.getByText('내 스위치가 꺼져 있어요')).toBeTruthy();
  });

  test('a box manager flips a box\'s switch and a person\'s, with the table the server answers — never their own', async () => {
    boxAnswer = boxes({
      canManage: true,
      people: [
        { userId: 'bm@example.com', name: 'Boxer', enabled: true, updatedBy: null, updatedAt: null },
        { userId: 'user1@example.com', name: 'User One', enabled: true, updatedBy: null, updatedAt: null },
      ],
    });
    writeAnswer = (url) => Response.json({ ok: true, ...boxes({
      canManage: true,
      boxes: [{ host: 'box-1', tier: 1, account: 'me', usable: false, why: 'box-off', enabled: !url.includes('box-1'), alwaysAsk: [] }],
      people: [{ userId: 'user1@example.com', name: 'User One', enabled: !url.includes('people'), updatedBy: 'bm@example.com', updatedAt: '2026-12-21T01:02:03' }],
    }) });
    render(<ServersScreen userId="bm@example.com" />);
    const table = await screen.findByTestId('servers-boxes');
    fireEvent.click(within(table).getByRole('switch', { name: 'box-1 서버 스위치' }));
    await waitFor(() => expect(writes).toHaveLength(1));
    expect(writes[0]).toEqual({ url: '/api/servers/boxes/box-1/switch', body: { enabled: false } });
    await waitFor(() => expect(within(table).getByText('서버 스위치가 꺼져 있어요')).toBeTruthy());

    boxAnswer = boxes({ canManage: true });
    cleanup();
    boxAnswer = boxes({
      canManage: true,
      people: [
        { userId: 'bm@example.com', name: 'Boxer', enabled: true, updatedBy: null, updatedAt: null },
        { userId: 'user1@example.com', name: 'User One', enabled: true, updatedBy: null, updatedAt: null },
      ],
    });
    render(<ServersScreen userId="bm@example.com" />);
    const people = await screen.findByTestId('servers-people');
    expect((within(people).getByRole('switch', { name: 'Boxer 스위치' }) as HTMLInputElement).disabled).toBe(true);
    fireEvent.click(within(people).getByRole('switch', { name: 'User One 스위치' }));
    await waitFor(() => expect(writes).toHaveLength(2));
    expect(writes[1]).toEqual({ url: '/api/servers/people/user1%40example.com/switch', body: { enabled: false } });
    await waitFor(() => expect(within(people).getByText(/^bm@example\.com · /)).toBeTruthy());
  });
});

/** acme as a `password` domain behind a jump host, as `over` says, and its view to a domain manager when `manager`. */
function passwordDomain(over: Partial<CustomerServer> = {}, manager = false): ServersView {
  const base = view();
  return view({
    canManageDomains: manager,
    rows: base.rows.map((r) => (r.customer ? {
      ...r,
      customer: { ...r.customer, auth: 'password', jumpHost: '192.0.2.9', users: { ...r.customer.users, canEdit: manager }, ...over },
    } : r)),
  });
}

const SECRET = 'Pw-typed-7d1e';

describe('보관 계정', () => {
  test('anyone who sees a password domain reads whether an account is kept, the agent\'s by name and kind, and the pin — never a form', async () => {
    servers = passwordDomain({ hasAccount: true, agentAccount: { username: 'agent', auth: 'key' }, hostKeyPinned: true });
    render(<ServersScreen />);
    const rows = await screen.findByTestId('servers-rows');
    expect(within(rows).getByText('계정 보관 중')).toBeTruthy();
    expect(within(rows).getByText('호스트 키 고정됨')).toBeTruthy();
    fireEvent.click(within(rows).getByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    const account = await screen.findByTestId('servers-account');
    expect(within(account).getByText('보관 중')).toBeTruthy();
    expect(within(account).getByText('agent · 개인 키 보관 중')).toBeTruthy();
    expect(within(account).getByText('고정됨 · 바뀌면 접속을 거절해요')).toBeTruthy();
    expect(within(account).queryByRole('button', { name: /등록|바꾸기|고정 해제|에이전트용 계정/ })).toBeNull();
    expect(screen.queryByTestId('sv-s-form')).toBeNull();
    expect(within(account).queryByLabelText(/비밀번호/)).toBeNull();
  });

  test('a key domain has no kept account part', async () => {
    render(<ServersScreen />);
    fireEvent.click(await screen.findByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    await screen.findByTestId('servers-domain');
    expect(screen.queryByTestId('servers-account')).toBeNull();
  });

  test('a domain manager keeps the shared account with the jump host\'s; the form is empty again once sent and the window shows the answer', async () => {
    servers = passwordDomain({}, true);
    writeAnswer = () => Response.json({ ok: true, domain: { ...(passwordDomain({}, true).rows[1].customer!), hasAccount: true,
      account: { username: 'deploy', auth: 'password', jumpUsername: 'jumper', jumpAuth: 'password', sudo: true, updatedBy: MANAGER, updatedAt: null } } });
    render(<ServersScreen />);
    fireEvent.click(await screen.findByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    const form = await screen.findByTestId('sv-s-form');
    fireEvent.change(within(form).getByLabelText(/^사용자 이름/, { selector: '#sv-s-t-user' }), { target: { value: 'deploy' } });
    fireEvent.change(form.querySelector('#sv-s-t-pw')!, { target: { value: SECRET } });
    fireEvent.change(form.querySelector('#sv-s-j-user')!, { target: { value: 'jumper' } });
    fireEvent.change(form.querySelector('#sv-s-j-pw')!, { target: { value: 'jump-pw' } });
    fireEvent.change(form.querySelector('#sv-s-sudo')!, { target: { value: 'sudo-pw' } });
    fireEvent.click(within(form).getByRole('button', { name: '계정 저장' }));
    await waitFor(() => expect(writes).toHaveLength(1));
    expect(writes[0]).toEqual({
      url: '/api/servers/domains/acme/account',
      body: { username: 'deploy', password: SECRET, jump: { username: 'jumper', password: 'jump-pw' }, sudoPassword: 'sudo-pw' },
    });
    const account = screen.getByTestId('servers-account');
    await waitFor(() => expect(within(account).getByText('deploy · 비밀번호 보관 중')).toBeTruthy());
    expect(within(account).getByText('점프 jumper')).toBeTruthy();
    expect(within(account).getByText('sudo 비밀번호 보관 중')).toBeTruthy();
    expect((form.querySelector('#sv-s-t-pw') as HTMLInputElement).value).toBe('');
    expect(document.body.textContent).not.toContain(SECRET);
  });

  test('the agent\'s account takes a private key and its passphrase; a refusal is said in words and what was typed stays', async () => {
    servers = passwordDomain({}, true);
    writeAnswer = () => Response.json({ ok: false, reason: 'bad-key' }, { status: 400 });
    render(<ServersScreen />);
    fireEvent.click(await screen.findByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    fireEvent.click(await screen.findByRole('button', { name: 'acme 에이전트용 계정' }));
    const form = await screen.findByTestId('sv-a-form');
    fireEvent.change(form.querySelector('#sv-a-t-user')!, { target: { value: 'agent' } });
    fireEvent.change(form.querySelector('#sv-a-t-kind')!, { target: { value: 'key' } });
    fireEvent.change(form.querySelector('#sv-a-t-key')!, { target: { value: '-----BEGIN OPENSSH PRIVATE KEY-----\nAAAA\n-----END OPENSSH PRIVATE KEY-----' } });
    fireEvent.change(form.querySelector('#sv-a-t-pp')!, { target: { value: 'phrase' } });
    fireEvent.change(form.querySelector('#sv-a-j-user')!, { target: { value: 'jumper' } });
    fireEvent.change(form.querySelector('#sv-a-j-pw')!, { target: { value: 'jump-pw' } });
    fireEvent.click(within(form).getByRole('button', { name: '에이전트 계정 저장' }));
    expect(await screen.findByText('개인 키를 열 수 없어요 · 키 암호를 확인해 주세요')).toBeTruthy();
    expect(writes[0].url).toBe('/api/servers/domains/acme/agent-account');
    expect(writes[0].body).toEqual(expect.objectContaining({ username: 'agent', privateKey: expect.stringContaining('OPENSSH'), passphrase: 'phrase' }));
    expect((form.querySelector('#sv-a-t-pp') as HTMLInputElement).value).toBe('phrase');
  });

  test('a domain manager forgets the pinned host key', async () => {
    servers = passwordDomain({ hostKeyPinned: true }, true);
    writeAnswer = () => Response.json({ ok: true, domain: { ...(passwordDomain({}, true).rows[1].customer!), hostKeyPinned: false } });
    render(<ServersScreen />);
    fireEvent.click(await screen.findByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    const account = await screen.findByTestId('servers-account');
    fireEvent.click(within(account).getByRole('button', { name: '고정 해제' }));
    await waitFor(() => expect(within(account).getByText('첫 접속 때 접속한 사람이 지문을 확인하면 고정돼요')).toBeTruthy());
    expect(writes[0].url).toBe('/api/servers/domains/acme/hostkey/delete');
  });
});

describe('명령 규칙 · 항상 승인받기', () => {
  test('everyone reads the base rule, the commands that run at once and the domain\'s patterns; only a domain manager edits', async () => {
    servers = passwordDomain({ alwaysAsk: ['conf/secret'] });
    render(<ServersScreen />);
    fireEvent.click(await screen.findByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    const rules = await screen.findByTestId('servers-rules');
    expect(within(rules).getByText('기본 규칙')).toBeTruthy();
    expect(within(rules).getByText('grep')).toBeTruthy();
    expect(within(rules).getByText('conf/secret')).toBeTruthy();
    expect(within(rules).queryByRole('textbox')).toBeNull();
    expect(within(rules).queryByRole('button', { name: /지우기/ })).toBeNull();
  });

  test('a domain manager adds and removes a pattern, at most 200 characters, and a refusal is said where it was typed', async () => {
    servers = passwordDomain({}, true);
    writeAnswer = (url) => (url.endsWith('/delete')
      ? Response.json({ ok: true, alwaysAsk: [] })
      : Response.json({ ok: true, alwaysAsk: ['/data/customer'] }));
    render(<ServersScreen />);
    fireEvent.click(await screen.findByRole('button', { name: 'acme 쓸 수 있는 사람' }));
    const rules = await screen.findByTestId('servers-rules');
    const input = within(rules).getByRole('textbox', { name: 'acme 항상 승인받기에 더할 것' }) as HTMLInputElement;
    expect(input.maxLength).toBe(200);
    fireEvent.change(input, { target: { value: '  /data/customer ' } });
    fireEvent.click(within(rules).getByRole('button', { name: '더하기' }));
    await waitFor(() => expect(within(rules).getByText('/data/customer')).toBeTruthy());
    expect(writes[0]).toEqual({ url: '/api/servers/domains/acme/always-ask', body: { pattern: '/data/customer' } });
    expect(input.value).toBe('');

    fireEvent.click(within(rules).getByRole('button', { name: '/data/customer 지우기' }));
    await waitFor(() => expect(within(rules).queryByText('/data/customer')).toBeNull());
    expect(writes[1]).toEqual({ url: '/api/servers/domains/acme/always-ask/delete', body: { pattern: '/data/customer' } });

    writeAnswer = () => Response.json({ ok: false, reason: 'too-long' }, { status: 400 });
    fireEvent.change(input, { target: { value: 'x'.repeat(200) } });
    fireEvent.click(within(rules).getByRole('button', { name: '더하기' }));
    expect((await within(rules).findByRole('alert')).textContent).toBe('200자까지 쓸 수 있어요');
    expect(input.value).toBe('x'.repeat(200));
  });

  test('a box manager adds and removes a box\'s pattern in its row, with the table the server answers; anyone else reads them', async () => {
    boxAnswer = boxes({ boxes: [{ host: 'box-1', tier: 1, account: 'me', usable: true, why: null, enabled: true, alwaysAsk: ['/etc'] }] });
    render(<ServersScreen />);
    let table = await screen.findByTestId('servers-boxes');
    expect(within(table).getByText('/etc')).toBeTruthy();
    expect(within(table).queryByRole('textbox')).toBeNull();
    cleanup();

    boxAnswer = boxes({ canManage: true, boxes: [{ host: 'box-1', tier: 1, account: 'me', usable: true, why: null, enabled: true, alwaysAsk: [] }] });
    writeAnswer = (url) => Response.json({ ok: true, ...boxes({ canManage: true, boxes: [
      { host: 'box-1', tier: 1, account: 'me', usable: true, why: null, enabled: true, alwaysAsk: url.endsWith('/delete') ? [] : ['/srv/secret'] },
    ] }) });
    render(<ServersScreen />);
    table = await screen.findByTestId('servers-boxes');
    fireEvent.change(within(table).getByRole('textbox', { name: 'box-1 항상 승인받기에 더할 것' }), { target: { value: '/srv/secret' } });
    fireEvent.click(within(table).getByRole('button', { name: '더하기' }));
    await waitFor(() => expect(within(table).getByText('/srv/secret')).toBeTruthy());
    expect(writes[0]).toEqual({ url: '/api/servers/boxes/box-1/always-ask', body: { pattern: '/srv/secret' } });
    fireEvent.click(within(table).getByRole('button', { name: '/srv/secret 지우기' }));
    await waitFor(() => expect(within(table).queryByText('/srv/secret')).toBeNull());
    expect(writes[1].url).toBe('/api/servers/boxes/box-1/always-ask/delete');
  });
});

describe('서버 in English', () => {
  test('draws the list and the boxes in English', async () => {
    document.documentElement.lang = 'en';
    render(<ServersScreen />);
    expect(await screen.findByText('Internal servers · the agent')).toBeTruthy();
    expect(screen.getByText('customer VPN')).toBeTruthy();
    expect(screen.getByRole('tab', { name: 'List & settings' })).toBeTruthy();
  });
});

// Rule: RD-C6 — the desktop app's tray and approval window open `/servers`; a plain click on a link to it swaps only the screen.
test('/servers is a screen of the shell, on the rail', async () => {
  expect(isScreenPath('/servers')).toBe(true);
  window.history.replaceState(null, '', '/servers');
  render(<App />);
  expect(await screen.findByTestId('servers')).toBeTruthy();
  await waitFor(() => expect(screen.getByTestId('rail-servers').getAttribute('aria-current')).toBe('page'));
});
