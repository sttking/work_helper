// Purpose: boundary — an app offers tools with the page's own host file and the host calls them over the app's port: what is listed is
// what is registered at that moment, a tool that is not offered or whose arguments do not fit never reaches the page, the page's own
// requests and the host's do not mix although both number from their own count, and an app that offers nothing is not asked.
// Rule: QAP-C20
import DRAFT_HOST from '@kit/draft-host.js?raw';
import { afterEach, expect, test, vi } from 'vitest';
import { AppHostSession, type CallToolResult } from './session';

const open: AppHostSession[] = [];
afterEach(() => open.splice(0).forEach((s) => s.teardown()));

function page(callUndeclared?: (name: string) => Promise<CallToolResult>) {
  const frame = {};
  const session = new AppHostSession({ nonce: 'n1', frameWindow: () => frame, onResize: vi.fn(), callUndeclared, keepContext: true,
    context: () => ({ theme: 'light', lang: 'ko', tz: 'Asia/Seoul', density: 'comfortable', width: 640 }) });
  open.push(session);
  const parent = { postMessage: (data: unknown, _: string, ports: MessagePort[]) => session.handleWindowMessage({ source: frame, data, ports }) };
  const win: any = { parent, addEventListener: vi.fn() };
  new Function('window', 'location', 'parent', 'requestAnimationFrame', 'ResizeObserver', DRAFT_HOST)(
    win, { hash: '#nonce=n1&host=http%3A%2F%2Fx', href: 'http://x/' }, parent, () => 1, undefined);
  return { session, quvi: win.quvi };
}

const LENS = { description: 'Changes the lens', inputSchema: { type: 'object', required: ['lens'],
  properties: { lens: { type: 'string', enum: ['region', 'month'] } }, additionalProperties: false } };

test('a registered tool is listed and called, and one taken away is gone', async () => {
  const { session, quvi } = page();
  const run = vi.fn(({ lens }) => ({ shown: lens }));
  const remove = quvi.registerTool('set_lens', LENS, run);
  await vi.waitFor(async () => expect(await session.tools.list(500)).toEqual([{ name: 'set_lens', ...LENS }]));
  expect(await session.tools.call('set_lens', { lens: 'month' }, 500))
    .toEqual({ content: [{ type: 'text', text: '{"shown":"month"}' }], structuredContent: undefined, isError: false });

  remove();
  await vi.waitFor(async () => expect(await session.tools.list(500)).toEqual([]));
  await expect(session.tools.call('set_lens', { lens: 'month' }, 500)).rejects.toMatchObject({ reason: 'unknown-tool' });
  expect(run).toHaveBeenCalledTimes(1);
});

test('arguments that do not fit never reach the page, a throw is the tool\'s failure, and a silent one times out', async () => {
  const { session, quvi } = page();
  const run = vi.fn(() => { throw new Error('no such region'); });
  quvi.registerTool('set_lens', LENS, run);
  quvi.registerTool('hang', {}, () => new Promise(() => undefined));
  await vi.waitFor(async () => expect(await session.tools.list(500)).toHaveLength(2));
  for (const args of [{}, { lens: 'colour' }, { lens: 3 }, { lens: 'month', more: 1 }]) {
    await expect(session.tools.call('set_lens', args, 500)).rejects.toMatchObject({ reason: 'bad-arguments' });
  }
  expect(run).not.toHaveBeenCalled();
  expect(await session.tools.call('set_lens', { lens: 'month' }, 500)).toMatchObject({ isError: true, content: [{ text: 'no such region' }] });
  await expect(session.tools.call('hang', {}, 30)).rejects.toMatchObject({ reason: 'timeout' });
});

test('a tool may ask the host while the host waits for it, and only the last state is kept', async () => {
  const { session, quvi } = page(async (name) => ({ content: [{ type: 'text', text: `${name} rows` }], isError: false }));
  quvi.registerTool('load', {}, async () => (await quvi.request('tools/call', { name: 'ReadDataEndpoint' })).content[0].text);
  await vi.waitFor(async () => expect(await session.tools.list(500)).toHaveLength(1));
  expect((await session.tools.call('load', {}, 500)).content[0].text).toBe('ReadDataEndpoint rows');

  await quvi.request('ui/update-model-context', { content: [{ type: 'text', text: 'a' }] });
  await quvi.request('ui/update-model-context', { content: [{ type: 'text', text: 'b' }] });
  expect(session.modelContext).toEqual({ content: [{ type: 'text', text: 'b' }] });
  session.teardown();
  expect(session.modelContext).toBeNull();
  expect(await session.tools.list(500)).toEqual([]);
});

test('a tool says in which steps the page is gone through, and a list the host cannot use is left out', async () => {
  const { session, quvi } = page();
  const walk = { label: 'Start the tour', steps: [{ title: 'One', args: { lens: 'month' } }, { title: 'Two', args: { lens: 'region' } }] };
  quvi.registerTool('set_lens', { ...LENS, walk }, vi.fn());
  quvi.registerTool('other', { walk: { label: 'x', steps: [{ title: 'no arguments' }] } }, vi.fn());
  const changed = vi.fn();
  session.tools.onChange = changed;
  await vi.waitFor(async () => expect(await session.tools.list(500)).toHaveLength(2));
  const [first, second] = await session.tools.list(500);
  expect(first.walk).toEqual(walk);
  expect(second).not.toHaveProperty('walk');
  quvi.registerTool('late', {}, vi.fn());
  await vi.waitFor(() => expect(changed).toHaveBeenCalled());
});
