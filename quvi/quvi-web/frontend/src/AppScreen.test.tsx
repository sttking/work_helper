import { act, cleanup, fireEvent, render, waitFor } from '@testing-library/react';
import { useLayoutEffect, type ReactNode } from 'react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { AppScreen } from './AppScreen';
import { forgetFormats } from './host/pageFiles';
import { reload } from './screen/reload';

const app = { id: 'hello', name: 'Hello', icon: 'wave', rail: 'main', bundleHash: 'a'.repeat(64) };

beforeEach(() => {
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('the app is framed with allow-scripts and nothing more', () => {
  const { container } = render(<AppScreen app={app} appsOrigin="" />);
  const frame = container.querySelector('iframe')!;

  expect(frame.getAttribute('sandbox')).toBe('allow-scripts');
  expect(frame.getAttribute('referrerpolicy')).toBe('no-referrer');
});

test('the frame loads the bundle at its hash and hands over a nonce and this page origin', () => {
  const { container } = render(<AppScreen app={app} appsOrigin="" />);
  const src = container.querySelector('iframe')!.getAttribute('src')!;
  const [path, fragment] = src.split('#');
  const params = new URLSearchParams(fragment);

  expect(path).toBe(`/apps-run/${app.bundleHash}/index.html?read=1`);
  expect(params.get('nonce')).toMatch(/^[0-9a-f]{32}$/);
  expect(params.get('host')).toBe(window.location.origin);
});

// Rule: QAP-C14
test('the frame\'s address carries the console\'s language, which the page was drawn in', () => {
  document.documentElement.lang = 'ko';
  const korean = new URLSearchParams(render(<AppScreen app={app} appsOrigin="" />).container.querySelector('iframe')!
    .getAttribute('src')!.split('#')[1]);
  document.documentElement.lang = 'en';
  const english = new URLSearchParams(render(<AppScreen app={app} appsOrigin="" />).container.querySelector('iframe')!
    .getAttribute('src')!.split('#')[1]);
  document.documentElement.lang = '';

  expect(korean.get('lang')).toBe('ko');
  expect(english.get('lang')).toBe('en');
});

test('an apps origin moves the frame to that origin', () => {
  const { container } = render(<AppScreen app={app} appsOrigin="https://apps.example.com" />);

  expect(container.querySelector('iframe')!.getAttribute('src')).toMatch(
    new RegExp(`^https://apps\\.example\\.com/apps-run/${app.bundleHash}/index\\.html\\?read=1#`),
  );
});

// Hands the framed app's end of a channel to the host the way an app does, and collects what the host sends back.
function connectApp(frame: HTMLIFrameElement) {
  const nonce = new URLSearchParams(frame.getAttribute('src')!.split('#')[1]).get('nonce');
  const channel = new MessageChannel();
  const received: any[] = [];
  channel.port1.onmessage = (e) => received.push(e.data);
  const handshake = new Event('message');
  Object.defineProperties(handshake, {
    source: { value: frame.contentWindow },
    data: { value: { type: 'qp-port', nonce } },
    ports: { value: [channel.port2] },
  });
  window.dispatchEvent(handshake);
  return { port: channel.port1, received };
}

// incident (2026-12-30): on a slow machine the app loaded before the console listened, its channel was lost, and the app never connected.
test('an app that hands over its channel the moment its frame stands is connected', () => {
  let frame!: HTMLIFrameElement;
  // Runs once the frame is in the page, before any useEffect.
  function AtOnce({ children }: { children: ReactNode }) {
    useLayoutEffect(() => {
      frame = document.querySelector('iframe')!;
      connectApp(frame);
    }, []);
    return children;
  }
  const { getByTestId } = render(<AtOnce><AppScreen app={app} appsOrigin="" /></AtOnce>);
  expect(frame).toBeTruthy();
  expect(getByTestId('app-state').dataset.state).toBe('connected');
});

// incident (2026-12-29): the new address differed behind the # only, so the browser kept the old document, and the app never came back.
// Rule: QAP-C38
test('an app loaded anew stands in another frame and connects there', async () => {
  const { container } = render(<AppScreen app={app} appsOrigin="" />);
  const before = container.querySelector('iframe')!;
  let done!: ReturnType<typeof reload>;
  act(() => { done = reload('app'); });
  const after = container.querySelector('iframe')!;
  expect(after).not.toBe(before);
  const { port } = connectApp(after);
  port.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
  port.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });
  await act(async () => expect(await done).toEqual({ kind: 'ok' }));
});

// Rule: QAP-C4
test('the app opens where the console address left it, and each in-app move replaces that address in place', async () => {
  window.history.replaceState(null, '', '/app/hello#/hello/item/7?tab=b');
  const steps = window.history.length;
  const { container, unmount } = render(<AppScreen app={app} appsOrigin="" />);
  const { port, received } = connectApp(container.querySelector('iframe')!);

  port.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
  await waitFor(() => expect(received).toHaveLength(1));
  expect(received[0].result.hostContext.address).toBe('/hello/item/7?tab=b');

  port.postMessage({ jsonrpc: '2.0', method: 'quvi/notifications/address-changed', params: { address: '/hello/item/8' } });
  await waitFor(() => expect(`${window.location.pathname}${window.location.hash}`).toBe('/app/hello#/hello/item/8'));
  expect(window.history.length).toBe(steps);

  unmount();
  port.close();
  window.history.replaceState(null, '', '/');
});

