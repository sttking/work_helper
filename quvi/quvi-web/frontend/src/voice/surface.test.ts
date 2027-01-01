// invariant - the voice reaches the app that is on the screen now and no other: a tool of the app the person left does nothing.
// Rule: QAP-C21
import { beforeEach, expect, it, vi } from 'vitest';
import { offerCanvas } from '../screen/canvas';
import { tellScreen } from '../screen/situation';
import * as reloading from '../screen/reload';
import type { Page } from './page';
import { Surface } from './surface';

const places = vi.hoisted(() => ({ goTo: vi.fn(), listedOn: vi.fn(async () => null) }));
vi.mock('../screen/places', () => ({ ...places, addressNow: () => window.location.pathname, PLACES: ['app', 'settings'] }));

const app = (id: string, call = vi.fn(async () => ({ content: [{ type: 'text' as const, text: `${id} did it` }], isError: false }))) => {
  const tools = { list: async () => [{ name: `${id}_filter`, description: '', inputSchema: { type: 'object' } }], call };
  return { call, page: { id, name: id, state: () => ({ structuredContent: { app: id } }), tools: () => tools } as unknown as Page };
};
let surface: Surface;
beforeEach(() => { surface = new Surface({ tell: vi.fn(), idle: () => true, leave: () => false, onWalk: vi.fn(), onStep: vi.fn() }); });

it('gives a model the tools of the app before the person, and those that reach whatever comes after it', async () => {
  surface.show(app('sales').page);
  expect((await surface.tools()).map((t) => t.name)).toEqual(['on_screen', 'use_screen', 'open_screen', 'work_canvas', 'read_cards', 'work_card', 'act_on_screen', 'ready_button', 'walk_through', 'sales_filter']);
});

it('does nothing in an app the person has left, and says what the one they see now offers', async () => {
  const [sales, stock] = [app('sales'), app('stock')];
  surface.show(sales.page);
  await surface.tools();
  surface.show(stock.page);
  const { result } = await surface.run('sales_filter', { month: 3 }) as { result: { error: string; tools: string[] } };
  expect(result.error).toContain('stock');
  expect(result.tools[0]).toContain('stock_filter');
  expect([sales.call, stock.call].every((c) => c.mock.calls.length === 0)).toBe(true);

  await surface.run('use_screen', { tool: 'stock_filter', arguments: '{"month":3}' });
  expect(stock.call).toHaveBeenCalledWith('stock_filter', { month: 3 }, expect.anything());
  expect(await surface.run('on_screen', {})).toMatchObject({ result: { app: { shows: '{"app":"stock"}' } } });
  surface.show(null);
  expect(await surface.run('use_screen', { tool: 'stock_filter', arguments: '{}' })).toMatchObject({ result: { error: expect.any(String) } });
  expect(await surface.run('on_screen', {})).not.toHaveProperty('result.app');
});

it('gives what the app it was taken to offers, once that app stands', async () => {
  const [sales, stock] = [app('sales'), app('stock')];
  surface.show(sales.page);
  await surface.tools();
  places.goTo.mockImplementation(async () => {
    window.history.replaceState(null, '', '/app/stock');
    setTimeout(() => surface.show(stock.page), 200);
    return { kind: 'moved', path: '/app/stock' };
  });
  const { result } = await surface.run('open_screen', { place: 'app', name: 'stock' }) as { result: { moved: boolean; app: { tools: string[] } } };
  expect(result.moved).toBe(true);
  expect(result.app.tools[0]).toContain('stock_filter');
});

it('waits for an app to stand, and for no other screen, when it takes the person back', async () => {
  window.history.replaceState(null, '', '/apps');
  places.goTo.mockImplementation(async () => {
    window.history.replaceState(null, '', '/session/s1');
    return { kind: 'moved', path: '/session/s1' };
  });
  const from = performance.now();
  expect(await surface.run('open_screen', { place: 'back' })).toMatchObject({ outcome: 'moved', result: { moved: true } });
  expect(performance.now() - from).toBeLessThan(2_000);
});

