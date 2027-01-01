import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { App } from './App';

afterEach(() => {
  vi.unstubAllGlobals();
});

// 앱 화면은 그 앱 하나만 서버에 묻는다 — 서버가 없다고(404) 답한 앱의 주소는 사용자 관리처럼 화면 자리에 못 연다고만 말한다.
test('an app route the server says is not the person\'s says it cannot be opened, once the server has answered', async () => {
  let answerApps: ((r: Response) => void) | null = null;
  vi.stubGlobal('fetch', vi.fn((url: string) => {
    if (url.startsWith('/api/apps/admin')) return new Promise<Response>((resolve) => { answerApps = resolve; });
    return Promise.resolve(new Response('{}', { status: 200 }));
  }));
  window.history.replaceState(null, '', '/app/admin');
  try {
    render(<App />);
    expect(screen.queryByText('App not found. It was deleted or the address is different.')).toBeNull();

    await waitFor(() => expect(answerApps).not.toBeNull());
    answerApps!(new Response('{}', { status: 404 }));

    expect(await screen.findByText('App not found. It was deleted or the address is different.')).toBeTruthy();
    expect(document.querySelector('iframe')).toBeNull();
  } finally {
    cleanup();
    window.history.replaceState(null, '', '/');
  }
});

// 제품이 싣는 앱은 그 사람의 역할로 메뉴를 고른다 — 셸이 역할을 읽기 전에 frame 을 세우면 앱은 역할 없이 시작한다.
test("an app the product ships is framed only once the person's roles have been read; an uploaded one at once", async () => {
  let answerMe: (r: Response) => void = () => undefined;
  const apps: Record<string, unknown> = {
    admin: { id: 'admin', name: 'Admin', icon: 'admin', rail: 'main', bundleHash: 'a'.repeat(64), shipped: true, group: 'product', starred: false, pinned: false },
    mine: { id: 'mine', name: 'Mine', icon: 'star', rail: 'main', bundleHash: 'b'.repeat(64), group: 'mine', starred: false, pinned: false },
  };
  vi.stubGlobal('fetch', vi.fn((url: string) => {
    if (url === '/api/me') return new Promise<Response>((resolve) => { answerMe = resolve; });
    const one = /^\/api\/apps\/(admin|mine)/.exec(url);
    if (one) return Promise.resolve(new Response(JSON.stringify(apps[one[1]]), { status: 200 }));
    if (url === '/health') return Promise.resolve(new Response(JSON.stringify({ status: 'UP' }), { status: 200 }));
    return Promise.resolve(new Response('{}', { status: 200 }));
  }));
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  try {
    window.history.replaceState(null, '', '/app/mine');
    render(<App />);
    const frameOf = (name: string) => document.querySelector(`iframe[title="${name}"]`);
    await waitFor(() => expect(frameOf('Mine')).not.toBeNull());
    cleanup();

    window.history.replaceState(null, '', '/app/admin');
    render(<App />);
    // the app has come: the tab is named for it, and still no frame
    await waitFor(() => expect(document.title).toContain('Admin'));
    expect(frameOf('Admin')).toBeNull();

    answerMe(new Response(JSON.stringify({ id: 'u1', name: 'User One', roles: ['AUDITOR'] }), { status: 200 }));
    await waitFor(() => expect(frameOf('Admin')).not.toBeNull());
  } finally {
    cleanup();
    window.history.replaceState(null, '', '/');
  }
});