test('a console fragment that is not an in-app address is not told to the app', async () => {
  window.history.replaceState(null, '', '/app/hello#//evil.example');
  const { container, unmount } = render(<AppScreen app={app} appsOrigin="" />);
  const { port, received } = connectApp(container.querySelector('iframe')!);

  port.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
  await waitFor(() => expect(received).toHaveLength(1));
  expect('address' in received[0].result.hostContext).toBe(false);

  unmount();
  port.close();
  window.history.replaceState(null, '', '/');
});

const labels = (screen: ReturnType<typeof render>) => [...screen.getByRole('button', { name: 'More actions' }).parentElement!.querySelectorAll('[role=menuitem]')]
  .map((item) => item.textContent);

// Rule: QAP-C44
test('an app the product ships is not made into a file: its page is never handed the way to one', async () => {
  const load = async (shipped: boolean) => {
    forgetFormats();
    const fetched = vi.fn(async () => Response.json({ formats: ['pdf'] }));
    vi.stubGlobal('fetch', fetched);
    const { container, unmount } = render(<AppScreen app={{ ...app, shipped }} appsOrigin="" />);
    const frame = container.querySelector('iframe')!;
    const told = vi.spyOn(frame.contentWindow!, 'postMessage').mockImplementation(() => undefined);
    await act(async () => {
      fireEvent.load(frame);
      await new Promise((r) => setTimeout(r, 20));
    });
    const handed = told.mock.calls.some(([message]) => (message as { type?: string }).type === 'quring-page-files');
    unmount();
    return { handed, asked: fetched.mock.calls.some(([url]: unknown[]) => url === '/api/page-files/formats') };
  };
  expect(await load(false)).toEqual({ handed: true, asked: true });
  expect(await load(true)).toEqual({ handed: false, asked: false });
});

// Rule: QAP-C6
test('the menu holds only what the person can do with this app', () => {
  const mine = render(<AppScreen app={{ ...app, editable: true, visibility: 'PERSONAL' }} appsOrigin="" askable />);
  expect(labels(mine)).toEqual(['Change', 'Share', 'Copy link', 'Delete']);
  mine.unmount();

  const shared = render(<AppScreen app={{ ...app, editable: false, visibility: 'USERS' }} appsOrigin="" askable />);
  expect(labels(shared)).toEqual(['Copy and change', 'Copy link']);
  shared.unmount();

  const organization = render(<AppScreen app={app} appsOrigin="" askable />);
  expect(labels(organization)).toEqual(['Copy and change', 'Copy link']);
  organization.unmount();

  const shipped = render(<AppScreen app={{ ...app, shipped: true }} appsOrigin="" />);
  expect(labels(shipped)).toEqual(['Copy link']);
  shipped.unmount();
});

// Rule: QAP-C6
test('change and share begin a request that names the app in the input; nothing is sent, opened or copied by the press', async () => {
  const drafts = await import('./session/chat/drafts');
  const router = await import('./shell/router');
  const posted = vi.fn(async (_url: string, _init?: RequestInit) => new Response('{}'));
  vi.stubGlobal('fetch', posted);
  const go = vi.spyOn(router, 'navigate').mockImplementation(() => true);

  const begun = (screen: ReturnType<typeof render>, name: string) => {
    drafts.keepDraft(drafts.NEW_CONVERSATION, '');
    fireEvent.click(screen.getByRole('button', { name: 'More actions' }));
    fireEvent.click(screen.getByRole('menuitem', { name }));
    expect(go).toHaveBeenLastCalledWith('/new');
    return drafts.draftOf(drafts.NEW_CONVERSATION);
  };
  const mine = render(<AppScreen app={{ ...app, editable: true }} appsOrigin="" askable />);
  expect(begun(mine, 'Change')).toMatch(/^Open the app 'Hello' \(appId: hello\).*: $/);
  expect(begun(mine, 'Share')).toMatch(/^Share the app 'Hello' \(appId: hello\).*: $/);
  mine.unmount();
  const other = render(<AppScreen app={app} appsOrigin="" askable />);
  expect(begun(other, 'Copy and change')).toMatch(/^Copy the app 'Hello' \(appId: hello\) into my own.*: $/);
  other.unmount();

  const writes = posted.mock.calls.map(([url]) => String(url)).filter((url) => !url.endsWith('/opens') && url !== '/api/auth/token');
  expect(writes).toEqual([]);
  drafts.keepDraft(drafts.NEW_CONVERSATION, '');
  vi.restoreAllMocks();
});

