// Purpose: invariant — news the agent had nothing to say about leaves nothing in the default chat: no title of the work, no trace
// of its steps, no gap or day line, whether it is watched, opened again or read from the past. News with an answer, news that must be
// told and a turn that left something for the person keep their title; a turn that ended without words for another reason does too.
// While such a turn runs nothing stands that could go again.
// Rule: SBS-C10
import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import { resetSessionNews, setSessionNews } from '../shell/home';
import { applyEvent, emptySession, prependEarlier } from './reducer';
import { replayed } from './replayed';
import { latestFollowUps } from './FollowUps';
import { SessionScreen } from './SessionScreen';
import { taken, testStream } from './testStream';
import type { StreamEvent, SubSession, WorkReport } from './types';

const encoder = new TextEncoder();
const DAY = 86_400_000;
let push: ((event: StreamEvent) => void) | undefined;
let subs: SubSession[];
const prefs = (defaultChat: 'on' | 'off') => setPersonalPrefs({ settings: {}, applied: { defaultChat } } as unknown as SettingsResponse);

beforeEach(() => {
  push = undefined;
  subs = [];
  prefs('on');
  setSessionNews({ defaultChatId: 'chat', defaultChatUnread: false, workUnread: false });
  window.matchMedia = (() => ({ matches: false, addEventListener() {}, removeEventListener() {} })) as unknown as typeof window.matchMedia;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) {
      return new Response(testStream((controller) => {
        push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    return new Response(JSON.stringify(url.endsWith('/sub-sessions') ? { items: subs } : {}), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  prefs('off');
  resetSessionNews();
  delete (window as { matchMedia?: unknown }).matchMedia;
  vi.unstubAllGlobals();
});

async function open(events: StreamEvent[]) {
  render(<SessionScreen id="chat" />);
  await waitFor(() => expect(push).toBeDefined());
  await act(async () => { replayed(events).forEach((e) => push!(e)); await taken(); });
}
const send = (...events: object[]) => act(async () => { events.forEach((e) => push!(e as StreamEvent)); await taken(); });

const now = Date.now();
const before = [
  { seq: 1, type: 'workflow.started', workflowId: 't1' },
  { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'do it', at: now - 2 * DAY } },
  { seq: 3, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'Handed over.', at: now - 2 * DAY } },
  { seq: 4, type: 'workflow.completed', workflowId: 't1', status: 'completed' },
] as StreamEvent[];
const started = { seq: 5, type: 'workflow.started', workflowId: 't2' };
const news = (report: Partial<WorkReport> = {}) => ({ seq: 6, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'r1',
  text: 'internal', origin: 'report', at: now - DAY, reports: [{ sessionId: 's1', title: 'Waiting words', status: 'completed', ...report }] } });
const step = { seq: 7, type: 'node.completed', workflowId: 't2', node: { type: 'toolCall', id: 'c1', name: 'pull_request', state: 'ok' } };
const node = (entry: object) => ({ seq: 8, type: 'node.completed', workflowId: 't2', node: entry });
const answer = { seq: 8, type: 'message.completed', workflowId: 't2', message: { type: 'agentMessage', id: 'a2', text: 'It is merged.', at: now - DAY } };
const end = (more: object = {}) => ({ seq: 9, type: 'workflow.completed', workflowId: 't2', status: 'completed', ...more });
const quiet = end({ quiet: true });

const list = () => document.getElementById('messageList')!;
/** What stands in the list, with what differs between two renders of the same words left out. */
const standing = () => list().innerHTML;
const title = () => screen.queryByTestId('work-reports');
const all = (...events: object[]) => [...before, ...events] as StreamEvent[];

test('news that ended quietly leaves the conversation as it was — no title, no step, no day line, no gap', async () => {
  await open(before);
  const was = standing();
  cleanup();
  push = undefined;
  await open(all(started, news(), step, quiet));
  expect(title()).toBeNull();
  expect(standing()).toBe(was);
});

test('while it runs nothing stands that goes again, and the stop button still says that a turn runs', async () => {
  await open(before);
  const was = standing();
  for (const event of [started, news(), step]) {
    await send(event);
    expect(standing()).toBe(was);
  }
  expect(screen.getByTestId('stop-workflow')).toBeTruthy();
  await send(quiet);
  expect(standing()).toBe(was);
});

test('a person whose words wait for such a turn sees that an answer is coming', async () => {
  await open(all(started, news()));
  expect(screen.queryByTestId('thinking')).toBeNull();
  await send({ seq: 6, type: 'words.waiting', texts: ['And the other one?'], withdrawable: true });
  expect(screen.getByTestId('waiting-message').textContent).toContain('And the other one?');
  expect(screen.getByTestId('thinking')).toBeTruthy();
  expect(title()).toBeNull();
});

test('the title and the steps stand as soon as it says something', async () => {
  await open(all(started, news(), step));
  expect(title()).toBeNull();
  await send({ seq: 8, type: 'message.started', workflowId: 't2', message: { type: 'agentMessage', id: 'a2', text: 'It' } });
  expect(title()?.textContent).toBe('Waiting words');
  expect(screen.getByTestId('open-work-log')).toBeTruthy();
});

test.each([
  ['an answer', [news(), answer, end()]],
  ['no word and no quiet ending', [news(), end()]],
  ['a turn that failed', [news(), end({ status: 'failed', error: { code: 'workflow.failed', message: 'x' } })]],
  ['a turn that was stopped', [news(), end({ status: 'interrupted' })]],
])('the title stands with %s', async (_what, events) => {
  await open(all(started, ...events));
  expect(title()?.textContent).toBe('Waiting words');
});

test.each([
  ['failed', { status: 'failed' }], ['stopped', { status: 'interrupted' }],
  ['bringing a file', { files: ['outputs/a.html'] }],
] as [string, Partial<WorkReport>][])('news of work %s stands at once', async (_what, report) => {
  await open(all(started, news(report)));
  expect(title()?.textContent).toContain('Waiting words');
});

test.each([
  ['a question', { type: 'question', id: 'q1', state: 'answered', questions: [] }],
  ['a file', { type: 'file', id: 'f1', name: 'a.csv' }],
])('a quiet turn that left %s keeps its title', async (_what, entry) => {
  await open(all(started, news(), node(entry), quiet));
  expect(title()).toBeTruthy();
});

test('news of a question does not stand before the turn says something, since its card stands', async () => {
  await open(all(started, news({ status: 'asking' }), step));
  expect(title()).toBeNull();
  await send(answer);
  expect(title()?.textContent).toContain('Waiting words');
});

// incident 2026-12-31 — 카드가 선 질문의 소식마다 할 말이 없다는 줄이 쌓였다. 서버는 저장된 그 답을 빈 글로 읽는다.
test('news of questions that an earlier version answered with nothing leaves the conversation as it was', async () => {
  await open(before);
  const was = standing();
  cleanup();
  push = undefined;
  const nothing = { ...answer, message: { ...answer.message, text: '' } };
  await open(all(started, news({ status: 'asking' }), step, nothing, end()));
  expect(standing()).toBe(was);
});

test('failed work an earlier version answered with nothing keeps its title', async () => {
  await open(all(started, news({ status: 'failed' }), { ...answer, message: { ...answer.message, text: '' } }, end()));
  expect(title()?.textContent).toContain('Waiting words');
});

test('what the app asks the agent once more is not shown, and the answer stands under the news', async () => {
  const again = { seq: 11, type: 'message.completed', workflowId: 't3', message: { type: 'userMessage', id: 'g1', text: 'Your last answer was only', origin: 'again', at: now } };
  await open(all(started, news({ status: 'failed' }), end(), { seq: 10, type: 'workflow.started', workflowId: 't3' }, again));
  expect(list().textContent).not.toContain('Your last answer');
  expect(screen.getAllByTestId('work-reports')).toHaveLength(1);
  await send({ ...answer, seq: 12, workflowId: 't3' }, { seq: 13, type: 'workflow.completed', workflowId: 't3', status: 'completed' });
  expect(list().textContent).not.toContain('Your last answer');
  expect(title()!.compareDocumentPosition(screen.getByText('It is merged.')) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
});

test('a quiet turn that handed work over keeps its title above the card', async () => {
  subs = [{ id: 's9', title: 'Next', state: 'running', updatedAt: 1, parentSessionId: 'chat', openedByWorkflowId: 't2' }];
  await open(all(started, news(), step, quiet));
  await screen.findByTestId('work-card-s9');
  expect(title()).toBeTruthy();
});

test('a quiet end on a page of the past is known, on whichever page the news itself stands', () => {
  const fold = (events: object[]) => (events as StreamEvent[]).reduce((s, e) => applyEvent(s, e, 0), emptySession);
  const late = { seq: 20, type: 'session.updated' };
  expect([...prependEarlier(fold([late]), [started, news(), quiet] as StreamEvent[], undefined, 0).quietWorkflows]).toEqual(['t2']);
  expect([...prependEarlier(fold([quiet, late]), [started, news()] as StreamEvent[], undefined, 0).quietWorkflows]).toEqual(['t2']);
});

test('news with nothing to do stands whole, also one an earlier version kept as folded', async () => {
  const kept = { ...answer.message, text: 'It is merged.\n\nThe tests passed.', noAction: true };
  await open(all(started, news(), step, { ...answer, message: kept }, end()));
  expect(title()?.textContent).toBe('Waiting words');
  expect(screen.getByTestId('open-work-log')).toBeTruthy();
  expect(list().textContent).toContain('It is merged.');
  expect(list().textContent).toContain('The tests passed.');
});

test('the report header stays hidden while joined words arrive, then attaches directly above the answer bubble', async () => {
  const joined = { seq: 8, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u9', text: '잠깐, 이것도 봐줘', joined: true, at: now - DAY } };
  await open(all(started, news(), step, joined));
  // 턴이 도는 동안 사람이 말을 끼워 넣어도 답변이 오기 전에는 머릿말이 먼저 서지 않는다.
  expect(list().textContent).toContain('잠깐, 이것도 봐줘');
  expect(title()).toBeNull();

  // 답변 말풍선이 시작되는 바로 그 순간, 머릿말이 그 말풍선 바로 위에 붙는다.
  await send({ seq: 9, type: 'message.started', workflowId: 't2', message: { type: 'agentMessage', id: 'a2', text: '머지 완료됐습니다.' } });
  const header = title();
  expect(header).not.toBeNull();
  expect(header!.textContent).toBe('Waiting words');
  const next = header!.nextElementSibling;
  expect(next?.textContent).toContain('머지 완료됐습니다.');
  // 도구 흔적과 끼어든 사람 말은 머릿말보다 위에 있다.
  const children = [...list().children];
  const headerIdx = children.indexOf(header!.closest('[data-row]')!);
  const joinedIdx = children.findIndex((el) => el.textContent?.includes('잠깐, 이것도 봐줘'));
  const traceIdx = children.findIndex((el) => el.querySelector('[data-testid="open-work-log"]') !== null);
  expect(traceIdx).toBeGreaterThan(-1);
  expect(joinedIdx).toBeGreaterThan(traceIdx);
  expect(headerIdx).toBeGreaterThan(joinedIdx);
});

test('even for must-tell news, once an answer arrives the header attaches directly above it without duplicating', async () => {
  const joined = { seq: 8, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u9', text: '원인 확인 중인가요?', joined: true, at: now - DAY } };
  await open(all(started, news({ status: 'failed' }), step, joined));
  expect(screen.getAllByTestId('work-reports')).toHaveLength(1);

  await send({ ...answer, seq: 9 }, { ...end(), seq: 10 });
  const headers = screen.getAllByTestId('work-reports');
  expect(headers).toHaveLength(1);
  expect(headers[0].nextElementSibling?.textContent).toContain('It is merged.');
});

test.each<[string, object]>([
  ['a file', { type: 'file', id: 'f1', name: 'a.csv' }],
  ['a question', { type: 'question', id: 'q1', state: 'answered', questions: [] }],
])('a running turn that left %s shows its title above it, and an answer does not move the title', async (_what, entry) => {
  await open(all(started, news(), step, node(entry)));
  const header = title();
  expect(header).toBeTruthy();
  await send({ ...answer, seq: 9 }, { ...end(), seq: 10 });
  expect(screen.getAllByTestId('work-reports')).toEqual([header]);
  expect(header!.compareDocumentPosition(screen.getByTestId('open-work-log')) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
});

test('a running turn that handed work over shows its title above the card', async () => {
  subs = [{ id: 's9', title: 'Next', state: 'running', updatedAt: 1, parentSessionId: 'chat', openedByWorkflowId: 't2' }];
  await open(all(started, news(), step));
  const card = await screen.findByTestId('work-card-s9');
  expect(title()!.compareDocumentPosition(card) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
});

test('news that joined a turn after an answer stands above the next answer, not above the one before it', async () => {
  const asked = { seq: 6, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u5', text: 'And?', at: now - DAY } };
  const joined = { ...news(), seq: 8, message: { ...news().message, joined: true } };
  const next = { ...answer, seq: 9, message: { ...answer.message, id: 'a3', text: 'The other one is done.' } };
  await open(all(started, asked, { ...answer, seq: 7 }, joined, next, { ...end(), seq: 10 }));
  expect(screen.getAllByTestId('work-reports')).toHaveLength(1);
  expect(title()!.compareDocumentPosition(screen.getByText('It is merged.')) & Node.DOCUMENT_POSITION_PRECEDING).toBeTruthy();
  expect(title()!.nextElementSibling?.textContent).toContain('The other one is done.');
});

const followUpsOf = (seq: number, workflowId: string, questions: string[]) => ({
  seq, type: 'message.completed', workflowId,
  message: { type: 'followUps', id: `fu-${workflowId}`, questions },
});

test('quiet news keeps the previous visible answer follow-ups, and a visible answer or user message clears them', async () => {
  await open([
    ...before,
    followUpsOf(5, 't1', ['다음 분기 추이도 볼까요?', '부서별로 나눠 볼까요?']),
  ] as StreamEvent[]);
  expect(screen.getByTestId('follow-ups').textContent).toContain('다음 분기 추이도 볼까요?');

  // A quiet news turn (NO_REPLY) runs and ends quietly — follow-ups of t1 stay.
  await send(
    { ...started, seq: 6 },
    { ...news(), seq: 7 },
    { ...step, seq: 8 },
    { ...quiet, seq: 9 },
  );
  expect(screen.getByTestId('follow-ups').textContent).toContain('다음 분기 추이도 볼까요?');

  // A visible news turn arrives — previous follow-ups are cleared.
  await send(
    { seq: 10, type: 'workflow.started', workflowId: 't3' },
    { seq: 11, type: 'message.completed', workflowId: 't3', message: { type: 'userMessage', id: 'r3', text: 'internal', origin: 'report', at: now, reports: [{ sessionId: 's3', title: 'Visible news', status: 'completed' }] } },
    { seq: 12, type: 'message.completed', workflowId: 't3', message: { type: 'agentMessage', id: 'a3', text: 'Here is the update.', at: now } },
    { seq: 13, type: 'workflow.completed', workflowId: 't3', status: 'completed' },
  );
  expect(screen.queryByTestId('follow-ups')).toBeNull();
});

test('latestFollowUps skips quiet workflows and clears on a new user message', () => {
  const fold = (events: StreamEvent[]) => events.reduce(applyEvent, emptySession);
  const withQuiet = fold([
    ...before,
    followUpsOf(5, 't1', ['질문 A', '질문 B']),
    { ...started, seq: 6 },
    { ...news(), seq: 7 },
    { ...quiet, seq: 8 },
  ] as StreamEvent[]);
  expect(latestFollowUps(withQuiet.entries, false, withQuiet.quietWorkflows)?.questions).toEqual(['질문 A', '질문 B']);

  const withUserMessage = fold([
    ...before,
    followUpsOf(5, 't1', ['질문 A', '질문 B']),
    { ...started, seq: 6 },
    { ...news(), seq: 7 },
    { ...quiet, seq: 8 },
    { seq: 9, type: 'workflow.started', workflowId: 't3' },
    { seq: 10, type: 'message.completed', workflowId: 't3', message: { type: 'userMessage', id: 'u3', text: '새 질문', at: now } },
    { seq: 11, type: 'workflow.completed', workflowId: 't3', status: 'completed' },
  ] as StreamEvent[]);
  expect(latestFollowUps(withUserMessage.entries, false, withUserMessage.quietWorkflows)).toBeNull();
});

test('follow-ups stay visible throughout a running NO_REPLY news turn and never flicker', async () => {
  await open([
    ...before,
    followUpsOf(5, 't1', ['다음 분기 추이도 볼까요?', '부서별로 나눠 볼까요?']),
  ] as StreamEvent[]);
  expect(screen.getByTestId('follow-ups').textContent).toContain('다음 분기 추이도 볼까요?');

  for (const event of [
    { ...started, seq: 6 },
    { ...news(), seq: 7 },
    { ...step, seq: 8 },
    { ...quiet, seq: 9 },
  ]) {
    await send(event);
    expect(screen.getByTestId('follow-ups').textContent).toContain('다음 분기 추이도 볼까요?');
  }
});

test('follow-ups stay while a report turn runs silently and disappear at the exact moment visible news appears', async () => {
  await open([
    ...before,
    followUpsOf(5, 't1', ['다음 분기 추이도 볼까요?']),
  ] as StreamEvent[]);
  expect(screen.getByTestId('follow-ups')).toBeTruthy();

  await send({ ...started, seq: 6 });
  expect(screen.getByTestId('follow-ups')).toBeTruthy();
  await send({ ...news(), seq: 7 });
  expect(screen.getByTestId('follow-ups')).toBeTruthy();
  await send({ ...step, seq: 8 });
  expect(screen.getByTestId('follow-ups')).toBeTruthy();

  // The moment the first visible answer starts streaming, follow-ups disappear.
  await send({ seq: 9, type: 'message.started', workflowId: 't2', message: { type: 'agentMessage', id: 'a2', text: '머지 완료' } });
  expect(screen.queryByTestId('follow-ups')).toBeNull();
});

test.each<[string, object]>([
  ['a must-tell failed report', news({ status: 'failed' })],
  ['a file node', node({ type: 'file', id: 'f1', name: 'a.csv' })],
  ['a question node', node({ type: 'question', id: 'q1', state: 'answered', questions: [] })],
])('follow-ups disappear as soon as %s appears on screen', async (_what, trigger) => {
  await open([
    ...before,
    followUpsOf(5, 't1', ['다음 분기 추이도 볼까요?']),
  ] as StreamEvent[]);
  await send({ ...started, seq: 6 });
  expect(screen.getByTestId('follow-ups')).toBeTruthy();

  if ((trigger as { type: string }).type !== 'message.completed') {
    await send({ ...news(), seq: 7 });
    expect(screen.getByTestId('follow-ups')).toBeTruthy();
  }
  await send({ ...trigger, seq: 8 });
  expect(screen.queryByTestId('follow-ups')).toBeNull();
});

test('follow-ups still disappear immediately when a normal user message starts a turn', async () => {
  await open([
    ...before,
    followUpsOf(5, 't1', ['다음 분기 추이도 볼까요?']),
  ] as StreamEvent[]);
  expect(screen.getByTestId('follow-ups')).toBeTruthy();

  await send(
    { seq: 6, type: 'workflow.started', workflowId: 't2' },
    { seq: 7, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2', text: '직접 보낸 질문', at: now } },
  );
  expect(screen.queryByTestId('follow-ups')).toBeNull();
});