test('keeps the current screen visible with top loading bar while fetching an uncached app, and switches instantly on cache hit', async () => {
  const { act } = await import('@testing-library/react');
  const { navigate } = await import('./shell/router');
  const appA = { id: 'a', name: 'App A', icon: 'star', rail: 'main', bundleHash: '1'.repeat(64), group: 'mine', starred: false, pinned: false };
  const appB = { id: 'b', name: 'App B', icon: 'star', rail: 'main', bundleHash: '2'.repeat(64), group: 'mine', starred: false, pinned: false };
  let resolveB: ((r: Response) => void) | null = null;
  let fetchACount = 0;

  vi.stubGlobal('fetch', vi.fn((url: string) => {
    if (url === '/api/apps/a') {
      fetchACount += 1;
      return Promise.resolve(new Response(JSON.stringify(appA), { status: 200 }));
    }
    if (url.startsWith('/api/apps/b')) {
      return new Promise<Response>((resolve) => { resolveB = resolve; });
    }
    return Promise.resolve(new Response('{}', { status: 200 }));
  }));
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });

  window.history.replaceState(null, '', '/app/a');
  try {
    render(<App />);
    await waitFor(() => expect(document.querySelector('iframe[title="App A"]')).not.toBeNull());
    expect(fetchACount).toBe(1);

    // Navigate to uncached /app/b: App A stays visible, top loading bar appears
    act(() => { navigate('/app/b'); });
    await waitFor(() => expect(screen.getByTestId('top-loading-bar').getAttribute('data-state')).toBe('loading'));
    expect(document.querySelector('iframe[title="App A"]')).not.toBeNull();
    expect(document.querySelector('iframe[title="App B"]')).toBeNull();

    // Resolve /app/b: swaps to App B and finishes loading bar
    act(() => { resolveB!(new Response(JSON.stringify(appB), { status: 200 })); });
    await waitFor(() => expect(document.querySelector('iframe[title="App B"]')).not.toBeNull());
    expect(document.querySelector('iframe[title="App A"]')).toBeNull();

    // Wait for loading bar to finish and disappear, then navigate back to cached /app/a
    await waitFor(() => expect(screen.queryByTestId('top-loading-bar')).toBeNull(), { timeout: 1500 });
    act(() => { navigate('/app/a'); });
    await waitFor(() => expect(document.querySelector('iframe[title="App A"]')).not.toBeNull());
    expect(screen.queryByTestId('top-loading-bar')).toBeNull();
    // drawn at once, and read again behind it
    await waitFor(() => expect(fetchACount).toBe(2));
  } finally {
    cleanup();
    window.history.replaceState(null, '', '/');
  }
});

test('ignores superseded app requests on rapid navigation and only opens the last selected screen', async () => {
  const { act } = await import('@testing-library/react');
  const { navigate } = await import('./shell/router');
  const appA = { id: 'a', name: 'App A', icon: 'star', rail: 'main', bundleHash: '1'.repeat(64), group: 'mine', starred: false, pinned: false };
  const appB = { id: 'b', name: 'App B', icon: 'star', rail: 'main', bundleHash: '2'.repeat(64), group: 'mine', starred: false, pinned: false };
  const appC = { id: 'c', name: 'App C', icon: 'star', rail: 'main', bundleHash: '3'.repeat(64), group: 'mine', starred: false, pinned: false };
  let resolveB: ((r: Response) => void) | null = null;
  let resolveC: ((r: Response) => void) | null = null;

  vi.stubGlobal('fetch', vi.fn((url: string) => {
    if (url.startsWith('/api/apps/a')) return Promise.resolve(new Response(JSON.stringify(appA), { status: 200 }));
    if (url.startsWith('/api/apps/b')) return new Promise<Response>((resolve) => { resolveB = resolve; });
    if (url.startsWith('/api/apps/c')) return new Promise<Response>((resolve) => { resolveC = resolve; });
    return Promise.resolve(new Response('{}', { status: 200 }));
  }));
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });

  window.history.replaceState(null, '', '/app/a');
  try {
    render(<App />);
    await waitFor(() => expect(document.querySelector('iframe[title="App A"]')).not.toBeNull());

    act(() => { navigate('/app/b'); });
    await waitFor(() => expect(resolveB).not.toBeNull());
    act(() => { navigate('/app/c'); });
    await waitFor(() => expect(resolveC).not.toBeNull());

    // Resolve C first, then stale B later — App C must stay open
    act(() => { resolveC!(new Response(JSON.stringify(appC), { status: 200 })); });
    await waitFor(() => expect(document.querySelector('iframe[title="App C"]')).not.toBeNull());

    act(() => { resolveB!(new Response(JSON.stringify(appB), { status: 200 })); });
    await new Promise((r) => setTimeout(r, 30));
    expect(document.querySelector('iframe[title="App C"]')).not.toBeNull();
    expect(document.querySelector('iframe[title="App B"]')).toBeNull();
  } finally {
    cleanup();
    window.history.replaceState(null, '', '/');
  }
});

