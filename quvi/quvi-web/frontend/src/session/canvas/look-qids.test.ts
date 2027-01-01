// @vitest-environment jsdom
// Purpose: regression — with the page's real script, a step after a call still reaches the element the last answer named by a temporary
// qid, and a step that fails before a call stops the rest and answers the screen as it is. The voice scrolls the page the same way and is
// told when nothing moved. No step is done once the agent's wait is over. A control inside a row, a list item, a heading or a line of text
// is reached by a qid of its own. A link the page handles itself is a step done, and one that would load another document is not followed.
// Rule: CW-I25, QAP-C29
import { beforeEach, expect, test, vi } from 'vitest';
import { REPORT_CONTROL_SCRIPT } from '@vendor/chat-js/chat/report-control.js';
import { performLook, scrollPage } from './look';

const page = vi.hoisted(() => ({
  qids: new Set<string>(), waiting: new Map<string, (d: unknown) => void>(), deliver: (_: unknown): void => undefined, called: 0,
}));
vi.mock('./canvas-iframe', () => ({
  canvasHost: () => ({ modelContext: null, tools: {
    list: async () => [], call: async () => { page.called++; return { content: [], isError: false }; } } }),
  canvasIframeQids: () => page.qids, setCanvasIframeQids: (_: unknown, qids: Set<string>) => { page.qids = qids; },
  controlCanvasIframe: (_: unknown, msg: { requestId: string }) => new Promise((resolve) => {
    page.waiting.set(msg.requestId, resolve);
    page.deliver(msg);
  }),
}));

const frame = { getBoundingClientRect: () => ({ width: 10, height: 10 }) } as unknown as HTMLIFrameElement;
let asked = 0;
const control = async (actions: Record<string, unknown>[]) => {
  const result = await performLook({ type: 'canvasLook', id: `k${asked++}`, mode: 'control', actions, state: 'open' },
    { tabs: () => [], isOpen: () => true, arrived: async () => undefined, change: async () => null, openPage: () => 'outputs/a.html', visibleFrame: () => frame, readPage: async () => '', readBoard: async () => '', sessionId: 'c' });
  if (!result.ok) throw new Error(result.reason);
  return result.shape as { actions: Record<string, unknown>[]; elements: { qid: string; role: string; value?: string; count?: number }[] };
};
const set = (qid: string) => ({ action: 'set_value', qid, value: 'x' });
const CALL = { action: 'call', tool: 'show', args: {} };

beforeEach(() => {
  page.called = 0;
  document.body.innerHTML = '<input><input>';
  // jsdom 은 배치를 하지 않는다 — 모든 요소가 보이는 것으로 둔다.
  vi.spyOn(Element.prototype, 'getBoundingClientRect').mockReturnValue({ left: 0, top: 0, right: 50, bottom: 20, width: 50, height: 20 } as DOMRect);
  document.elementFromPoint = () => document.body;
  (window as any).__qvBridge = {
    send: (m: { requestId: string }) => page.waiting.get(m.requestId)?.(m), on: (f: (d: unknown) => void) => { page.deliver = f; },
  };
  new Function(REPORT_CONTROL_SCRIPT.replace(/^<script>|<\/script>$/g, ''))();
});

test('a step after a call reaches the element the last answer named by a temporary qid', async () => {
  const [a, b] = (await control([])).elements.map((e) => e.qid);
  const shape = await control([set(a), CALL, set(b)]);
  expect(shape.actions.map((s) => s.ok)).toEqual([true, true, true]);
  expect(shape.elements.map((e) => e.value)).toEqual(['x', 'x']);
  // 답에 실린 새 qid 로 다음 호출이 이어진다.
  expect((await control([set(shape.elements[0].qid)])).actions).toMatchObject([{ ok: true }]);
}, 20_000);

test('a step that fails before a call stops the rest and the screen is still read', async () => {
  document.querySelector('input')!.disabled = true;
  const [a, b] = (await control([])).elements.map((e) => e.qid);
  const shape = await control([set(a), CALL, set(b)]);
  expect(shape.actions.map((s) => s.reason)).toEqual(['disabled', 'not-done', 'not-done']);
  expect(shape.elements).toHaveLength(2);
  expect(page.called).toBe(0);
}, 20_000);

test('the page does no step once the wait for its answer is over', async () => {
  const real = Date.now;
  let passed = 0;
  vi.spyOn(Date, 'now').mockImplementation(() => real() + passed);
  const pressed: string[] = [];
  const onKey = (e: KeyboardEvent) => { pressed.push(e.key); passed = 60_000; };
  document.addEventListener('keydown', onKey);
  await new Promise((resolve) => {
    page.waiting.set('late', resolve);
    page.deliver({ type: 'report-control', requestId: 'late', limits: { settleMs: 1000, replyMs: 30_000 },
      steps: [{ action: 'key', key: 'a' }, { action: 'key', key: 'b' }] });
  });
  document.removeEventListener('keydown', onKey);
  vi.mocked(Date.now).mockRestore();
  expect(pressed).toEqual(['a']);
}, 20_000);

