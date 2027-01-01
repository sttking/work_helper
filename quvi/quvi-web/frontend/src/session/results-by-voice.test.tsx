// incident 2026-12-29 — a result drawn in the middle of a conversation was a blank to the voice: it could neither say what stood there nor
// show a button on it, though both worked for the same kind of page inside a card.
// Rule: QAP-C29
import { cleanup, render, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import type { AttachedScreen } from '../host/toolScreen';
import { Surface } from '../voice/surface';
import { ToolScreen } from './ToolCard';
import { ToolScreenCard } from './ToolScreenCard';
import type { ToolCallEntry } from './types';
import { ChatState } from './workspace/state';

const api = vi.hoisted(() => ({ readToolScreen: vi.fn(), handToolScreen: vi.fn(async () => '/api/canvas-frames/t1') }));
vi.mock('../host/toolScreen', async (original) => ({ ...(await original<object>()), ...api }));
vi.mock('../host/uiResource', () => ({ readUiResource: vi.fn(async () => ({ uri: 'ui://acme/orders', mimeType: 'text/html', html: '<p>x</p>' })), handUiResource: vi.fn(async () => '/api/canvas-frames/t2') }));
const page = vi.hoisted(() => ({ readPage: vi.fn(), buttonsIn: vi.fn(), markButton: vi.fn(), unmarkButton: vi.fn() }));
vi.mock('../host/pageText', async (original) => ({ ...(await original<object>()), readPage: page.readPage }));
vi.mock('../host/pageButtons', async (original) => ({ ...(await original<object>()), buttonsIn: page.buttonsIn, markButton: page.markButton, unmarkButton: page.unmarkButton }));

const call = (id: string, name: string): ToolCallEntry => ({ type: 'toolCall', id, name, state: 'ok', input: '{}', resultKept: true });
const shown: AttachedScreen = { server: 'erp', tool: 'x', version: 1, input: {}, html: '<p>x</p>', content: [], structuredContent: {} };
let surface: Surface;

beforeEach(() => {
  ChatState.currentSessionId = 's1';
  api.readToolScreen.mockResolvedValue(shown);
  page.markButton.mockReset().mockResolvedValue({ disabled: false });
  surface = new Surface({ leave: () => undefined, tell: () => undefined, idle: () => true, onWalk: () => undefined, onStep: () => undefined } as never);
});
afterEach(() => { cleanup(); ChatState.currentSessionId = null; });

/** `tops`: where each result stands, by the title of its frame. */
async function stand(tops: Record<string, number>) {
  const { container } = render(<main>{Object.keys(tops).map((name) => <ToolScreenCard key={name} tool={call(name, name)} workflowId="w" last />)}</main>);
  await waitFor(() => expect(container.querySelectorAll('iframe')).toHaveLength(Object.keys(tops).length));
  container.querySelectorAll('iframe').forEach((frame) => { frame.getBoundingClientRect = () => ({ top: tops[frame.title], bottom: tops[frame.title] + 200, height: 200, left: 0, right: 400, width: 400 }) as DOMRect; });
  const of = (what: Record<string, unknown>) => async (frame: HTMLIFrameElement | null) => what[frame!.title] ?? null;
  page.readPage.mockImplementation(of({ Orders: { lines: [{ text: 'Paper, 40 boxes', inView: true }], cut: false }, Far: { lines: [{ text: 'Not in view', inView: true }], cut: false } }));
  page.buttonsIn.mockImplementation(of({ Orders: [{ no: 0, name: 'Show the rest', disabled: false }], Stock: [{ no: 0, name: 'By month', disabled: false }], Far: [{ no: 0, name: 'By month', disabled: false }] }));
}
const run = async (tool: string, args: object = {}) => { surface.spokenTo(); return (await surface.run(tool, { ...args })).result as Record<string, any>; };

it('tells what stands on the results in view, says when one cannot be read, and finds words there', async () => {
  await stand({ Far: -900, Orders: 10, Stock: 300 });
  const { screen } = await run('on_screen');
  expect(screen.results).toEqual([{ name: 'Orders', words: expect.objectContaining({ inView: 'Paper, 40 boxes' }) }, { name: 'Stock', words: expect.stringContaining('could not be read') }]);
  expect(screen.resultsScrolledAway).toBe(1);
  expect(JSON.stringify(screen)).not.toContain('Not in view');
  expect(await run('on_screen', { find: 'boxes' })).toEqual({ results: [{ name: 'Orders', found: 'Paper, 40 boxes' }, { name: 'Stock', error: expect.stringContaining('could not be read') }] });
  cleanup();
  await stand({ Stock: 300 });
  expect(await run('on_screen', { find: 'boxes' })).toEqual({ results: [{ name: 'Stock', error: expect.stringContaining('could not be read') }] });
  cleanup();
  expect((await run('on_screen')).screen).not.toHaveProperty('results');
});

// Rule: QAP-C31
it('marks a button on the result in view that has it, by its name or the ref it gave, and presses none', async () => {
  await stand({ Far: -900, Orders: 10, Stock: 300 });
  expect(await run('ready_button', { name: 'by month' })).toMatchObject({ marked: true, ready: false, button: { name: 'By month', about: 'Stock', inResult: true } });
  expect((page.markButton.mock.calls[0][0] as HTMLIFrameElement).title).toBe('Stock');
  const none = await run('ready_button', { name: 'nothing like it' });
  const { ref } = none.buttons.find((b: { name: string }) => b.name === 'Show the rest');
  expect(await run('ready_button', { ref })).toMatchObject({ marked: true, button: { about: 'Orders' } });
});

// Rule: MSF-SC13
it('reads the screen that the server names for its tool, and marks a button there, as it does with one an admin attached', async () => {
  const { container } = render(<main><ToolScreen tool={{ ...call('c1', 'Orders'), screen: { uri: 'ui://acme/orders', input: {} } }} /></main>);
  await waitFor(() => expect(container.querySelector('iframe')).not.toBeNull());
  container.querySelector('iframe')!.getBoundingClientRect = () => ({ top: 10, bottom: 210, height: 200, left: 0, right: 400, width: 400 }) as DOMRect;
  page.readPage.mockResolvedValue({ lines: [{ text: 'Paper, 40 boxes', inView: true }], cut: false });
  page.buttonsIn.mockResolvedValue([{ no: 0, name: 'Show the rest', disabled: false }]);
  expect((await run('on_screen')).screen.results).toEqual([{ name: 'Orders', words: expect.objectContaining({ inView: 'Paper, 40 boxes' }) }]);
  expect(await run('ready_button', { name: 'show the rest' })).toMatchObject({ marked: true, button: { about: 'Orders', inResult: true } });
});