it('says that nobody was moved when the same screen still stands, and why', async () => {
  window.history.replaceState(null, '', '/apps');
  places.goTo.mockResolvedValue({ kind: 'there', path: '/apps' });
  expect(await surface.run('open_screen', { place: 'explore' })).toMatchObject({ outcome: 'there', result: { moved: false, screen: {}, next: expect.stringContaining('already') } });
  // Taken there, and sent back by that screen.
  places.goTo.mockResolvedValue({ kind: 'moved', path: '/servers' });
  expect(await surface.run('open_screen', { place: 'servers' })).toMatchObject({ outcome: 'stayed', result: { moved: false, error: expect.any(String) } });
});

// incident 2026-12-29 - "change the model setting" opened the settings screen, though the agent has a tool for it: the place was called just "settings".
it('calls the settings screen a screen, and opens it by that name', async () => {
  const open = (await surface.tools()).find((t) => t.name === 'open_screen')!;
  expect((open.parameters as { properties: { place: { enum: string[] } } }).properties.place.enum).toEqual(['app', 'settings_screen']);
  places.goTo.mockResolvedValue({ kind: 'not-offered' });
  await surface.run('open_screen', { place: 'settings_screen' });
  expect(places.goTo).toHaveBeenLastCalledWith('settings', '', '');
});

it('may settle in the same turn which card was meant, since nothing was moved yet', async () => {
  vi.spyOn(document, 'hasFocus').mockReturnValue(true);
  document.body.innerHTML = '<main><article><h3>Raise the limit</h3><button>Delete</button></article></main>';
  surface.spokenTo();
  const told = await surface.run('ready_button', { name: 'delete', about: 'more for all' }) as { result: { buttons: { ref: string }[] } };
  expect(told).toMatchObject({ outcome: 'none', result: { ready: false } });
  const { ref } = told.result.buttons[0];
  expect(await surface.run('ready_button', { ref })).toMatchObject({ outcome: 'ok', result: { ready: true } });
  expect(await surface.run('ready_button', { ref })).toMatchObject({ outcome: 'not-offered' });
  surface.close();
  document.body.replaceChildren();
});

it('moves the focus only on words the person has just said, once for each time', async () => {
  vi.spyOn(document, 'hasFocus').mockReturnValue(true);
  document.body.innerHTML = '<main><button>Delete</button></main>';
  expect(await surface.run('ready_button', { name: 'delete' })).toMatchObject({ outcome: 'not-offered', result: { ready: false } });
  expect(document.activeElement).toBe(document.body);
  surface.spokenTo();
  expect(await surface.run('ready_button', { name: 'delete' })).toMatchObject({ outcome: 'ok', result: { ready: true, button: { name: 'Delete' } } });
  expect(document.activeElement?.textContent).toBe('Delete');
  expect(await surface.run('ready_button', { name: 'delete' })).toMatchObject({ outcome: 'not-offered' });
  surface.close();
  expect(document.querySelector('[data-ready]')).toBeNull();
  document.body.replaceChildren();
});

it('moves no focus on words said more than a minute ago, whatever they were about', async () => {
  vi.spyOn(document, 'hasFocus').mockReturnValue(true);
  document.body.innerHTML = '<main><button>Approve</button></main>';
  const now = vi.spyOn(performance, 'now').mockReturnValue(1_000);
  surface.spokenTo();
  now.mockReturnValue(61_001);
  const late = await surface.run('ready_button', { name: 'approve' });
  const focused = document.activeElement;
  const marked = document.querySelector('[data-ready]');
  now.mockRestore();
  expect(late).toMatchObject({ outcome: 'not-offered', result: { ready: false } });
  expect([focused, marked]).toEqual([document.body, null]);
  surface.close();
  document.body.replaceChildren();
});

it('says that the Canvas was closed only when it is', async () => {
  expect(await surface.run('work_canvas', { action: 'close' })).toMatchObject({ outcome: 'none', result: { done: false } });
  let outcome: 'ok' | 'stayed' = 'stayed';
  const gone = offerCanvas(async () => ({ outcome, open: outcome === 'stayed', tabs: ['a.html'] }));
  expect(await surface.run('work_canvas', { action: 'close' })).toMatchObject({ outcome: 'stayed', result: { done: false, open: true, next: expect.stringContaining('did not work') } });
  outcome = 'ok';
  expect(await surface.run('work_canvas', { action: 'close' })).toEqual({ outcome: 'ok', mustSpeak: true, result: { done: true, open: false, tabs: ['a.html'] } });
  gone();
});