test('a control inside a row, a list item, a heading or a line of text has a qid of its own, and only rows without one are folded', async () => {
  document.body.innerHTML = `<table><tbody>${'<tr><td>a</td><td><input></td></tr>'.repeat(3)}</tbody></table>
    <table><tbody>${'<tr><td>b</td></tr>'.repeat(3)}</tbody></table>
    <ul><li><a href="#m">Menu</a></li></ul><h2><button>Open</button></h2><p>See <a href="#d">details</a></p>`;
  // jsdom 에는 배치 수집기가 없다 — 글줄 판정만 세운다.
  (window as any).__qvBridge.layout = { hidden: () => false, inlineOnly: (el: Element) => el.tagName === 'P' };
  const { elements } = await control([]);
  expect(elements.map((e) => e.role)).toEqual(
    ['row', 'field', 'row', 'field', 'row', 'field', 'row', 'item', 'link', 'heading', 'button', 'text', 'link']);
  expect(elements[6].count).toBe(3);
  const after = await control([set(elements[3].qid)]);
  expect(after.actions).toMatchObject([{ ok: true }]);
  expect([...document.querySelectorAll('input')].map((i) => i.value)).toEqual(['', 'x', '']);
}, 20_000);

test('the voice scrolls the page by a screen or to its end, and is told when it stood there already', async () => {
  document.body.innerHTML = '<div style="overflow-y: auto"><input></div>';
  const box = document.querySelector('div')!;
  let top = 0;
  Object.defineProperties(box, { scrollHeight: { value: 1000 }, clientHeight: { value: 200 },
    scrollTop: { get: () => top, set: (to: number) => { top = Math.min(800, Math.max(0, to)); } } });
  const [before] = (await control([])).elements.map((e) => e.qid);
  expect(await scrollPage(frame, 'down')).toBe('ok');
  expect(top).toBe(170);
  // 굴린 것은 에이전트가 쥔 qid 를 바꾸지 않는다.
  expect((await control([set(before)])).actions).toMatchObject([{ ok: true }]);
  expect(await scrollPage(frame, 'bottom')).toBe('ok');
  expect(await scrollPage(frame, 'down')).toBe('at-end');
  // 못 굴린 답은 qid 를 새로 매긴다.
  expect([...page.qids].length).toBeGreaterThan(0);
  expect((await control([set([...page.qids][0])])).actions).toMatchObject([{ ok: true }]);
  expect(await scrollPage(frame, 'top')).toBe('ok');
  expect(top).toBe(0);
}, 20_000);

test('a link the page handles is done, and one that would load another document is not followed', async () => {
  // vitest's window is not the one jsdom's events are sent through, and an event takes only that one as its view.
  const view = (globalThis as any).jsdom.window as Window;
  (view as any).__qvBridge = (window as any).__qvBridge;
  new Function('window', REPORT_CONTROL_SCRIPT.replace(/^<script>|<\/script>$/g, ''))(view);
  const press = async (link: string, handle?: (e: Event) => void) => {
    document.body.innerHTML = link;
    const a = document.querySelector('a')!;
    let ran = 0;
    let prevented = false;
    a.addEventListener('click', (e) => { ran++; handle?.(e); });
    const seen = (e: Event) => queueMicrotask(() => { prevented = e.defaultPrevented; });
    view.addEventListener('click', seen, true);
    const [qid] = (await control([])).elements.map((e) => e.qid);
    const [step] = (await control([{ action: 'click', qid }])).actions;
    view.removeEventListener('click', seen, true);
    expect(ran).toBe(1);
    return { did: step.ok ? 'ok' : step.reason, prevented };
  };
  const done = { did: 'ok', prevented: true };
  const native = { did: 'ok', prevented: false };
  const held = { did: 'would-navigate', prevented: true };
  const page = '<a href="other.html">Tab</a>';

  expect(await press('<a href="javascript:void(0)">Tab</a>')).toEqual(native);
  expect(await press('<a href="#part">Tab</a>')).toEqual(native);
  expect(await press(page, (e) => e.preventDefault())).toEqual(done);
  expect(await press(page, (e) => { e.stopPropagation(); e.preventDefault(); })).toEqual(done);
  expect(await press(page, (e) => { e.stopImmediatePropagation(); e.preventDefault(); })).toEqual(done);
  expect(await press('<a href="other.html" onclick="return false">Tab</a>')).toEqual(done);

  expect(await press(page)).toEqual(held);
  expect(await press(page, (e) => e.stopPropagation())).toEqual(held);
  expect(await press(page, (e) => e.stopImmediatePropagation())).toEqual(held);
  expect(await press('<a href="">Tab</a>')).toEqual(held);
  // The host's own script takes a new-tab link before the page does.
  const host = (e: Event) => e.preventDefault();
  document.addEventListener('click', host, true);
  expect(await press('<a href="https://example.com/" target="_blank">Tab</a>')).toEqual(held);
  document.removeEventListener('click', host, true);
}, 60_000);
