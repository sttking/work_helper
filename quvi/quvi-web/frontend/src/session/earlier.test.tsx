// property: a long conversation shows its latest words from the first page alone — before the rest of it was asked for, and with the
// rest never answering. invariant: what was left out comes after, stands before what was there, and an entry that changed
// meanwhile stands once, in its first place, as it is now.
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { applyEvent, emptySession, prependEarlier, type SessionState } from './reducer';
import { SessionScreen } from './SessionScreen';
import type { StreamEvent } from './types';

const turn = (i: number): StreamEvent[] => [
  { seq: 10 * i + 1, type: 'workflow.started', workflowId: `t${i}` },
  { seq: 10 * i + 2, type: 'message.completed', workflowId: `t${i}`, message: { type: 'userMessage', id: `u${i}`, text: `question ${i}` } },
  { seq: 10 * i + 3, type: 'message.completed', workflowId: `t${i}`, message: { type: 'agentMessage', id: `a${i}`, text: `answer ${i}` } },
  { seq: 10 * i + 4, type: 'workflow.completed', workflowId: `t${i}`, status: 'completed' },
] as StreamEvent[];
const turns = (from: number, end: number) => Array.from({ length: end - from }, (_, i) => turn(from + i)).flat();
const opening = (from: number, end: number): StreamEvent[] => [
  { seq: 10 * from, type: 'history.earlier' }, ...turns(from, end), { seq: 10 * end, type: 'session.updated', state: 'idle' }] as StreamEvent[];

describe('on the screen', () => {
  let pages: { url: string; answer: (body: unknown) => void }[];
  let asked: Headers;

  beforeEach(() => {
    pages = [];
    vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
      if (url.includes('/events?')) return new Promise<Response>((resolve) => { pages.push({ url, answer: (b) => resolve(new Response(JSON.stringify(b))) }); });
      if (!url.endsWith('/stream')) return new Response('{}', { status: 200 });
      asked = new Headers(init?.headers);
      return new Response(new ReadableStream<Uint8Array>({
        start(controller) { opening(20, 25).forEach((e) => controller.enqueue(new TextEncoder().encode(`data: ${JSON.stringify(e)}\n\n`))); },
      }), { status: 200 });
    }));
  });
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });
  const questions = () => [...document.querySelectorAll('.message-user-bubble')].map((el) => Number(/\d+/.exec(el.textContent ?? '')![0]));

  test('the latest turns stand while the earlier ones are still on their way, and those come page by page', async () => {
    render(<SessionScreen id="long" />);
    expect(await screen.findByText('answer 24')).toBeTruthy();
    expect(Number(asked.get('Quring-Recent-Turns'))).toBeGreaterThan(0);
    expect(questions()).toEqual([20, 21, 22, 23, 24]);

    await waitFor(() => expect(pages).toHaveLength(1));
    expect(pages[0].url).toContain('upTo=200&');
    await act(async () => pages[0].answer({ events: turns(10, 20), earlier: 100 }));
    await waitFor(() => expect(pages).toHaveLength(2));
    expect(pages[1].url).toContain('upTo=100&');
    // What came is not drawn until the person goes up or searches — then all of it is there.
    expect(questions()).toEqual([20, 21, 22, 23, 24]);
    await act(async () => pages[1].answer({ events: turns(0, 10) }));
    await act(async () => { fireEvent.keyDown(window, { key: 'f', code: 'KeyF', ctrlKey: true }); });
    expect(questions()).toEqual(Array.from({ length: 25 }, (_, i) => i));
    expect(pages).toHaveLength(2);
  });

  // incident (#13067): the earlier pages that come by themselves right after opening were taken for something new, and the list went
  // down smoothly after every late layout.
  test('earlier pages do not make late layout something to go down to smoothly', async () => {
    const VIEW = 600;
    let height = 3000;
    let top = 0;
    const observers: { told: ResizeObserverCallback; on: Element[] }[] = [];
    vi.stubGlobal('ResizeObserver', class {
      on: Element[] = [];
      constructor(told: ResizeObserverCallback) { observers.push({ told, on: this.on }); }
      observe(el: Element) { this.on.push(el); }
      unobserve() {}
      disconnect() { this.on.length = 0; }
    });
    vi.stubGlobal('matchMedia', () => ({ matches: false, addEventListener() {}, removeEventListener() {} }));
    vi.spyOn(HTMLElement.prototype, 'clientHeight', 'get').mockReturnValue(VIEW);
    vi.spyOn(HTMLElement.prototype, 'scrollHeight', 'get').mockImplementation(() => height);
    vi.spyOn(Element.prototype, 'scrollTop', 'get').mockImplementation(() => top);
    vi.spyOn(Element.prototype, 'scrollTop', 'set').mockImplementation((to: number) => { top = Math.max(0, Math.min(to, height - VIEW)); });
    try {
      render(<SessionScreen id="long-late" />);
      await screen.findByText('answer 24');
      await waitFor(() => expect(pages).toHaveLength(1));
      await act(async () => pages[0].answer({ events: turns(10, 20), earlier: 100 }));
      await waitFor(() => expect(pages).toHaveLength(2));
      expect(top).toBe(height - VIEW);

      // The list and what it holds are watched by one observer; only what it holds grew.
      const row = document.querySelector('[data-row]')!;
      const list = observers.filter(({ on }) => on.length === 2 && on[1].contains(on[0]) && on[0].contains(row));
      expect(list).toHaveLength(1);
      height += 80;
      act(() => list[0].told([{ target: list[0].on[0] } as ResizeObserverEntry], {} as ResizeObserver));
      expect(top).toBe(height - VIEW);
    } finally {
      vi.restoreAllMocks();
    }
  });
});

