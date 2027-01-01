// Purpose: invariant — a call whose result is kept is drawn by the Tool Screen attached now, from that result and with no tool call; when
// none draws it for this person it stands as it did before; a page that does not come up in 5 seconds or whose script fails gives way to
// the result as text and is told once; and of several calls of one tool in an answer only the last stands open.
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SCREEN_ERROR } from '../host/attachedScreen';
import { READY_WITHIN_MS } from '../host/AttachedFrame';
import type { AttachedScreen } from '../host/toolScreen';
import { ToolScreenCard } from './ToolScreenCard';
import type { ToolCallEntry } from './types';
import { ChatState } from './workspace/state';

const api = vi.hoisted(() => ({ readToolScreen: vi.fn(), reportToolScreenFailure: vi.fn(), handToolScreen: vi.fn() }));
vi.mock('../host/toolScreen', async (original) => ({ ...(await original<object>()), ...api }));
const readUiResource = vi.hoisted(() => vi.fn());
vi.mock('../host/uiResource', () => ({ readUiResource }));

const call: ToolCallEntry = { type: 'toolCall', id: 'c1', name: 'ListOrders', state: 'ok', input: '{"region":"west"}', resultKept: true };
const head: AttachedScreen = { server: 'erp', tool: 'ListOrders', version: 3, input: { region: 'west' } };
const whole: AttachedScreen = { ...head, html: '<p>orders</p>', content: [{ type: 'text', text: '2 orders' }], structuredContent: { orders: [1, 2] } };

beforeEach(() => {
  ChatState.currentSessionId = 's1';
  api.readToolScreen.mockReset().mockImplementation(async (_s: string, _w: string, _c: string, headOnly: boolean) => (headOnly ? head : whole));
  api.handToolScreen.mockReset().mockResolvedValue('/api/canvas-frames/t1');
  api.reportToolScreenFailure.mockReset().mockResolvedValue(undefined);
  readUiResource.mockReset().mockResolvedValue({ uri: 'ui://erp/orders', mimeType: 'text/html', html: '<p>own</p>' });
});
afterEach(() => {
  cleanup();
  vi.useRealTimers();
  ChatState.currentSessionId = null;
});

async function frameOf(container: HTMLElement) {
  await waitFor(() => expect(container.querySelector('iframe')?.getAttribute('src')).toBe('/api/canvas-frames/t1'));
  const frame = container.querySelector('iframe')!;
  const posted: any[] = [];
  Object.defineProperty(frame, 'contentWindow', { value: { postMessage: (m: unknown) => posted.push(m) }, configurable: true });
  const say = (data: unknown) => {
    const event = new Event('message');
    Object.defineProperties(event, { source: { value: frame.contentWindow }, data: { value: data } });
    act(() => { window.dispatchEvent(event); });
  };
  return { frame, posted, say };
}

test('the page is handed the arguments and the kept result as they are', async () => {
  const { container } = render(<ToolScreenCard tool={call} workflowId="w1" last />);
  const { frame, posted, say } = await frameOf(container);

  say({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });

  expect(api.readToolScreen).toHaveBeenCalledWith('s1', 'w1', 'c1', false);
  expect(frame.getAttribute('sandbox')).toBe('allow-scripts');
  expect(posted.map((m) => m.method).slice(0, 2)).toEqual(['ui/notifications/tool-input', 'ui/notifications/tool-result']);
  expect(posted[0].params).toEqual({ arguments: { region: 'west' } });
  expect(posted[1].params).toEqual({ content: whole.content, structuredContent: whole.structuredContent, isError: false });
});

test('with none attached now, or for somebody else, the call stands as before: the screen its server names, or nothing', async () => {
  api.readToolScreen.mockResolvedValue(null);
  const { container, rerender } = render(<ToolScreenCard tool={call} workflowId="w1" last />);
  await waitFor(() => expect(container.innerHTML).toBe(''));

  rerender(<ToolScreenCard key="own" tool={{ ...call, screen: { uri: 'ui://erp/orders', input: {} } }} workflowId="w1" last />);
  await waitFor(() => expect(readUiResource).toHaveBeenCalledWith('s1', 'ui://erp/orders'));
});

test('a page whose script fails is taken down, the result stands as text and the failure is told once', async () => {
  const { container } = render(<ToolScreenCard tool={call} workflowId="w1" last />);
  const { say } = await frameOf(container);

  say({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });
  say({ jsonrpc: '2.0', method: SCREEN_ERROR });

  expect(container.querySelector('iframe')).toBeNull();
  expect(screen.getByTestId('tool-screen-failed').querySelector('details')!.open).toBe(false);
  expect(container.querySelector('pre')!.textContent).toBe('2 orders');
  expect(api.reportToolScreenFailure).toHaveBeenCalledTimes(1);
  expect(api.reportToolScreenFailure).toHaveBeenCalledWith('s1', 'w1', 'c1', 3);
});

test('a page that could not be handed over leaves the result as text, and is not told as the page failing', async () => {
  api.handToolScreen.mockRejectedValue(new Error('HTTP 429'));
  render(<ToolScreenCard tool={call} workflowId="w1" last />);

  expect((await screen.findByTestId('tool-screen-failed')).querySelector('pre')!.textContent).toBe('2 orders');
  expect(api.reportToolScreenFailure).not.toHaveBeenCalled();
});

test.each([[true, 0], [false, 1]])('a page that said it is ready: %s — taken down after 5 seconds: %d', async (ready, failures) => {
  vi.useFakeTimers({ shouldAdvanceTime: true });
  const { container } = render(<ToolScreenCard tool={call} workflowId="w1" last />);
  const { say } = await frameOf(container);
  if (ready) say({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });

  act(() => { vi.advanceTimersByTime(READY_WITHIN_MS); });

  expect(api.reportToolScreenFailure).toHaveBeenCalledTimes(failures);
  expect(container.querySelectorAll('iframe')).toHaveLength(1 - failures);
});

test('an earlier call of the tool is one line with its name and arguments, and reads its result only when opened', async () => {
  const { container } = render(<ToolScreenCard tool={call} workflowId="w1" last={false} />);
  const line = await screen.findByTestId('tool-screen-line');

  expect(line.textContent).toContain('ListOrders');
  expect(line.textContent).toContain('region=west');
  expect(api.readToolScreen.mock.calls).toEqual([['s1', 'w1', 'c1', true]]);
  expect(container.querySelector('iframe')).toBeNull();

  fireEvent.click(line);
  await waitFor(() => expect(container.querySelector('iframe')).not.toBeNull());
  expect(line.getAttribute('aria-expanded')).toBe('true');
});
