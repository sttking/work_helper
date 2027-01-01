// incident (2026-12-28): while the agent answered, each word, answer and piece of work that came took every card of that turn away from
// where it stood and put it at the end of the turn.
// invariant — a card stands where its work was handed over, under that call, and stays there: the answer and whatever else comes in the turn
// go below it, also when the turn ends, when the conversation is opened again, and when the list of work comes in another order.
// incident (2026-12-28): coming back from another conversation, cards came in after the words and pushed the conversation.
// invariant — the default chat comes back with its cards and its words in one drawing, also those of work opened meanwhile.
// invariant — loaded anew, words that arrive before the list of work wait for it and stand together with the cards, but only for a moment: a
// list that never comes does not keep the words away.
// Rule: SBS-C5
import { act, cleanup, render, renderHook, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import { resetSessionNews, setSessionNews } from '../shell/home';
import { replayed } from './replayed';
import { SessionScreen } from './SessionScreen';
import type { SessionSummary, StreamEvent, SubSession } from './types';
import { useSubSessions, useWorksKept } from './Work';
import { taken, testStream } from './testStream';

// A screen left while its turn runs is followed on (screen.test.ts); here that would read the next test's stream.
vi.mock('../screen/looks', async (original) => ({ ...(await original<object>()), followScreenLooks: vi.fn() }));

let push: ((event: StreamEvent) => void) | undefined;
let subs: SubSession[];
let unanswered: boolean;
let seq: number;
let chat: string;

beforeEach(() => {
  push = undefined;
  subs = [];
  unanswered = false;
  seq = 0;
  chat = 'chat';
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'on' } } as unknown as SettingsResponse);
  setSessionNews({ defaultChatId: 'chat', defaultChatUnread: false, workUnread: false });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) {
      return new Response(testStream((controller) => { push = (e) => controller.enqueue(new TextEncoder().encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`)); }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (unanswered && /\/sessions\/chat(\/sub-sessions)?$/.test(url)) return new Promise<Response>(() => undefined);
    return new Response(JSON.stringify(url.endsWith('/sub-sessions') ? { items: subs } : {}), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'off' } } as unknown as SettingsResponse);
  resetSessionNews();
  vi.unstubAllGlobals();
});

const at = (type: string, more: object) => ({ seq: ++seq, type, workflowId: 't1', ...more }) as StreamEvent;
const says = (id: string, text: string) => at('message.completed', { message: { type: 'agentMessage', id, text } });
const asks = (id: string, text: string) => at('message.completed', { message: { type: 'userMessage', id, text, joined: true } });
const opens = (id: string, task: string, more: object = {}) => at('node.completed', { node: { type: 'toolCall', id, name: 'EditSessions', state: 'ok',
  input: JSON.stringify({ operation: 'open', title: task, task, goal: 'g' }), ...more } });
const work = (id: string, task: string, more: Partial<SubSession> = {}): SubSession =>
  ({ id, title: task, task, state: 'running', updatedAt: 1, parentSessionId: 'chat', openedByWorkflowId: 't1', ...more });

/** 대화를 위에서 아래로 — 사람의 말, 답, 카드. */
const lines = () => [...document.querySelectorAll('.message-user, .message-agent, .work-card')]
  .filter((el) => !(el as HTMLElement).dataset.testid?.includes('thinking'))
  .map((el) => el.classList.contains('work-card') ? `[${el.querySelector('.work-card__title')!.textContent}]` : /[a-z]+\d/.exec(el.textContent ?? '')?.[0]);
const send = async (...events: StreamEvent[]) => { await act(async () => { events.forEach((e) => push!(e)); await taken(); }); };
const listed = async (...works: SubSession[]) => {
  subs = works;
  act(() => { window.dispatchEvent(new Event('quvi:sessions-changed')); });
  await waitFor(() => works.forEach((w) => expect(screen.getByTestId(`work-card-${w.id}`)).toBeTruthy()));
};

const start = () => [at('workflow.started', {}), at('message.completed', { message: { type: 'userMessage', id: 'u1', text: 'ask1' } })];
async function open(...events: StreamEvent[]) {
  render(<SessionScreen id={chat} />);
  await waitFor(() => expect(push).toBeDefined());
  await act(async () => { replayed(events).forEach((e) => push!(e)); await taken(); });
}
const read = () => lines().join(' ');
/** Until the list read while away is the one kept — nothing on a screen shows it, so a reader that gets no answer of its own looks. */
async function keptWhileAway(...ids: string[]) {
  answering(never, never);
  await waitFor(() => {
    const { result, unmount } = renderHook(() => useSubSessions('chat', 0));
    const kept = result.current?.map((w) => w.id);
    unmount();
    expect(kept).toEqual(ids);
  });
}

test('a card stays where it stood while words, answers and other work come, and after the turn', async () => {
  await open(...start());
  await send(opens('c1', 'work1'));
  await listed(work('s1', 'work1'));
  expect(read()).toBe('ask1 [work1]');
  const card = screen.getByTestId('work-card-s1');
  const next = async (expected: string, ...events: StreamEvent[]) => {
    await send(...events);
    expect(read()).toBe(expected);
    expect(screen.getByTestId('work-card-s1')).toBe(card);
  };

  await next('ask1 [work1] done1', says('a1', 'done1'));
  await next('ask1 [work1] done1 ask2', asks('u2', 'ask2'));
  await next('ask1 [work1] done1 ask2', opens('c2', 'work2'));
  await listed(work('s2', 'work2'), work('s1', 'work1'));
  await next('ask1 [work1] done1 ask2 [work2]');
  await next('ask1 [work1] done1 ask2 [work2] done2', says('a2', 'done2'));
  await next('ask1 [work1] done1 ask2 [work2] done2 ask3', asks('u3', 'ask3'));
  await next('ask1 [work1] done1 ask2 [work2] done2 ask3 done3', says('a3', 'done3'), at('workflow.completed', { status: 'completed' }));
});

const twoAnswers = () => [...start(), opens('c1', 'work1'), says('a1', 'done1'), asks('u2', 'ask2'), opens('c2', 'work2'), says('a2', 'done2'),
  asks('u3', 'ask3'), says('a3', 'done3'), at('workflow.completed', { status: 'completed' })];

test('a conversation opened again has each card where its work was handed over', async () => {
  subs = [work('s2', 'work2'), work('s1', 'work1')];
  await open(...twoAnswers());
  await screen.findByTestId('work-card-s1');
  expect(read()).toBe('ask1 [work1] done1 ask2 [work2] done2 ask3 done3');
});

test('cards of work handed over in a row stand together in that order, whichever moved last', async () => {
  await open(...start(), opens('c1', 'work1'), opens('c2', 'work2'), says('a1', 'done1'));
  await listed(work('s1', 'work1'), work('s2', 'work2'));
  expect(read()).toBe('ask1 [work1] [work2] done1');
  await listed(work('s2', 'work2', { state: 'idle', status: 'completed' }), work('s1', 'work1'));
  await waitFor(() => expect(screen.getByTestId('work-card-s2').textContent).toContain('Done'));
  expect(read()).toBe('ask1 [work1] [work2] done1');
});

test('what the agent does after handing work over is written below the card, and work handed over next to it joins it', async () => {
  const other = (id: string, name: string) => at('node.completed', { node: { type: 'toolCall', id, name, state: 'ok' } });
  const all = () => [...document.querySelectorAll('.tool-trace__text, .work-card')]
    .map((el) => el.classList.contains('work-card') ? `[${el.querySelector('.work-card__title')!.textContent}]` : /Read\w+|Edit\w+|Run\w+/.exec(el.textContent ?? '')?.[0]).join(' ');
  await open(...start(), other('r1', 'ReadSessions'), opens('c1', 'work1'));
  await listed(work('s1', 'work1'));
  expect(all()).toBe('ReadSessions [work1]');
  const card = screen.getByTestId('work-card-s1');
  await send(opens('c2', 'work2'));
  expect(all()).toBe('ReadSessions [work1]');
  await listed(work('s2', 'work2'), work('s1', 'work1'));
  await send(other('r2', 'RunQuery'), opens('c3', 'work3'));
  expect(all()).toBe('ReadSessions [work1] [work2] RunQuery');
  await listed(work('s3', 'work3'), work('s2', 'work2'), work('s1', 'work1'));
  expect(all()).toBe('ReadSessions [work1] [work2] RunQuery [work3]');
  expect(screen.getByTestId('work-card-s1')).toBe(card);
});

test('an answer that comes in several bubbles goes on below the card, while it is written and after', async () => {
  await open(...start(), opens('c1', 'work1'));
  await listed(work('s1', 'work1'));
  const card = screen.getByTestId('work-card-s1');
  const above = () => [...document.querySelectorAll('.message-agent-content')]
    .map((el) => (el.compareDocumentPosition(card) & Node.DOCUMENT_POSITION_FOLLOWING) !== 0);
  await send(at('message.started', { message: { type: 'agentMessage', id: 'a1', text: 'first part\n\n[[new_bubble]]\n\nsecond part' } }));
  await waitFor(() => expect(above()).toEqual([false, false]));
  await send(says('a1', 'first part\n\n[[new_bubble]]\n\nsecond part'), at('workflow.completed', { status: 'completed' }));
  await waitFor(() => expect(above()).toEqual([false, false]));
  expect(screen.getByTestId('work-card-s1')).toBe(card);
});

test('a refused call opened nothing, and speaking in a session hands nothing over', async () => {
  await open(...start(), opens('c1', 'work1', { state: 'fail' }), says('a1', 'done1'),
    opens('c2', 'x', { input: JSON.stringify({ operation: 'say', sessionId: 's9', text: '{"task":"work1"}' }) }), says('a2', 'done2'),
    opens('c3', 'work1'), says('a3', 'done3'), says('a4', 'done4'));
  await listed(work('s1', 'work1'));
  expect(read()).toBe('ask1 done1 done2 [work1] done3 done4');
});

test('a call whose arguments came cut is still found, and with nothing to find it by the card stands at the end of its turn', async () => {
  const cut = (id: string, args: object, from: string) => opens(id, 'x', { input: JSON.stringify(args).split(from)[0] });
  subs = [work('s1', 'say "work1"')];
  await open(...start(), cut('c1', { operation: 'open', task: 'say "work1"', goal: 'gone' }, 'gone'), says('a1', 'done1'), says('a2', 'done2'));
  await screen.findByTestId('work-card-s1');
  expect(read()).toBe('ask1 [say "work1"] done1 done2');
  cleanup();

  push = undefined;
  await open(...start(), cut('c1', { operation: 'open', goal: 'long gone', task: 'say "work1"' }, 'gone'), says('a1', 'done1'), says('a2', 'done2'));
  await screen.findByTestId('work-card-s1');
  expect(read()).toBe('ask1 [say "work1"] done1 done2');
  cleanup();

  push = undefined;
  await open(...start(), says('a1', 'done1'), says('a2', 'done2'));
  await screen.findByTestId('work-card-s1');
  expect(read()).toBe('ask1 done1 done2 [say "work1"]');
});

test('coming back, the cards stand with the words before the server answers, also of work opened meanwhile', async () => {
  function Elsewhere({ rows }: { rows: SessionSummary[] }) {
    useWorksKept('chat', rows);
    return null;
  }
  subs = [work('s1', 'work1')];
  await open(...start(), opens('c1', 'work1'), says('a1', 'done1'));
  await screen.findByTestId('work-card-s1');
  cleanup();

  const asked = vi.mocked(fetch).mock.calls.length;
  const { rerender } = render(<Elsewhere rows={[subs[0]]} />);
  expect(vi.mocked(fetch).mock.calls.length).toBe(asked);
  subs = [work('s2', 'work2'), subs[0]];
  await act(async () => rerender(<Elsewhere rows={subs} />));
  await act(async () => rerender(<Elsewhere rows={[...subs]} />));
  expect(vi.mocked(fetch).mock.calls.slice(asked).filter(([url]) => String(url).endsWith('/sub-sessions'))).toHaveLength(1);
  await keptWhileAway('s2', 's1');
  cleanup();

  unanswered = true;
  push = undefined;
  seq = 0;
  await open(...start(), opens('c1', 'work1'), says('a1', 'done1'), opens('c2', 'work2'), says('a2', 'done2'));
  expect(read()).toBe('ask1 [work1] done1 [work2] done2');
});

test('initial session detail carrying subSessions renders work cards without waiting for /sub-sessions', async () => {
  const initialWork = work('s-init', 'initial-work');
  const prevFetch = globalThis.fetch;
  vi.stubGlobal('fetch', vi.fn((input: RequestInfo | URL) => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.toString() : input.url;
    if (url.endsWith('/sub-sessions')) return new Promise<Response>(() => undefined);
    if (/\/sessions\/chat$/.test(url)) {
      return Promise.resolve(new Response(JSON.stringify({ id: 'chat', defaultChat: true, subSessions: [initialWork] }), { status: 200 }));
    }
    return prevFetch(input);
  }));
  try {
    await open(...start(), opens('c1', 'initial-work'), says('a1', 'done1'));
    await screen.findByTestId('work-card-s-init');
    expect(read()).toBe('ask1 [initial-work] done1');
  } finally {
    vi.stubGlobal('fetch', prevFetch);
  }
});

/** 대화 상세와 카드 목록의 답을 시험이 정한다. 나머지는 그대로 답한다. */
function answering(detail: () => Promise<Response>, list?: () => Promise<Response>) {
  const rest = globalThis.fetch;
  vi.stubGlobal('fetch', vi.fn((url: string) => url.endsWith(`/sessions/${chat}`) ? detail()
    : list !== undefined && url.endsWith('/sub-sessions') ? list() : rest(url)));
}
/** 이 문서에서 아직 연 적 없는 기본 채팅. */
function unseen(id: string) {
  chat = id;
  setSessionNews({ defaultChatId: id, defaultChatUnread: false, workUnread: false });
}
const never = () => new Promise<Response>(() => undefined);
const chatWith = (...works: SubSession[]) => new Response(JSON.stringify({ id: 'chat', defaultChat: true, subSessions: works }));

test('loaded anew, words that come before the cards wait and stand together with them', async () => {
  unseen('chat-anew');
  let answer!: (r: Response) => void;
  answering(() => new Promise((resolve) => { answer = resolve; }), never);
  await open(...start(), opens('c1', 'work1'), says('a1', 'done1'));
  expect(read()).toBe('');
  await act(async () => answer(chatWith(work('s1', 'work1'))));
  await waitFor(() => expect(read()).not.toBe(''), { timeout: 10000 });
  expect(read()).toBe('ask1 [work1] done1');
});

test('loaded anew, a list of work that never comes does not keep the words away', async () => {
  unseen('chat-unlisted');
  answering(never, never);
  await open(...start(), says('a1', 'done1'));
  expect(read()).toBe('');
  await waitFor(() => expect(read()).toBe('ask1 done1'), { timeout: 10000 });
});

test('coming back, the list read meanwhile stands, not the older one the conversation was opened with', async () => {
  function Elsewhere({ rows }: { rows: SessionSummary[] }) {
    useWorksKept('chat', rows);
    return null;
  }
  subs = [work('s3', 'work1')];
  answering(async () => chatWith(...subs));
  await open(...start(), opens('c1', 'work1'), says('a1', 'done1'));
  await screen.findByTestId('work-card-s3', undefined, { timeout: 5000 });
  cleanup();

  subs = [work('s4', 'work2'), subs[0]];
  render(<Elsewhere rows={subs} />);
  await waitFor(() => expect(vi.mocked(fetch).mock.calls.some(([url]) => String(url).endsWith('/sub-sessions'))).toBe(true));
  await keptWhileAway('s4', 's3');
  cleanup();

  push = undefined;
  seq = 0;
  await open(...start(), opens('c1', 'work1'), says('a1', 'done1'), opens('c2', 'work2'), says('a2', 'done2'));
  expect(read()).toBe('ask1 [work1] done1 [work2] done2');
});