describe('joining a page', () => {
  const fold = (events: StreamEvent[], from: SessionState = emptySession) => events.reduce((s, e) => applyEvent(s, e, 0), from);
  const ids = (s: SessionState) => s.entries.map((r) => r.entry.id);
  const whole = fold(turns(0, 6));

  test('the pages make the conversation the whole replay makes', () => {
    const joined = prependEarlier(prependEarlier(fold(opening(4, 6)), turns(2, 4), 20, 0), turns(0, 2), undefined, 0);
    expect(joined.entries).toEqual(whole.entries);
    expect(joined.earlier).toBeUndefined();
  });

  test('an entry that changed after its page was left out stands once, where it began, as it is now', () => {
    const changed = { seq: 70, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'changed' } } as StreamEvent;
    const joined = prependEarlier(fold([...opening(4, 6), changed]), turns(0, 4), undefined, 0);
    expect(ids(joined)).toEqual(ids(whole));
    expect((joined.entries[3].entry as { text: string }).text).toBe('changed');
  });

  test('words taken back before they came are folded when they come', () => {
    const cut = { seq: 70, type: 'messages.retracted', entryId: 'u3', workflowIds: ['t3', 't4', 't5'] } as StreamEvent;
    const joined = prependEarlier(fold([...opening(4, 6), cut]), turns(0, 4), undefined, 0);
    const retracted = joined.entries.filter((r) => (r.entry as { retracted?: boolean }).retracted).map((r) => r.entry.id);
    expect(retracted).toEqual(['u3', 'a3', 'u4', 'a4', 'u5', 'a5']);
  });

  test('words said without the agent after the taking back stay, and those said before it are folded', () => {
    const posted = (seq: number, id: string) => ({ seq, type: 'message.completed', message: { type: 'userMessage', id, text: id } }) as StreamEvent;
    const cut = { seq: 71, type: 'messages.retracted', entryId: 'u1', workflowIds: ['t1', 't2', 't3', 't4', 't5'] } as StreamEvent;
    const late = [posted(70, 'below'), cut, posted(72, 'after'), ...turn(8)];
    const early = [...turns(0, 3), posted(29, 'between')];
    const gone = (s: SessionState) => s.entries.filter((r) => (r.entry as { retracted?: boolean }).retracted).map((r) => r.entry.id);
    const all = fold([...early, ...turns(3, 6), ...late]);
    const opened = fold([...opening(4, 6).slice(0, -1), ...late]);
    // The word taken back comes with the second page, so the first one is joined while it is still missing.
    const joined = prependEarlier(prependEarlier(opened, [...turn(2), posted(29, 'between'), ...turn(3)], 20, 0), turns(0, 2), undefined, 0);
    expect(gone(joined)).toEqual(gone(all));
    expect(gone(joined)).toEqual(expect.arrayContaining(['between', 'below']));
    expect(gone(joined)).not.toContain('after');
    expect(ids(joined)).toEqual(ids(all));
  });
});
