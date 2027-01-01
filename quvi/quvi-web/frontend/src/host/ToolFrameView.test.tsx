import { act, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { ToolFrame } from './ToolFrameView';
import { readableScripts } from './readable';
import { FRAME_CSP } from './toolFrame';

const { read, hand } = vi.hoisted(() => ({ read: vi.fn(), hand: vi.fn() }));
vi.mock('./uiResource', () => ({ readUiResource: read, handUiResource: hand }));

const PAGE = '<html><body>orders</body></html>';

beforeEach(() => {
  read.mockReset();
  hand.mockReset().mockResolvedValue('/api/canvas-frames/t1');
});
afterEach(() => {
  vi.unstubAllGlobals();
});

function fromFrame(frame: HTMLIFrameElement, data: unknown) {
  const event = new Event('message');
  Object.defineProperties(event, { source: { value: frame.contentWindow }, data: { value: data } });
  act(() => { window.dispatchEvent(event); });
}

// Rule: MSF-SC13
test('the screen is read from the agent, then framed from an address with scripts only, the policy ahead of its text and what reads it for the console', async () => {
  read.mockResolvedValue({ uri: 'ui://acme/orders', mimeType: 'text/html;profile=mcp-app', html: PAGE });
  const { container } = render(<ToolFrame sessionId="s1" uri="ui://acme/orders" title="Orders" callTool={vi.fn()} />);

  await waitFor(() => expect(container.querySelector('iframe')).not.toBeNull());
  const frame = container.querySelector('iframe')!;

  expect(read).toHaveBeenCalledWith('s1', 'ui://acme/orders');
  expect(frame.getAttribute('sandbox')).toBe('allow-scripts');
  expect(frame.getAttribute('referrerpolicy')).toBe('no-referrer');
  expect(frame.hasAttribute('srcdoc')).toBe(false);
  expect(frame.getAttribute('src')).toBe('/api/canvas-frames/t1');
  const [session, handed] = hand.mock.calls[0] as [string, string];
  expect(session).toBe('s1');
  expect(handed.startsWith(`<!DOCTYPE html><meta http-equiv="Content-Security-Policy" content="${FRAME_CSP}"><script>`)).toBe(true);
  expect(handed.endsWith(PAGE)).toBe(true);
  expect(handed).toContain(readableScripts());
});

test('a screen that cannot be read says so and draws no frame', async () => {
  read.mockRejectedValue(new Error('data.notFound'));
  const { container } = render(<ToolFrame sessionId="s1" uri="ui://acme/orders" title="Orders" callTool={vi.fn()} />);

  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(container.querySelector('iframe')).toBeNull();
});

test('a screen that cannot be handed over says so and draws no frame', async () => {
  read.mockResolvedValue({ uri: 'ui://acme/orders', mimeType: 'text/html', html: PAGE });
  hand.mockRejectedValue(new Error('HTTP 429'));
  const { container } = render(<ToolFrame sessionId="s1" uri="ui://acme/orders" title="Orders" callTool={vi.fn()} />);

  expect(await screen.findByRole('alert')).toBeTruthy();
  expect(container.querySelector('iframe')).toBeNull();
});

test('a call the screen makes goes to the caller given, and the result it draws reaches it once initialized', async () => {
  read.mockResolvedValue({ uri: 'ui://acme/orders', mimeType: 'text/html', html: PAGE });
  const callTool = vi.fn(async () => ({ content: [{ type: 'text' as const, text: 'ok' }], isError: false }));
  const result = { content: [{ type: 'text' as const, text: '{}' }], structuredContent: { a: 1 }, isError: false };
  const { container } = render(<ToolFrame sessionId="s1" uri="ui://acme/orders" title="Orders" callTool={callTool} result={result} />);
  await waitFor(() => expect(container.querySelector('iframe')).not.toBeNull());
  const frame = container.querySelector('iframe')!;
  const posted = vi.fn();
  Object.defineProperty(frame, 'contentWindow', { value: { postMessage: posted }, configurable: true });

  fromFrame(frame, { jsonrpc: '2.0', method: 'ui/notifications/initialized' });
  fromFrame(frame, { jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'Shape', arguments: { sql: 'SELECT 1' } } });

  await waitFor(() => expect(callTool).toHaveBeenCalledWith('Shape', { sql: 'SELECT 1' }));
  // Either may be first: the frame listens from a layout effect and hands the result over in a later one, and on a slow machine the call comes between.
  await waitFor(() => expect(posted.mock.calls.map((c) => String(c[0].method ?? c[0].id)).sort()).toEqual(['1', 'ui/notifications/tool-result']));
});

// incident (2026-12-30): on a slow machine the page spoke before the console listened, and what it asked for was never answered.
test('a page that speaks the moment its frame stands is heard', async () => {
  read.mockResolvedValue({ uri: 'ui://acme/orders', mimeType: 'text/html', html: PAGE });
  const callTool = vi.fn(async () => ({ content: [], isError: false }));
  const container = document.body.appendChild(document.createElement('div'));
  // Told right after the frame was put into the page, before React runs any useEffect.
  const watch = new MutationObserver(() => {
    const frame = container.querySelector('iframe');
    if (!frame) return;
    watch.disconnect();
    for (const said of [{ method: 'ui/notifications/initialized' }, { id: 1, method: 'tools/call', params: { name: 'Shape', arguments: {} } }]) {
      const event = new Event('message');
      Object.defineProperties(event, { source: { value: frame.contentWindow }, data: { value: { jsonrpc: '2.0', ...said } } });
      window.dispatchEvent(event);
    }
  });
  watch.observe(container, { childList: true, subtree: true });
  render(<ToolFrame sessionId="s1" uri="ui://acme/orders" title="Orders" callTool={callTool} />, { container });

  await waitFor(() => expect(container.querySelector('iframe')).not.toBeNull());
  await waitFor(() => expect(callTool).toHaveBeenCalledWith('Shape', {}));
});