it('scrolls the Canvas the way it was told, and does not take a scroll of the conversation for one of the Canvas', async () => {
  const scroll = (to?: string) => surface.run('work_canvas', { action: 'scroll', to });
  expect(await scroll('down')).toMatchObject({ outcome: 'none', result: { done: false } });
  let outcome: 'ok' | 'at-end' = 'ok';
  const asked = vi.fn(async () => ({ outcome, open: true, tabs: ['a.html'], front: 'a.html' }));
  const gone = offerCanvas(asked);
  expect(await scroll('sideways')).toMatchObject({ outcome: 'bad-value', result: { done: false } });
  expect(asked).not.toHaveBeenCalled();
  expect(await scroll('bottom')).toMatchObject({ outcome: 'ok', result: { done: true, front: 'a.html' } });
  expect(asked).toHaveBeenLastCalledWith('scroll', 'bottom');
  outcome = 'at-end';
  expect(await scroll('bottom')).toMatchObject({ outcome: 'at-end', result: { done: false, next: expect.stringContaining('Nothing moved') } });
  gone();

  document.body.innerHTML = '<main><div class="chat-message-area" style="overflow-y: auto"></div></main>';
  const box = document.querySelector('.chat-message-area')!;
  Object.defineProperties(box, { scrollHeight: { value: 900 }, clientHeight: { value: 100 }, clientWidth: { value: 100 } });
  const told = tellScreen(() => ({ canvas: { open: true, tabs: ['a.html'] } }));
  const hint = expect.stringContaining('work_canvas');
  expect(await surface.run('act_on_screen', { action: 'scroll', value: 'down' })).toMatchObject({ result: { ok: true, scrolled: 'conversation', next: hint } });
  expect(await surface.run('act_on_screen', { action: 'scroll', value: 'top' })).toMatchObject({ result: { ok: true } });
  expect(await surface.run('act_on_screen', { action: 'scroll', value: 'top' })).toMatchObject({ outcome: 'at-end', result: { ok: false, next: hint } });
  told();
  expect((await surface.run('act_on_screen', { action: 'scroll', value: 'down' })).result).not.toHaveProperty('next');
  document.body.replaceChildren();
});

it('answers when the screen fails under its hand, so that the tools after it still run', async () => {
  document.body.innerHTML = '<main><button data-looks>Next</button></main>';
  document.querySelector('button')!.click = () => { throw new Error('broken'); };
  const { result } = await surface.run('on_screen', {}) as { result: { screen: { items: { ref: string }[] } } };
  expect(await surface.run('act_on_screen', { action: 'press', ref: result.screen.items[0].ref })).toMatchObject({ result: { ok: false } });
  document.body.replaceChildren();
});

it('loads the page anew once it was said, on words just spoken, and not when somebody speaks before', async () => {
  const go = vi.fn();
  vi.spyOn(reloading, 'reload').mockResolvedValue({ kind: 'ready', go });
  const asks = () => surface.run('act_on_screen', { action: 'reload' });
  expect(await asks()).toMatchObject({ outcome: 'not-offered', result: { ok: false } });
  surface.spokenTo();
  expect(await asks()).toMatchObject({ result: { ok: true, reloads: true } });
  expect(await asks()).toMatchObject({ outcome: 'not-offered' });
  expect(go).not.toHaveBeenCalled();
  surface.spokenTo();
  expect([surface.leavesPage('said'), go.mock.calls.length]).toEqual([false, 0]);
  await asks();
  expect([surface.leavesPage('nothing'), surface.leavesPage('said'), go.mock.calls.length]).toEqual([false, false, 0]);
  surface.spokenTo();
  await asks();
  expect([surface.leavesPage('said'), surface.leavesPage('said'), go.mock.calls.length]).toEqual([true, false, 1]);
});