test('finishes loading bar in failed state and shows error when app fetch fails', async () => {
  vi.stubGlobal('fetch', vi.fn((url: string) => {
    if (url.startsWith('/api/apps/broken')) return Promise.resolve(new Response('', { status: 500 }));
    return Promise.resolve(new Response('{}', { status: 200 }));
  }));
  window.history.replaceState(null, '', '/app/broken');
  try {
    render(<App />);
    await waitFor(() => expect(screen.getByRole('alert')).toBeTruthy());
    await waitFor(() => expect(screen.queryByTestId('top-loading-bar')).toBeNull(), { timeout: 1500 });
  } finally {
    cleanup();
    window.history.replaceState(null, '', '/');
  }
});

// 이 문서에서 연 앱은 마지막 것을 곧바로 그리되 매번 뒤에서 다시 읽는다.
test('an app opened again is drawn at once without the bar, then follows what the server says now', async () => {
  const { act } = await import('@testing-library/react');
  const { navigate } = await import('./shell/router');
  let answer: () => Promise<Response> = () => Promise.resolve(new Response('', { status: 500 }));
  const version = (n: string) => () => Promise.resolve(new Response(JSON.stringify(
    { id: 'a', name: `App v${n}`, icon: 'star', rail: 'main', bundleHash: n.repeat(64), group: 'mine', starred: false, pinned: false }), { status: 200 }));
  vi.stubGlobal('fetch', vi.fn((url: string) => (url === '/api/apps/a' ? answer() : Promise.resolve(new Response('{}', { status: 200 })))));
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  const frame = (n: string) => document.querySelector(`iframe[title="App v${n}"]`);
  const reopen = async () => {
    act(() => { navigate('/native'); });
    await waitFor(() => expect(document.querySelector('iframe')).toBeNull());
    await waitFor(() => expect(screen.queryByTestId('top-loading-bar')).toBeNull());
    act(() => { navigate('/app/a'); });
  };
  answer = version('1');
  window.history.replaceState(null, '', '/app/a');
  try {
    render(<App />);
    await waitFor(() => expect(frame('1')).not.toBeNull());

    let come: (() => void) | null = null;
    answer = () => new Promise<void>((resolve) => { come = resolve; }).then(version('2'));
    await reopen();
    expect(frame('1')).not.toBeNull();
    expect(screen.queryByTestId('top-loading-bar')).toBeNull();
    await waitFor(() => expect(come).not.toBeNull());
    await act(async () => { come!(); });
    await waitFor(() => expect(frame('2')).not.toBeNull());

    // a read behind that fails leaves the app standing
    answer = () => Promise.resolve(new Response('', { status: 500 }));
    await reopen();
    await act(async () => { await new Promise((r) => setTimeout(r, 50)); });
    expect(frame('2')).not.toBeNull();

    // an app no longer the person's goes
    answer = () => Promise.resolve(new Response('{}', { status: 404 }));
    await reopen();
    expect(await screen.findByText('App not found. It was deleted or the address is different.')).toBeTruthy();
    expect(document.querySelector('iframe')).toBeNull();
  } finally {
    cleanup();
    window.history.replaceState(null, '', '/');
  }
});
