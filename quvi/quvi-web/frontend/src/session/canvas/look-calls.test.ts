// Purpose: invariant — steps on elements and calls of the page's own tools run in the order they were given, a call that fails stops the
// ones after it, and the answer is the screen as it is after the last one with what the page offers. The hidden copy is laid out in the
// room the person's page has, however big the screen is drawn. The screen works within the wait the request carries. Rule: CW-I25
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { AppToolError } from '../../host/appTools';
import { performLook } from './look';

const ran: string[] = [];
const given: { call: number[]; steps: number[] } = { call: [], steps: [] };
const host = {
  modelContext: { content: [{ type: 'text', text: 'lens=month' }] },
  tools: {
    list: async () => [{ name: 'set_lens', description: '', inputSchema: {} }],
    call: async (name: string, _: unknown, ms: number) => {
      ran.push(name);
      given.call.push(ms);
      if (name === 'slow') vi.setSystemTime(Date.now() + ms);
      if (name !== 'set_lens' && name !== 'slow') throw new AppToolError('unknown-tool');
      return { content: [{ type: 'text', text: 'ok' }], isError: false };
    },
  },
};
const copy = vi.hoisted(() => ({ size: '', answer: (_: { requestId: string; look: object }): void => undefined }));
vi.mock('./canvas-iframe', () => ({
  renderCanvasIframe: async (iframe: HTMLIFrameElement, _: string, __: string, { look }: { look: { onResponse: typeof copy.answer } }) => {
    copy.size = `${iframe.style.width} ${iframe.style.height}`;
    copy.answer = (d) => look.onResponse(d);
  },
  postToCanvasIframe: (_: unknown, { requestId }: { requestId: string }) => copy.answer({ requestId, look: {} }),
  clearCanvasIframe: () => undefined,
  canvasHost: () => host, canvasIframeQids: () => new Set(['q1']), setCanvasIframeQids: () => undefined,
  controlCanvasIframe: async (_: unknown, msg: { steps: { action: string; qid: string }[] }, ms: number) => {
    given.steps.push(ms);
    ran.push(`dom:${msg.steps.length}`);
    return { control: { elements: [], actions: msg.steps.map((s) => ({ action: s.action, qid: s.qid, ok: true })) } };
  },
}));

const frame = { getBoundingClientRect: () => ({ width: 10, height: 10 }) } as unknown as HTMLIFrameElement;
const ask = (actions: Record<string, unknown>[], waitMs?: number) =>
  performLook({ type: 'canvasLook', id: 'k', mode: 'control', actions, waitMs, state: 'open' },
    { tabs: () => [], isOpen: () => true, arrived: async () => undefined, change: async () => null, openPage: () => 'outputs/a.html', visibleFrame: () => frame, readPage: async () => '', readBoard: async () => '', sessionId: 'c' });
const control = async (actions: Record<string, unknown>[]) => {
  const result = await ask(actions);
  if (!result.ok) throw new Error(result.reason);
  return result.shape as { actions?: Record<string, unknown>[]; tools?: unknown[]; context?: string };
};
beforeEach(() => { ran.length = 0; given.call = []; given.steps = []; });
afterEach(() => { vi.useRealTimers(); });

test('calls and steps run in order and the screen is read after the last call', async () => {
  const shape = await control([{ action: 'click', qid: 'q1' }, { action: 'call', tool: 'set_lens', args: {} }]);
  expect(ran).toEqual(['dom:1', 'set_lens', 'dom:0']);
  expect(shape.actions).toEqual([{ action: 'click', qid: 'q1', ok: true }, { action: 'call', tool: 'set_lens', ok: true, result: 'ok' }]);
  expect(shape.tools).toHaveLength(1);
  expect(shape.context).toBe('lens=month');
});

test('a call that fails stops what follows, and reading alone calls nothing', async () => {
  const shape = await control([{ action: 'call', tool: 'fly' }, { action: 'click', qid: 'q1' }]);
  expect(ran).toEqual(['fly', 'dom:0']);
  expect(shape.actions).toEqual([{ action: 'call', tool: 'fly', ok: false, reason: 'unknown-tool' }, { action: 'click', qid: 'q1', ok: false, reason: 'not-done' }]);
  ran.length = 0;
  await control([]);
  expect(ran).toEqual(['dom:0']);
});

test('a longer wait gives the page longer, and once a shorter one is over nothing more is done', async () => {
  vi.useFakeTimers({ toFake: ['Date'] });
  const slow = { action: 'call', tool: 'slow', args: {} };
  await ask([slow, { action: 'click', qid: 'q1' }], 30_000);
  expect(given).toEqual({ call: [15_000], steps: [12_000] });
  ran.length = 0;
  expect(await ask([slow, slow, slow, { action: 'click', qid: 'q1' }], 2_000)).toEqual({ ok: false, reason: 'timeout' });
  expect(ran).toEqual(['slow', 'slow']);
});

test('the copy is given the size of the page before it is drawn bigger', async () => {
  const visible = { offsetWidth: 600, offsetHeight: 400, getBoundingClientRect: () => ({ width: 900, height: 600 }) } as unknown as HTMLIFrameElement;
  const result = await performLook({ type: 'canvasLook', id: 'k', mode: 'look', actions: [], state: 'open' },
    { tabs: () => [], isOpen: () => true, arrived: async () => undefined, change: async () => null, openPage: () => 'outputs/a.html', visibleFrame: () => visible, readPage: async () => '', readBoard: async () => '', sessionId: 'c' });
  expect(result.ok).toBe(true);
  expect(copy.size).toBe('600px 400px');
});