// Rule: QAP-C6
test('the copied link is the app\'s address, and the toast says who can open it as it is shared now', async () => {
  const apps = await import('./apps');
  const toast = await import('./components/Toast');
  const told = vi.spyOn(toast, 'showAlert').mockImplementation(() => () => undefined);
  const write = vi.fn(async (_text: string) => undefined);
  vi.stubGlobal('navigator', Object.assign(Object.create(window.navigator), { clipboard: { writeText: write } }));
  const now = vi.spyOn(apps, 'fetchApp');
  const screen = render(<AppScreen app={{ ...app, editable: true, visibility: 'PERSONAL' }} appsOrigin="" askable />);
  const copy = async (words: string, type: string) => {
    told.mockClear();
    fireEvent.click(screen.getByRole('button', { name: 'More actions' }));
    fireEvent.click(screen.getByRole('menuitem', { name: 'Copy link' }));
    await waitFor(() => expect(told).toHaveBeenCalledWith(expect.stringContaining(words), type));
  };

  now.mockRejectedValueOnce(new Error('offline'));
  await copy('not shared yet', 'success');
  expect(write).toHaveBeenLastCalledWith(`${window.location.origin}/app/hello`);
  now.mockResolvedValueOnce({ ...app, visibility: 'ALL' } as never);
  await copy('Anyone who signs in', 'success');
  now.mockResolvedValueOnce({ ...app } as never);
  await copy('Only people who have this app', 'success');
  write.mockRejectedValueOnce(new Error('denied'));
  await copy('Could not copy', 'error');
  screen.unmount();
  vi.restoreAllMocks();
});

test('delete is offered only for an app the person may change, and nothing is posted until it is confirmed', async () => {
  const apps = await import('./apps');
  const confirm = await import('./components/ConfirmDialog');
  const remove = vi.spyOn(apps, 'deleteApp').mockResolvedValue(undefined);
  const ask = vi.spyOn(confirm, 'confirmDialog').mockResolvedValueOnce(false).mockResolvedValueOnce(true);
  const deleted = vi.fn();

  const other = render(<AppScreen app={app} appsOrigin="" askable />);
  fireEvent.click(other.getByRole('button', { name: 'More actions' }));
  expect(other.queryByRole('menuitem', { name: 'Delete' })).toBeNull();
  other.unmount();

  const mine = render(<AppScreen app={{ ...app, editable: true }} appsOrigin="" askable onDeleted={deleted} />);
  const press = () => {
    fireEvent.click(mine.getByRole('button', { name: 'More actions' }));
    fireEvent.click(mine.getByRole('menuitem', { name: 'Delete' }));
  };
  press();
  await waitFor(() => expect(ask).toHaveBeenCalledTimes(1));
  expect(remove).not.toHaveBeenCalled();

  press();
  await waitFor(() => expect(deleted).toHaveBeenCalled());
  expect(remove).toHaveBeenCalledWith('hello');
  vi.restoreAllMocks();
});

// Rule: QAP-C23
test('the frame takes the height the app tells, but not the height the room gave it told back', async () => {
  let laidOut: (height: number) => void = () => undefined;
  vi.stubGlobal('ResizeObserver', class {
    constructor(seen: (entries: unknown[]) => void) { laidOut = (height) => seen([{ contentRect: { width: 800, height } }]); }
    observe() {}
    disconnect() {}
  });
  const { container, unmount } = render(<AppScreen app={app} appsOrigin="" />);
  const frame = container.querySelector('iframe')!;
  const { port, received } = connectApp(frame);
  const tell = (height: number) => port.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/size-changed', params: { height } });

  tell(1200);
  await waitFor(() => expect(frame.style.height).toBe('1200px'));
  tell(300);
  await waitFor(() => expect(frame.style.height).toBe('300px'));

  for (let height = 700; height >= 500; height -= 10) laidOut(height);
  // The first is what the room gave many layouts ago, told late. The answer to a request sent after them says that both were read.
  tell(700);
  tell(500);
  port.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
  await waitFor(() => expect(received).toHaveLength(1));
  await act(async () => undefined);
  expect(frame.style.height).toBe('300px');

  tell(900);
  await waitFor(() => expect(frame.style.height).toBe('900px'));

  unmount();
  port.close();
});

// Rule: QAP-C23
test('the height the room gave the frame is not the app\'s even when the app tells it before the console was told of that layout', async () => {
  const { container, unmount } = render(<AppScreen app={app} appsOrigin="" />);
  const frame = container.querySelector('iframe')!;
  const { port, received } = connectApp(frame);
  const tell = (height: number) => port.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/size-changed', params: { height } });

  // Laid out by the room, and the observer has said nothing of it.
  Object.defineProperty(frame, 'clientHeight', { configurable: true, value: 700 });
  tell(700);
  port.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
  await waitFor(() => expect(received).toHaveLength(1));
  await act(async () => undefined);
  expect(frame.style.height).toBe('240px');

  tell(900);
  await waitFor(() => expect(frame.style.height).toBe('900px'));

  unmount();
  port.close();
});
