import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { clearAlerts } from '../components/Toast';
import { prefsUnavailable, prefsUnread } from '../personal/prefs';
import { resetSessionNews, setSessionNews } from '../shell/home';
import { answeringNow } from '../screen/answering';
import { workCanvas } from '../screen/canvas';
import { SessionScreen } from './SessionScreen';
import { SESSIONS_CHANGED } from './api';
import { formatLimit } from './chat/attachments';
import { applySurfacePolicy } from './workspace/state';
import { replayed } from './replayed';
import { taken, testStream } from './testStream';
import type { StreamEvent } from './types';

// A screen left while its turn runs is followed on (screen.test.ts); here that would read the next test's stream.
vi.mock('../screen/looks', async (original) => ({ ...(await original<object>()), followScreenLooks: vi.fn() }));

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let endStream: () => void;
let calls: { url: string; init?: RequestInit }[];
let detail: { title?: string; orchestrator?: string; members?: { id: string; kind: string; name?: string }[] } = {};

function openStream(): Response {
  const body = testStream((controller) => {
    push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
    endStream = () => controller.close();
  });
  return new Response(body, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
}

beforeEach(() => {
  prefsUnavailable();
  setSessionNews({ defaultChatId: null, defaultChatUnread: false, workUnread: false });
  calls = [];
  detail = {};
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    return url.endsWith('/stream') ? openStream() : new Response(JSON.stringify(detail), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  prefsUnread();
  resetSessionNews();
  clearAlerts();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

const toolRunning: StreamEvent[] = [
  { seq: 1, type: 'session.updated', state: 'running', title: 'job' },
  { seq: 2, type: 'workflow.started', workflowId: 't1' },
  { seq: 3, type: 'node.started', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'RunQuery', target: 'sales', state: 'run', startedAt: Date.now() } },
];

async function emit(events: StreamEvent[]) {
  await act(async () => { events.forEach(push); await taken(); });
}

/** 다시 내기의 끝 — 카드는 지난 사건을 다 받은 뒤에 선다. 앞선 번호라 상태는 바꾸지 않는다. */
const caughtUp: StreamEvent = { seq: 1, type: 'session.updated', state: 'asking' };

test('a running tool shows its name, elapsed time and last signal, and its own stop button', async () => {
  // 경과는 지금 시각에서 나온다 — 시각을 세워 두면 그리는 데 몇 초가 걸려도 같다.
  vi.useFakeTimers({ toFake: ['Date'] });
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));

  await emit([...toolRunning, { seq: 4, type: 'tool.progress', workflowId: 't1', nodeId: 'tc1', elapsedMs: 5000, at: Date.now() }]);

  const trace = await screen.findByTestId('progress');
  expect(trace.textContent).toContain('Using RunQuery');
  expect(trace.querySelector('.spinner')).not.toBeNull();
  // 대화에는 흔적 한 줄뿐이다 — 호출마다의 줄은 작업 기록에 선다.
  expect(screen.queryByTestId('tool-tc1')).toBeNull();
  fireEvent.click(screen.getByTestId('open-work-log'));
  expect(screen.getByTestId('tool-tc1').textContent).toContain('RunQuery');
  expect(screen.getByTestId('tool-elapsed').textContent).toBe('5s');
  expect(screen.getByTestId('last-signal').textContent).toBe('Last signal 0s ago');
  expect(screen.queryByTestId('thinking')).toBeNull();
});

test('the head repeats neither the stop button nor a waiting card, and says only that work goes on after the turn', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));

  await emit(toolRunning);
  expect(screen.getByTestId('stop-workflow').textContent).toContain('Stop');
  expect(screen.queryByTestId('phase')).toBeNull();
  await emit([{ seq: 9, type: 'session.updated', state: 'asking' }]);
  expect(screen.queryByTestId('phase')).toBeNull();

  await emit([{ seq: 10, type: 'workflow.completed', workflowId: 't1', status: 'completed' }, { seq: 11, type: 'session.updated', state: 'background' }]);
  expect(screen.queryByTestId('stop-workflow')).toBeNull();
  expect(screen.getByTestId('phase').textContent).toBe('Background');
  await emit([{ seq: 12, type: 'session.updated', state: 'idle' }]);
  expect(screen.queryByTestId('phase')).toBeNull();
});

test('a conversation on an orchestrator that cannot stop one tool offers no button for it', async () => {
  detail = { orchestrator: 'claude' };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(toolRunning);

  fireEvent.click(await screen.findByTestId('open-work-log'));
  expect(await screen.findByTestId('last-signal')).toBeTruthy();
  await waitFor(() => expect(screen.queryByText('Stop only this tool')).toBeNull());
  expect(screen.getByTestId('stop-workflow')).toBeTruthy();
});

test('stop-this-tool posts to that item only and the stopped call reads as person-stopped while the turn goes on', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(toolRunning);

  fireEvent.click(await screen.findByTestId('open-work-log'));
  fireEvent.click(await screen.findByText('Stop only this tool'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/nodes/tc1/stop')).toBe(true));
  expect(calls.some((c) => c.url.endsWith('/interrupt'))).toBe(false);

  await emit([{ seq: 4, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'RunQuery', state: 'fail', stopReason: 'person' } }]);

  expect((await screen.findByTestId('tool-fail')).textContent).toBe('A person stopped this tool');
  expect(screen.queryByText('Stop only this tool')).toBeNull();
  // 턴은 이어진다 — 도구가 없어졌으니 모델이 이어 생각하는 중이다.
  expect(screen.getByTestId('thinking')).toBeTruthy();
  expect(screen.getByTestId('stop-workflow')).toBeTruthy();
});

test('stop-turn posts the interrupt and a timed-out tool says so', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(toolRunning);

  fireEvent.click(await screen.findByTestId('stop-workflow'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/interrupt' && c.init?.method === 'POST')).toBe(true));

  await emit([
    { seq: 4, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'RunQuery', state: 'fail', stopReason: 'timeout' } },
    { seq: 5, type: 'workflow.completed', workflowId: 't1', status: 'interrupted' },
    { seq: 6, type: 'session.updated', state: 'idle' },
  ]);
  fireEvent.click(await screen.findByTestId('open-work-log'));
  expect((await screen.findByTestId('tool-fail')).textContent).toBe('Stopped at the per-call time limit');
  expect(screen.queryByTestId('stop-workflow')).toBeNull();
});

test('a message sent during a turn waits at the end of the conversation as a bubble of its own, and the stream reopens after the last seq when it drops', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(toolRunning);

  fetchJoined();
  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'also this' } });
  fireEvent.click(screen.getByTestId('send'));
  expect((await screen.findByTestId('waiting-message')).textContent).toBe('Queuedalso this');
  expect(screen.getAllByText('also this', { selector: '.message-user-bubble *' })).toHaveLength(1);

  // The answer takes it in at the next tool boundary — it leaves the row and stands in the conversation once.
  await emit([{ seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'j1', text: 'also this', joined: true } }]);
  expect(screen.queryByTestId('waiting-message')).toBeNull();
  expect(screen.getAllByText('also this')).toHaveLength(1);

  vi.useFakeTimers({ shouldAdvanceTime: true });
  await act(async () => endStream());
  expect(await screen.findByText(/reconnecting/)).toBeTruthy();
  await act(async () => { await vi.advanceTimersByTimeAsync(1100); });

  await waitFor(() => {
    const streams = calls.filter((c) => c.url.endsWith('/stream'));
    expect(streams).toHaveLength(2);
    expect(new Headers(streams[1].init?.headers).get('Last-Event-ID')).toBe('4');
  });
});

// incident — 2026-12-26: a message already answered stood as waiting until the page was reloaded. The turn it was sent into ended
// and the next one took it, together with other news, before the send answered.
test('a message whose send answers after its turn ended, and which opened the next one, does not stay waiting', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(toolRunning);
  let answer!: () => void;
  const original = globalThis.fetch as unknown as (url: string, init?: RequestInit) => Promise<Response>;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (!url.endsWith('/messages')) return original(url, init);
    await new Promise<void>((r) => { answer = r; });
    return new Response(JSON.stringify({ workflowId: 't1', mode: 'joined' }), { status: 200 });
  }));
  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'also this' } });
  fireEvent.click(screen.getByTestId('send'));
  expect((await screen.findByTestId('waiting-message')).textContent).toBe('Queuedalso this');

  await emit([
    { seq: 4, type: 'workflow.completed', workflowId: 't1', status: 'completed' },
    { seq: 5, type: 'workflow.started', workflowId: 't2' },
    { seq: 6, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2', text: 'also this\n\nsome news' } },
  ]);
  await act(async () => { answer(); });
  await waitFor(() => expect(screen.queryByTestId('waiting-message')).toBeNull());
  await emit([{ seq: 7, type: 'workflow.completed', workflowId: 't2', status: 'completed' }, { seq: 8, type: 'session.updated', state: 'idle' }]);
  expect(screen.queryByTestId('waiting-message')).toBeNull();
});

test('a screen opened while words wait shows them until the answer takes them in', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit([...replayed(toolRunning), { seq: 3, type: 'words.waiting', texts: ['also this', 'and that'] }]);
  expect((await screen.findAllByTestId('waiting-message')).map((e) => e.textContent)).toEqual(['Queuedalso this', 'Queuedand thatSend now']);

  await emit([
    { seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'j1', text: 'also this', joined: true } },
    { seq: 4, type: 'words.waiting', texts: ['and that'] },
  ]);
  expect(screen.getByTestId('waiting-message').textContent).toBe('Queuedand thatSend now');
  expect(screen.getAllByText('also this')).toHaveLength(1);

  await emit([{ seq: 4, type: 'words.waiting', texts: [] }]);
  expect(screen.queryByTestId('waiting-message')).toBeNull();
});

// invariant — words the answer took in never stand twice: the message comes first, the shorter list of waiting words after it.
test('between the message the answer took in and the list without it, the words stand once', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit([...replayed(toolRunning), { seq: 3, type: 'words.waiting', texts: ['again', 'again'], withdrawable: true }]);
  expect(await screen.findAllByTestId('waiting-message')).toHaveLength(2);
  const joined = { type: 'userMessage', id: 'j1', text: 'again', joined: true };
  await emit([{ seq: 4, type: 'message.started', workflowId: 't1', message: joined }]);
  await emit([{ seq: 5, type: 'message.completed', workflowId: 't1', message: joined }]);
  expect(screen.getAllByTestId('waiting-message')).toHaveLength(1);
  expect(screen.getAllByText('again')).toHaveLength(2);
  await emit([{ seq: 5, type: 'words.waiting', texts: ['again'], withdrawable: true }]);
  expect(screen.getAllByText('again')).toHaveLength(2);
});

// invariant — a waiting message stands until its own message does, also while the next turn takes it over or two are taken at once.
test('a message the next turn opens with does not leave the screen in between', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit([...replayed(toolRunning), { seq: 3, type: 'words.waiting', texts: ['also this', 'and that'], withdrawable: true }]);
  await screen.findAllByTestId('waiting-message');
  const stands = () => ['also this', 'and that'].map((text) => screen.queryAllByText(text).length);
  const step = async (event: StreamEvent) => {
    await emit([event]);
    expect(stands()).toEqual([1, 1]);
  };
  await step({ seq: 4, type: 'workflow.completed', workflowId: 't1', status: 'completed' });
  expect(screen.queryByTestId('edit-waiting')).toBeNull();
  await step({ seq: 5, type: 'session.updated', state: 'idle' });
  await step({ seq: 5, type: 'words.waiting', texts: [] });
  await step({ seq: 6, type: 'workflow.started', workflowId: 't2' });
  await step({ seq: 7, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2', text: 'also this' } });
  await step({ seq: 8, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u3', text: 'and that' } });
  expect(screen.queryByTestId('waiting-message')).toBeNull();
});

test('of two messages taken at once, the second stands while only the first has come', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit([...replayed(toolRunning), { seq: 3, type: 'words.waiting', texts: ['also this', 'and that'], withdrawable: true }]);
  await emit([{ seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'j1', text: 'also this', joined: true } }]);
  await emit([{ seq: 4, type: 'words.waiting', texts: [] }]);
  expect(waitingTexts()).toEqual(['and that']);
  await emit([{ seq: 5, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'j2', text: 'and that', joined: true } }]);
  expect(waitingTexts()).toEqual([]);
  expect(screen.getAllByText('and that')).toHaveLength(1);
});

test('a waiting message whose turn ended and that no turn took over does not stand for good', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit([...replayed(toolRunning), { seq: 3, type: 'words.waiting', texts: ['also this'], withdrawable: true }]);
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await emit([{ seq: 4, type: 'workflow.completed', workflowId: 't1', status: 'completed' }, { seq: 4, type: 'words.waiting', texts: [] }]);
  expect(waitingTexts()).toEqual(['also this']);
  await act(async () => { await vi.advanceTimersByTimeAsync(5100); });
  expect(waitingTexts()).toEqual([]);
});

test('a waiting message has its mark above its buttons, which name the words they act on, and settles when it is taken', async () => {
  await withWaiting('w9', ['also this', 'and that'], () => withdrawn(true));
  const second = screen.getAllByTestId('waiting-message')[1];
  const bubble = second.querySelector('.message-user-bubble')!;
  const [mark, buttons] = [...second.querySelector('.said-side')!.children];
  expect(mark.textContent).toBe('Queued');
  for (const button of within(buttons as HTMLElement).getAllByRole('button')) {
    expect(document.getElementById(button.getAttribute('aria-describedby')!)).toBe(bubble);
  }
  expect(bubble.classList.contains('message-user-bubble--waiting')).toBe(true);
  await emit([{ seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'j1', text: 'also this', joined: true } }]);
  const taken = screen.getByText('also this').closest('.message-user-bubble')!;
  expect(taken.classList.contains('message-user-bubble--settling')).toBe(true);
  expect(taken.classList.contains('message-user-bubble--waiting')).toBe(false);
});

/** A turn runs and `texts` wait in it; `/words/withdraw` is answered by `answer`. */
async function withWaiting(id: string, texts: string[], answer: (text: string) => Response | Promise<Response>) {
  const asked: string[] = [];
  render(<SessionScreen id={id} />);
  await waitFor(() => expect(calls.some((c) => c.url === `/api/sessions/${id}/stream`)).toBe(true));
  const original = globalThis.fetch as unknown as (url: string, init?: RequestInit) => Promise<Response>;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (!url.endsWith('/words/withdraw')) return original(url, init);
    asked.push((JSON.parse(init?.body as string) as { text: string }).text);
    return answer(asked[asked.length - 1]);
  }));
  await emit([...toolRunning, { seq: 3, type: 'words.waiting', texts, withdrawable: true }]);
  await screen.findAllByTestId('waiting-message');
  return { asked, input: screen.getByLabelText('Message') as HTMLTextAreaElement };
}
const withdrawn = (yes: boolean) => new Response(JSON.stringify({ withdrawn: yes }), { status: 200 });
const waitingTexts = () => [...document.querySelectorAll('[data-testid="waiting-message"] .message-user-bubble')].map((e) => e.textContent);

test('a waiting message is cancelled on its own button, and nothing of it goes into the input', async () => {
  const { asked, input } = await withWaiting('w1', ['also this', 'and that'], () => withdrawn(true));
  await act(async () => { fireEvent.click(screen.getAllByTestId('cancel-waiting')[0]); });
  expect(asked).toEqual(['also this']);
  await emit([{ seq: 3, type: 'words.waiting', texts: ['and that'], withdrawable: true }]);
  expect(waitingTexts()).toEqual(['and that']);
  expect(input.value).toBe('');
});

test('a waiting message taken back to be edited goes ahead of what was being written, only once the server says it was withdrawn', async () => {
  let answer!: (r: Response) => void;
  const { asked, input } = await withWaiting('w2', ['also this'], () => new Promise((r) => { answer = r; }));
  fireEvent.change(input, { target: { value: 'half a line' } });
  await act(async () => { fireEvent.click(screen.getByTestId('edit-waiting')); });
  // Pressed again while the answer is on its way, it asks nothing more.
  fireEvent.click(screen.getByTestId('edit-waiting'));
  expect(input.value).toBe('half a line');
  await act(async () => { answer(withdrawn(true)); });
  await waitFor(() => expect(input.value).toBe('also this\nhalf a line'));
  expect(asked).toEqual(['also this']);
});

// invariant — a request made by voice stands as the request alone with the voice's sign on it, and what went to the agent with it is
// not lost by taking it back: while it waits it is only cancelled, and one that was sent names itself when it is corrected.
test('a request made by voice bears its sign, is not edited while it waits, and tells which one it corrects', async () => {
  const { asked } = await withWaiting('w5', ['typed one', 'spoken one'], () => withdrawn(true));
  await emit([{ seq: 3, type: 'words.waiting', texts: ['typed one', 'spoken one'], withdrawable: true, spoken: ['spoken one'] }]);
  const [typed, spoken] = screen.getAllByTestId('waiting-message').map((e) => within(e));
  expect([typed.queryByTestId('spoken'), spoken.queryByTestId('edit-waiting')]).toEqual([null, null]);
  expect(spoken.getByTestId('spoken').title).toBe('Asked by voice');
  expect(typed.getByTestId('edit-waiting').title).toContain('↑');
  await act(async () => { fireEvent.click(spoken.getByTestId('cancel-waiting')); });
  expect(asked).toEqual(['spoken one']);
});

// incident — typed words that hold the voice's mark are shown whole.
test('the sign comes from the message, never from its words', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  const text = 'What does this mean?\n\n[Asked by voice]\n\nstill mine';
  await emit([{ seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text } }]);
  expect((await screen.findByText(/still mine/)).textContent).toBe(text);
  expect(screen.queryByTestId('spoken')).toBeNull();
});

test('a message the agent had taken by then is not put into the input, and the person is told', async () => {
  const { input } = await withWaiting('w3', ['also this'], () => withdrawn(false));
  await act(async () => { fireEvent.click(screen.getByTestId('edit-waiting')); });
  expect(await screen.findByText('Not cancelled: the agent had already received it.')).toBeTruthy();
  expect(input.value).toBe('');
});

test('a message withdrawn while its answer was lost comes back into the input, and one that was sent does not', async () => {
  const { input } = await withWaiting('w4', ['also this', 'and that'], () => { throw new TypeError('Failed to fetch'); });
  await act(async () => { fireEvent.click(screen.getAllByTestId('edit-waiting')[0]); });
  await act(async () => { fireEvent.click(screen.getAllByTestId('edit-waiting')[1]); });
  expect(input.value).toBe('');
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await emit([
    { seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'j1', text: 'and that', joined: true } },
    { seq: 4, type: 'words.waiting', texts: [] },
  ]);
  await act(async () => { await vi.advanceTimersByTimeAsync(2100); });
  expect(input.value).toBe('also this');
});

// property — words asked back again after a lost answer are in the input once when edited, and not at all when cancelled.
test.each([
  ['edited', ['edit-waiting'], 'also this'],
  ['edited after two lost answers', ['edit-waiting', 'edit-waiting'], 'also this'],
  ['cancelled', ['cancel-waiting'], ''],
])('a message whose first answer was lost and that is then %s', async (name, presses, left) => {
  let lost = presses.length;
  const { asked, input } = await withWaiting(`w-${name.replaceAll(' ', '-')}`, ['also this'], () => {
    if (lost-- > 0) throw new TypeError('Failed to fetch');
    return withdrawn(true);
  });
  for (const button of ['edit-waiting', ...presses]) {
    await waitFor(() => expect((screen.getByTestId(button) as HTMLButtonElement).disabled).toBe(false));
    await act(async () => { fireEvent.click(screen.getByTestId(button)); });
  }
  expect(asked).toHaveLength(presses.length + 1);
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await emit([{ seq: 3, type: 'words.waiting', texts: [] }]);
  await act(async () => { await vi.advanceTimersByTimeAsync(2100); });
  expect(input.value).toBe(left);
});

test('a message withdrawn while its answer was lost comes back once, also when asked again before the screen heard of it', async () => {
  let first = true;
  const { input } = await withWaiting('w8', ['also this'], () => {
    if (!first) return withdrawn(false);
    first = false;
    throw new TypeError('Failed to fetch');
  });
  await act(async () => { fireEvent.click(screen.getByTestId('edit-waiting')); });
  await act(async () => { fireEvent.click(screen.getByTestId('edit-waiting')); });
  vi.useFakeTimers({ shouldAdvanceTime: true });
  await emit([{ seq: 3, type: 'words.waiting', texts: [] }]);
  await act(async () => { await vi.advanceTimersByTimeAsync(2100); });
  expect(input.value).toBe('also this');
});

test('the up arrow takes back the last waiting message only while the input is empty', async () => {
  const { asked, input } = await withWaiting('w5', ['also this', 'and that'], () => withdrawn(true));
  fireEvent.change(input, { target: { value: 'x' } });
  fireEvent.keyDown(input, { key: 'ArrowUp' });
  fireEvent.change(input, { target: { value: '' } });
  fireEvent.keyDown(input, { key: 'ArrowUp', shiftKey: true });
  expect(asked).toEqual([]);
  await act(async () => { fireEvent.keyDown(input, { key: 'ArrowUp' }); });
  expect(asked).toEqual(['and that']);
  await waitFor(() => expect(input.value).toBe('and that'));
});

test('words that cannot be withdrawn, and words the agent has not told of yet, have no button', async () => {
  render(<SessionScreen id="w6" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/w6/stream')).toBe(true));
  await emit([...toolRunning, { seq: 3, type: 'words.waiting', texts: ['also this'] }]);
  expect(await screen.findByTestId('waiting-message')).toBeTruthy();
  expect(screen.queryByTestId('cancel-waiting')).toBeNull();
  const input = screen.getByLabelText('Message') as HTMLTextAreaElement;
  fireEvent.keyDown(input, { key: 'ArrowUp' });
  expect(calls.some((c) => c.url.endsWith('/words/withdraw'))).toBe(false);
});

/** A turn runs and `texts` wait in it; every post is noted, `/words/send-now` answers `sent`. */
async function withPosts(id: string, texts: string[], sent: () => Response = () => new Response('{"sent":true}', { status: 200 })) {
  const posts: string[] = [];
  render(<SessionScreen id={id} />);
  await waitFor(() => expect(calls.some((c) => c.url === `/api/sessions/${id}/stream`)).toBe(true));
  const original = globalThis.fetch as unknown as (url: string, init?: RequestInit) => Promise<Response>;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const op = /\/(messages|interrupt|words\/send-now)$/.exec(url)?.[1];
    if (op === undefined || init?.method !== 'POST') return original(url, init);
    posts.push(op === 'messages' ? `say ${(JSON.parse(init.body as string) as { text: string }).text}` : op);
    if (op === 'words/send-now') return sent();
    return new Response(JSON.stringify(op === 'messages' ? { mode: 'joined', workflowId: 't1' } : {}), { status: 200 });
  }));
  await emit([...toolRunning, { seq: 3, type: 'words.waiting', texts }]);
  if (texts.length > 0) await screen.findAllByTestId('waiting-message');
  return { posts, input: screen.getByLabelText('Message') as HTMLTextAreaElement };
}

test('waiting messages are sent now with one button, under the last of them', async () => {
  const { posts } = await withPosts('n1', ['also this', 'and that']);
  const [first, last] = screen.getAllByTestId('waiting-message');
  expect(within(first).queryByTestId('send-waiting-now')).toBeNull();
  await act(async () => { fireEvent.click(within(last).getByRole('button', { name: 'Send now' })); });
  expect(posts).toEqual(['words/send-now']);
});

// invariant — Ctrl+Enter never cuts an answer nothing waits in.
test.each([
  ['what is written is sent into the answer first', ['also this'], 'and that', ['say and that', 'words/send-now']],
  ['with nothing written, what waits is sent', ['also this'], '', ['words/send-now']],
  ['with nothing written and nothing waiting, nothing happens', [], '', []],
  ['the word that stops the answer stops it once', ['also this'], 'stop', ['interrupt']],
])('Ctrl+Enter: %s', async (name, waits, typed, expected) => {
  const { posts, input } = await withPosts(`n-${name.replace(/\W/g, '')}`, waits);
  if (typed) fireEvent.change(input, { target: { value: typed } });
  await act(async () => { fireEvent.keyDown(input, { key: 'Enter', ctrlKey: true }); });
  await waitFor(() => expect(posts).toEqual(expected));
});

test('Esc stops the answer, keeps what is being written, and the turn the waiting messages open can be stopped again', async () => {
  const { posts, input } = await withPosts('n3', ['also this']);
  fireEvent.change(input, { target: { value: 'half a tho' } });
  await act(async () => { fireEvent.keyDown(input, { key: 'Escape' }); });
  expect(posts).toEqual(['interrupt']);
  await act(async () => { fireEvent.keyDown(input, { key: 'Escape' }); });
  expect(posts).toEqual(['interrupt']);
  await emit([{ seq: 4, type: 'workflow.completed', workflowId: 't1', status: 'interrupted' }, { seq: 4, type: 'words.waiting', texts: [] }]);
  expect(waitingTexts()).toEqual(['also this']);
  await emit([{ seq: 5, type: 'workflow.started', workflowId: 't2' },
    { seq: 6, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2', text: 'also this' } }]);
  expect(waitingTexts()).toEqual([]);
  expect(input.value).toBe('half a tho');
  await act(async () => { fireEvent.keyDown(input, { key: 'Escape' }); });
  expect(posts).toEqual(['interrupt', 'interrupt']);
});

test('when it is not known whether the waiting messages were sent now, the person is told and they still wait', async () => {
  await withPosts('n4', ['also this'], () => new Response('{}', { status: 500 }));
  await act(async () => { fireEvent.click(screen.getByTestId('send-waiting-now')); });
  expect(await screen.findByText(/Could not confirm the message was sent/)).toBeTruthy();
  expect(waitingTexts()).toEqual(['also this']);
});

test('a message sent here and withdrawn on another screen leaves this one too', async () => {
  render(<SessionScreen id="w7" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/w7/stream')).toBe(true));
  await emit(toolRunning);
  fetchJoined();
  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'also this' } });
  await act(async () => { fireEvent.click(screen.getByTestId('send')); });
  await emit([{ seq: 3, type: 'words.waiting', texts: ['also this'], withdrawable: true }]);
  expect(waitingTexts()).toEqual(['also this']);
  await emit([{ seq: 3, type: 'words.waiting', texts: [] }]);
  expect(screen.queryByTestId('waiting-message')).toBeNull();
});

test('words the answer took in look like any other and part what it did before them from what it did after', async () => {
  const call = (id: string, name: string) => ({ type: 'toolCall', id, name, state: 'ok' });
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit([
    ...toolRunning,
    { seq: 4, type: 'node.completed', workflowId: 't1', node: call('tc1', 'RunQuery') },
    { seq: 5, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'j1', text: 'also this', joined: true } },
    { seq: 6, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'j2', text: 'and that', joined: true } },
    { seq: 7, type: 'node.completed', workflowId: 't1', node: call('tc2', 'ListTables') },
    { seq: 8, type: 'node.completed', workflowId: 't1', node: call('tc3', 'ListTables') },
    { seq: 9, type: 'workflow.completed', workflowId: 't1', status: 'completed' },
    { seq: 10, type: 'session.updated', state: 'idle' },
  ] as StreamEvent[]);

  const lines = [...document.querySelectorAll('[data-testid="progress"] .tool-trace__text, .message-user-bubble')].map((e) => e.textContent);
  expect(lines).toEqual(['Used RunQuery', 'also this', 'and that', 'Used ListTables']);
});

test('an answer the person stopped keeps its words and ends with one line that says so, with no continue button', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'Half an ans' } },
    { seq: 3, type: 'workflow.completed', workflowId: 't1', status: 'interrupted' },
    { seq: 4, type: 'session.updated', state: 'idle' },
  ]);

  const mark = await screen.findByText('Stopped');
  expect(screen.getByText('Half an ans').compareDocumentPosition(mark) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(screen.queryByTestId('cut-off-resume')).toBeNull();
});

test('a turn the server cut off leaves one line where it ended and a continue button that sends into the same conversation', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(toolRunning);
  expect(screen.getByTestId('stop-workflow')).toBeTruthy();

  // The sweep ended the turn behind the open screen — nothing else arrives, no reload.
  await emit([
    { seq: 4, type: 'workflow.completed', workflowId: 't1', status: 'interrupted', error: { code: 'workflow.owner_lost' } },
    { seq: 5, type: 'session.updated', state: 'idle' },
  ]);

  expect(await screen.findByText('The connection dropped before the whole answer arrived.')).toBeTruthy();
  expect(screen.queryByTestId('stop-workflow')).toBeNull();
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    return url.endsWith('/messages') ? new Response(JSON.stringify({ workflowId: 't2', mode: 'started' }), { status: 200 })
      : url.endsWith('/stream') ? openStream() : new Response(JSON.stringify(detail), { status: 200 });
  }));
  fireEvent.click(screen.getByTestId('cut-off-resume'));
  await waitFor(() => {
    const sent = calls.find((c) => c.url === '/api/sessions/c1/messages');
    expect(JSON.parse(String(sent?.init?.body)).text).toBe('Please continue from where you were cut off.');
  });

  // Once something runs again the button is gone.
  await emit([{ seq: 6, type: 'workflow.started', workflowId: 't2' }]);
  expect(screen.queryByTestId('cut-off-resume')).toBeNull();
});

function fetchJoined() {
  const original = globalThis.fetch as unknown as (url: string, init?: RequestInit) => Promise<Response>;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) =>
    url.endsWith('/messages')
      ? (calls.push({ url, init }), new Response(JSON.stringify({ workflowId: 't1', mode: 'joined' }), { status: 200 }))
      : original(url, init)));
}

const ada = { id: 'person:a', kind: 'person', name: 'Ada' };
const bo = { id: 'person:b', kind: 'person', name: 'Bo' };
const agent = { id: 'agent-c1', kind: 'agent', name: 'default' };
const talk: StreamEvent[] = [
  { seq: 1, type: 'message.completed', message: { type: 'userMessage', id: 'u1', text: 'lunch?', author: { kind: 'person', id: 'person:a', name: 'Ada' } } },
  { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'hello', author: { kind: 'agent', id: 'agent-c1' } } },
];

test('with two people it names the participants and who wrote each message, the agent included', async () => {
  detail = { members: [ada, bo, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(talk);

  await waitFor(async () => expect((await screen.findByTestId('members')).getAttribute('title')).toBe('Ada, Bo, default'));
  // the agent's turn folds into one line; its own entries are read in the side panel
  expect((await screen.findAllByTestId('author')).map((n) => n.textContent)).toEqual(['Ada']);
  fireEvent.click(screen.getByTestId('workflow-t1'));
  const panel = await screen.findByTestId('workflow-panel');
  // the agent entry carries no name — the participant list gives it
  expect([...panel.querySelectorAll('[data-testid="author"]')].map((n) => n.textContent)).toEqual(['default']);
});

test('with two people the room has no phase line, and the turn line says how many entries it holds', async () => {
  detail = { members: [ada, bo, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(talk);

  expect((await screen.findByTestId('workflow-t1')).textContent).toContain('1 replies');
  expect(screen.getByTestId('workflow-t1').textContent).toContain('hello');
  expect(screen.queryByTestId('phase')).toBeNull();
});

test('a finished turn that left nothing for me says the answer went only to the person who called', async () => {
  detail = { members: [ada, bo, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't9' },
    { seq: 2, type: 'message.completed', workflowId: 't9', message: { type: 'userMessage', id: 'u9', text: '@default how many?', author: { kind: 'person', id: 'person:b', name: 'Bo' } } },
    { seq: 3, type: 'workflow.completed', workflowId: 't9', status: 'completed' },
  ]);

  const line = await screen.findByTestId('workflow-t9');
  expect(line.tagName).toBe('P');
  expect(line.textContent).toBe('The agent\'s answer is visible only to the person who called it');
});

test('with two people a stopped turn says so on its line, and one that left nothing for me still says whose answer it was', async () => {
  detail = { members: [ada, bo, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit([...talk,
    { seq: 3, type: 'workflow.completed', workflowId: 't1', status: 'interrupted' },
    { seq: 4, type: 'workflow.started', workflowId: 't9' },
    { seq: 5, type: 'workflow.completed', workflowId: 't9', status: 'interrupted' },
  ]);

  const line = await screen.findByTestId('workflow-t1');
  expect(line.textContent).toContain('1 replies');
  expect(line.textContent).toContain('Stopped');
  expect(line.textContent).toContain('hello');
  expect(screen.getByTestId('workflow-t9').textContent).toBe('The agent\'s answer is visible only to the person who called it');
});

test('with one person it looks as before: no participant line change of meaning and no author names', async () => {
  detail = { members: [ada, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(talk);

  expect(await screen.findByText('lunch?')).toBeTruthy();
  expect(screen.queryByTestId('author')).toBeNull();
});

test('a message that called no agent says it stayed among the people', async () => {
  detail = { members: [ada, bo, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    return url.endsWith('/messages') ? new Response(JSON.stringify({ mode: 'posted' }), { status: 200 })
      : url.endsWith('/stream') ? openStream() : new Response(JSON.stringify(detail), { status: 200 });
  }));

  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'lunch?' } });
  fireEvent.click(screen.getByTestId('send'));
  expect(await screen.findByText(/call the agent with @name/)).toBeTruthy();
});

const forAda: StreamEvent[] = [
  { seq: 1, type: 'workflow.started', workflowId: 't1' },
  { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'three tables', visibility: 'requester', author: { kind: 'agent', id: 'agent-c1' } } },
  { seq: 3, type: 'workflow.completed', workflowId: 't1', status: 'completed' },
];

test('with two people what the agent made for me says it is mine alone and the finished turn offers to share it, once', async () => {
  detail = { members: [ada, bo, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(forAda);

  fireEvent.click(await screen.findByTestId('workflow-t1'));
  expect(await screen.findByTestId('only-you')).toBeTruthy();
  fireEvent.click(await screen.findByTestId('share-workflow'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/workflows/t1/share' && c.init?.method === 'POST')).toBe(true));

  // the share comes back as the same entry without the mark: the label and the button go away
  await emit([{ seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'three tables', author: { kind: 'agent', id: 'agent-c1' } } }]);
  await waitFor(() => expect(screen.queryByTestId('only-you')).toBeNull());
  expect(screen.queryByTestId('share-workflow')).toBeNull();
});

test('a turn that is still running is not offered for sharing and one person never sees the mark or the button', async () => {
  detail = { members: [ada, bo, agent] };
  const { unmount } = render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(forAda.slice(0, 2));
  fireEvent.click(await screen.findByTestId('workflow-t1'));
  expect(await screen.findByTestId('only-you')).toBeTruthy();
  expect(screen.queryByTestId('share-workflow')).toBeNull();
  unmount();
  cleanup();

  detail = { members: [ada, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  await emit(forAda);
  expect(await screen.findByText('three tables')).toBeTruthy();
  expect(screen.queryByTestId('only-you')).toBeNull();
  expect(screen.queryByTestId('share-workflow')).toBeNull();
});

test('a subagent is one collapsed line and its tool calls sit inside it, not beside the parent\'s own', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));

  await emit([
    { seq: 1, type: 'session.updated', state: 'running' },
    { seq: 2, type: 'workflow.started', workflowId: 't1' },
    { seq: 3, type: 'node.started', workflowId: 't1', node: { type: 'toolCall', id: 'd1', name: 'delegate', state: 'run', startedAt: Date.now() } },
    { seq: 4, type: 'node.started', workflowId: 't1', node: { type: 'task', id: 'tk1', title: 'revenue of 2025', state: 'run', parentId: 'd1' } },
    { seq: 5, type: 'node.started', workflowId: 't1', node: { type: 'toolCall', id: 'c1', name: 'ListTables', state: 'run', parentId: 'tk1', startedAt: Date.now() } },
    { seq: 6, type: 'node.started', workflowId: 't1', node: { type: 'task', id: 'tk1', title: 'revenue of 2025', state: 'run', parentId: 'd1', lastTool: 'ListTables' } },
  ]);

  const task = await screen.findByTestId('task-tk1');
  expect(task.tagName).toBe('DETAILS');
  expect((task as HTMLDetailsElement).open).toBe(false);
  expect(task.textContent).toContain('revenue of 2025');
  expect(task.textContent).toContain('Last tool: ListTables');
  expect(task.textContent).toContain('1 tool calls');
  expect(task.querySelector('[data-testid="tool-c1"]')).not.toBeNull();
  // 자식의 도구 호출은 목록에 두 번 나오지 않는다 — task 안에만 있다.
  expect(screen.getAllByTestId('tool-c1')).toHaveLength(1);
  expect(task.contains(screen.getByTestId('progress'))).toBe(false);
  expect(screen.getByTestId('progress').textContent).toContain('delegate');

  await emit([{ seq: 7, type: 'node.completed', workflowId: 't1', node: { type: 'task', id: 'tk1', title: 'revenue of 2025', state: 'stopped', parentId: 'd1', lastTool: 'ListTables' } }]);
  expect(screen.getByTestId('task-tk1').textContent).toContain('Stopped');
  expect(screen.getByTestId('task-tk1').textContent).not.toContain('Last tool');
});

test('a write waiting for confirmation shows what it writes and posts the person\'s answer once', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.started', workflowId: 't1', node: { type: 'confirmation', id: 'k1', tool: 'EditSemantic', summary: ['rename a column'], rowCap: 100, state: 'waiting', origin: 'declared' } },
    caughtUp,
  ]);

  const card = await screen.findByTestId('confirm-k1');
  expect(card.textContent).toContain('EditSemantic');
  expect(card.textContent).toContain('rename a column');
  expect(card.textContent).toContain('Up to 100 rows');
  fireEvent.click(screen.getByTestId('confirm-run'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/decisions' && c.init?.method === 'POST')).toBe(true));
  const sent = calls.find((c) => c.url === '/api/sessions/c1/decisions');
  expect(JSON.parse(String(sent?.init?.body))).toEqual({ confirmationId: 'k1', decision: 'approve' });
  // 답한 카드는 곧바로 입력창 위에서 빠진다.
  await waitFor(() => expect(screen.queryByTestId('waiting-cards')).toBeNull());

  await emit([{ seq: 3, type: 'node.completed', workflowId: 't1', node: { type: 'confirmation', id: 'k1', tool: 'EditSemantic', summary: ['rename a column'], state: 'approved', decidedAt: new Date(2026, 0, 2, 9, 5).getTime(), origin: 'declared' } }]);
  await waitFor(() => expect(screen.queryByTestId('confirm-run')).toBeNull());
  // 단추 자리가 보낸 시각으로 바뀐다.
  expect(screen.getByTestId('confirm-done').textContent).toMatch(/^Approved · .*09:05/);
});

test('a card with changes and a secret field shows the change, keeps Run off until the input is filled, and sends the typed value only in the decision', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    {
      seq: 2, type: 'node.started', workflowId: 't1',
      node: {
        type: 'confirmation', id: 'k1', tool: 'EditSettings', summary: ['Change Settings, LLM tab, providers: Main'],
        changes: [{ target: 'url', from: 'https://old.example', to: 'https://new.example' }, { target: 'credentials', from: 'stored', to: 'replaced with what is typed on this card' }],
        warning: 'Conversations using it fall back to the default.', secretFields: ['apiKey'], state: 'waiting', origin: 'declared',
      },
    },
    caughtUp,
  ]);

  const card = await screen.findByTestId('confirm-k1');
  expect(screen.getByTestId('confirm-changes-k1').textContent).toContain('https://new.example');
  expect(card.textContent).toContain('Conversations using it fall back to the default.');
  const approve = screen.getByTestId('confirm-run') as HTMLButtonElement;
  expect(approve.disabled).toBe(true);

  const input = screen.getByTestId('confirm-secret-apiKey') as HTMLInputElement;
  expect(input.type).toBe('password');
  fireEvent.change(input, { target: { value: 'typed-on-the-card' } });
  expect((screen.getByTestId('confirm-run') as HTMLButtonElement).disabled).toBe(false);
  fireEvent.click(screen.getByTestId('confirm-run'));

  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/decisions')).toBe(true));
  const sent = calls.find((c) => c.url === '/api/sessions/c1/decisions');
  expect(JSON.parse(String(sent?.init?.body))).toEqual({ confirmationId: 'k1', decision: 'approve', secrets: { apiKey: 'typed-on-the-card' } });
  // the typed value is gone from the screen once it has been sent
  await waitFor(() => expect((screen.getByTestId('confirm-secret-apiKey') as HTMLInputElement).value).toBe(''));
  expect(document.body.textContent).not.toContain('typed-on-the-card');
});

test('a card decided on the secret page links to quring\'s own page only while it waits, and an address elsewhere gets no link', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  const card = (id: string, page: string, state = 'waiting') => ({
    type: 'confirmation', id, tool: 'EditDbSources', summary: ['Change a DB Source'], page, state, origin: 'declared',
  });
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.started', workflowId: 't1', node: card('k1', '/quvi-bot/secret-card?card=abc.def') },
    { seq: 3, type: 'node.started', workflowId: 't1', node: card('k2', 'https://elsewhere.example/quvi-bot/secret-card?card=abc') },
    caughtUp,
  ]);

  const link = await screen.findByTestId('confirm-page-k1');
  expect(link.getAttribute('href')).toBe('/quvi-bot/secret-card?card=abc.def');
  expect(link.getAttribute('target')).toBe('_blank');
  fireEvent.click(screen.getByTestId('waiting-next'));
  await screen.findByTestId('confirm-k2');
  expect(screen.queryByTestId('confirm-page-k2')).toBeNull();

  await emit([{ seq: 4, type: 'node.completed', workflowId: 't1', node: card('k1', '/quvi-bot/secret-card?card=abc.def', 'approved') }]);
  await waitFor(() => expect(screen.queryByTestId('confirm-page-k1')).toBeNull());
});

test('a value the confirmed write made is shown once on the card from the decision answer and then cleared', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) return openStream();
    if (url.endsWith('/decisions')) return new Response(JSON.stringify({ issued: [{ name: 'password', value: 'issued-pw-1' }] }), { status: 200 });
    return new Response(JSON.stringify(detail), { status: 200 });
  }));
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.started', workflowId: 't1', node: { type: 'confirmation', id: 'k1', tool: 'EditPeople', summary: ['Change People, Users tab'], state: 'waiting', origin: 'declared' } },
    caughtUp,
  ]);

  fireEvent.click(await screen.findByTestId('confirm-run'));
  const issued = await screen.findByTestId('confirm-issued-k1');
  expect(issued.textContent).toContain('issued-pw-1');
  // What it is, how it is handed over, and what to do when it is lost.
  expect(issued.textContent).toContain('Temporary password');
  expect(issued.textContent).toContain('change it when they first sign in');
  expect(issued.textContent).toContain("reset this account's password");
  const writeText = vi.fn(async () => undefined);
  vi.stubGlobal('navigator', Object.assign(Object.create(navigator), { clipboard: { writeText } }));
  fireEvent.click(screen.getByTestId('confirm-issued-copy'));
  expect(writeText).toHaveBeenCalledWith('issued-pw-1');
  await screen.findByText('Copied');
  expect(issued.textContent).toContain('issued-pw-1');
  fireEvent.click(screen.getByText('I have saved it, close'));
  await waitFor(() => expect(document.body.textContent).not.toContain('issued-pw-1'));
});

test('rejecting a card with a secret field sends no secret', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.started', workflowId: 't1', node: { type: 'confirmation', id: 'k1', tool: 'EditSettings', summary: ['x'], secretFields: ['apiKey'], state: 'waiting', origin: 'declared' } },
    caughtUp,
  ]);
  fireEvent.change(await screen.findByTestId('confirm-secret-apiKey'), { target: { value: 'typed-on-the-card' } });
  fireEvent.click(screen.getByText('Reject'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/decisions')).toBe(true));
  const sent = calls.find((c) => c.url === '/api/sessions/c1/decisions');
  expect(JSON.parse(String(sent?.init?.body))).toEqual({ confirmationId: 'k1', decision: 'reject' });
});

test('a refused decision leaves the confirmation answerable again', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) return openStream();
    if (url.endsWith('/decisions')) return new Response('', { status: 403 });
    return new Response(JSON.stringify(detail), { status: 200 });
  }));
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.started', workflowId: 't1', node: { type: 'confirmation', id: 'k1', tool: 'EditSemantic', summary: ['rename a column'], state: 'waiting', origin: 'declared' } },
    caughtUp,
  ]);

  fireEvent.click(await screen.findByTestId('confirm-run'));
  // the refusal carried no sentence, so the general one stands — never the status code
  expect((await screen.findByRole('alert')).textContent).toBe('An error occurred.');
  // 알림이 먼저 뜨고, 단추는 거절이 카드에 닿은 뒤에 풀린다.
  await waitFor(() => expect((screen.getByTestId('confirm-run') as HTMLButtonElement).disabled).toBe(false));
  expect((screen.getByText('Reject') as HTMLButtonElement).disabled).toBe(false);
});

test('with two people @ offers the participants, agents first, and picking one writes its name', async () => {
  detail = { members: [ada, bo, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(screen.getByText('Mention')).toBeTruthy());

  fireEvent.click(screen.getByText('Mention'));
  const list = await screen.findByTestId('mention-list');
  expect([...list.querySelectorAll('b')].map((b) => b.textContent)).toEqual(['default', 'Ada', 'Bo']);
  fireEvent.mouseDown(list.querySelectorAll('li')[0]);
  expect((screen.getByLabelText('Message') as HTMLTextAreaElement).value).toBe('@default ');
  expect(screen.queryByTestId('mention-list')).toBeNull();
});

test('with one person there is nothing to mention', async () => {
  detail = { members: [ada, agent] };
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  expect(screen.queryByText('Mention')).toBeNull();
});

test('a data answer leaves a data box, not tables in the tool row; the box opens the result panel at the last successful item, read as the viewer, a refusal shown as written', async () => {
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue(null);
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) return openStream();
    if (url.startsWith('/api/chat-surfaces')) return new Response(JSON.stringify({ surfaces: { sqlEditor: true, sqlSteps: true, resultExport: true } }), { status: 200 });
    if (url.includes('/tables/1')) {
      return new Response(JSON.stringify({ code: 'table.refused', message: "'workflowId' is not one you may read" }), { status: 403 });
    }
    if (url.includes('/tables/0')) {
      return new Response(JSON.stringify({ columns: [{ name: 'region', label: 'Region' }, { name: 'sales' }], rows: [['North', 120]], offset: 0 }), { status: 200 });
    }
    return new Response(JSON.stringify(detail), { status: 200 });
  }));
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  // SQL 자리가 서는 사람(Universe Admin) — 실패한 조회까지 센다. 정책은 페이지에 한 번 읽는다.
  applySurfacePolicy(true);
  await emit([
    ...toolRunning,
    { seq: 4, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'AskData', state: 'ok', tables: [
      { sql: 'SELECT region, sales FROM t', columns: [{ name: 'region', label: 'Region' }, { name: 'sales' }], rowCount: 1 },
      { sql: 'SELECT x FROM t', columns: [{ name: 'x' }], rowCount: 3 },
      { sql: 'SELECT amount FROM t', error: 'SQL_EXECUTION_ERROR: column "amount" does not exist', columns: [] },
    ] } },
    { seq: 5, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'done', phase: 'final' } },
    { seq: 6, type: 'workflow.completed', workflowId: 't1' },
  ]);

  // 표는 도구 호출 줄에 서지 않는다 — 「표 위치」가 패널(기본)이면 답에도 없다. 답에는 그리로 가는 상자가 선다.
  const box = await screen.findByTestId('data-box-t1');
  expect(screen.queryByTestId('table-tc1-0')).toBeNull();
  expect(box.textContent).toContain('Answer table 3 rows · Intermediate queries (1) · 1 queries not run');
  expect(screen.getByTestId('workspace').hasAttribute('inert')).toBe(true);
  expect(calls.some((c) => c.url.includes('/tables/'))).toBe(false);

  // 보이스가 이름으로 여는 것도 사람이 누른 것과 같다.
  const name = box.querySelector('.result-box__title')!.textContent!;
  expect(await workCanvas('open')).toMatchObject({ outcome: 'ok', open: true });
  expect(await workCanvas('close')).toMatchObject({ outcome: 'ok', open: false });
  expect(await workCanvas('open', name)).toMatchObject({ outcome: 'ok', open: true });
  // 마지막 성공 항목(행이 나온 것 중 마지막 — 두 번째)의 탭으로 열리고, 그 행은 지금 보는 사람으로 읽는다. 거절은 쓴 그대로다.
  await waitFor(() => expect(screen.getByTestId('workspace').hasAttribute('inert')).toBe(false));
  expect(box.getAttribute('aria-pressed')).toBe('true');
  await waitFor(() => expect(screen.getByTestId('db-view-body').textContent).toContain("'workflowId' is not one you may read"));
  expect(calls.some((c) => c.url === '/api/sessions/c1/workflows/t1/nodes/tc1/tables/1?offset=0')).toBe(true);
  expect(calls.some((c) => c.url.includes('/tables/2'))).toBe(false);
});

test('the header shows the conversation title, never its id, and a rename posts the title and tells the list', async () => {
  render(<SessionScreen id="c-6840aab8" />);
  expect((await screen.findByRole('heading', { level: 2 })).textContent).toBe('Untitled conversation');
  expect(screen.queryByText('c-6840aab8')).toBeNull();

  const told = vi.fn();
  window.addEventListener(SESSIONS_CHANGED, told);
  detail = { title: 'Q4 plan' };
  fireEvent.click(screen.getByTestId('rename-session'));
  const input = screen.getByLabelText('Conversation title') as HTMLInputElement;
  fireEvent.change(input, { target: { value: '  Q4 plan  ' } });
  fireEvent.keyDown(input, { key: 'Enter' });

  await waitFor(() => expect(screen.getByRole('heading', { level: 2 }).textContent).toBe('Q4 plan'));
  const rename = calls.find((c) => c.url === '/api/sessions/c-6840aab8' && c.init?.method === 'POST');
  expect(JSON.parse(String(rename?.init?.body))).toEqual({ title: 'Q4 plan' });
  expect(told).toHaveBeenCalled();
  window.removeEventListener(SESSIONS_CHANGED, told);
});

test('a file the turn made is a chip under the answer that opens it beside, and is downloaded from there', async () => {
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:x'), revokeObjectURL: vi.fn() }));
  const save = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));

  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.completed', workflowId: 't1', node: { type: 'file', id: 'f1', name: 'outputs/summary.csv', size: 2048 } },
  ]);
  const chip = await screen.findByTestId('file-f1');
  expect(chip.textContent).toContain('summary.csv');
  expect(chip.textContent).toContain('2 KB');

  fireEvent.click(chip);
  await waitFor(() => expect(chip.getAttribute('aria-pressed')).toBe('true'));
  expect(save).not.toHaveBeenCalled();
  fireEvent.click(screen.getByTestId('canvas-download'));
  await waitFor(() => expect(save).toHaveBeenCalled());
  expect(calls.some((c) => c.url === '/api/sessions/c1/files/content?name=outputs%2Fsummary.csv')).toBe(true);
  save.mockRestore();
});

// A message takes the composer's chips with it, as in a general chat; the files stay in the conversation and keep counting.
test('with attachments offered, an uploaded file goes into the workspace, its name goes with the message once, and its chip leaves the input', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) return openStream();
    if (url === '/api/capabilities') return new Response(JSON.stringify({ features: { attachments: true } }), { status: 200 });
    if (url.startsWith('/api/sessions/c1/files?name=')) {
      return new Response(JSON.stringify({ items: [{ name: 'sales.csv', size: 20 }] }), { status: 200 });
    }
    return new Response(JSON.stringify(detail), { status: 200 });
  }));
  render(<SessionScreen id="c1" />);

  const input = await screen.findByTestId('attach-input');
  fireEvent.change(input, { target: { files: [new File(['region,sales\n'], 'sales.csv', { type: 'text/csv' })] } });
  expect((await screen.findByTestId('attached')).textContent).toContain('sales.csv');
  const upload = calls.find((c) => c.url === '/api/sessions/c1/files?name=sales.csv');
  expect(upload?.init?.method).toBe('POST');

  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'summarize it' } });
  fireEvent.click(screen.getByTestId('send'));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/messages')).toBe(true));
  const sent = JSON.parse(calls.find((c) => c.url === '/api/sessions/c1/messages')?.init?.body as string) as { text: string; attachments?: string[] };
  expect(sent.text).toBe('summarize it');
  expect(sent.attachments).toEqual(['sales.csv']);
  await waitFor(() => expect(screen.queryByTestId('attached')).toBeNull());

  await waitFor(() => expect((screen.getByLabelText('Message') as HTMLTextAreaElement).value).toBe(''));
  fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'and by month?' } });
  fireEvent.click(screen.getByTestId('send'));
  await waitFor(() => expect(calls.filter((c) => c.url === '/api/sessions/c1/messages').length).toBe(2));
  const again = JSON.parse(calls.filter((c) => c.url === '/api/sessions/c1/messages')[1].init?.body as string) as { attachments?: string[] };
  expect(again.attachments ?? []).toEqual([]);
});

test('a zip stands as one chip, and the person is told when not every file inside it was unpacked', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) return openStream();
    if (url === '/api/capabilities') return new Response(JSON.stringify({ features: { attachments: true } }), { status: 200 });
    if (url.startsWith('/api/sessions/c1/files?name=')) {
      return new Response(JSON.stringify({ items: [{ name: 'bundle.zip', size: 20, attached: true, partlyUnpacked: true },
        { name: 'bundle/sales.csv', size: 20 }] }), { status: 200 });
    }
    return new Response(JSON.stringify(detail), { status: 200 });
  }));
  render(<SessionScreen id="c1" />);

  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [new File(['PK'], 'bundle.zip')] } });

  const chips = await screen.findByTestId('attached');
  expect(chips.textContent).toContain('bundle.zip');
  expect(chips.textContent).not.toContain('sales.csv');
  expect(await screen.findByText(/Some files inside the zip were not unpacked.*bundle\.zip/)).toBeTruthy();
});

// The two of one name are different files: opening the wrong one would be told as done.
// Rule: QAP-C29
test('asked by name, a file the person attached opens beside, and one that shares its name with a made one is asked about', async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) return openStream();
    if (url === '/api/sessions/c1/files') {
      return new Response(JSON.stringify({ items: [...['sales.csv', 'notes.txt'].map((name) => ({ name, size: 9, attached: true })), { name: 'outputs/sales.csv', size: 9 }] }), { status: 200 });
    }
    return new Response(JSON.stringify(detail), { status: 200 });
  }));
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/files')).toBe(true));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'compare', attachments: ['sales.csv', 'notes.txt', 'gone.txt'].map((name) => ({ name, size: 9 })) } },
    { seq: 3, type: 'node.completed', workflowId: 't1', node: { type: 'file', id: 'f1', name: 'outputs/sales.csv', size: 9 } },
  ]);
  await screen.findByTestId('file-f1');

  expect(await workCanvas('open', 'notes')).toMatchObject({ outcome: 'ok', front: 'notes.txt' });
  expect(await workCanvas('open', 'gone.txt')).toMatchObject({ outcome: 'none' });
  const asked = await workCanvas('open', 'sales.csv') as { outcome: string; files: string[] };
  expect(asked.outcome).toBe('several');
  await workCanvas('open', asked.files.find((name) => name.includes('attached'))!);
  await waitFor(() => expect(calls.some((c) => c.url.includes('files/content?name=sales.csv'))).toBe(true));
  expect(calls.some((c) => c.url.includes('name=outputs%2Fsales.csv'))).toBe(false);
  // The one that stands in front already is not taken for the other.
  expect(await workCanvas('open', 'sales.csv')).toMatchObject({ outcome: 'several' });
  // Nor by a part of the name, with the tab in front or behind another.
  expect(await workCanvas('open', 'sal')).toMatchObject({ outcome: 'several' });
  expect(await workCanvas('open', 'notes')).toMatchObject({ outcome: 'ok', front: 'notes.txt' });
  expect(await workCanvas('open', 'sal')).toMatchObject({ outcome: 'several', front: 'notes.txt' });
});

test('a reopened conversation puts no chip in the input, its files still count toward the limits, and the attachment list opened by the refusal takes a file out', async () => {
  // Two of these fill the total, so any third file is over it until one is taken down.
  const size = Math.floor(MAX_TOTAL_BYTES / 2);
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) return openStream();
    if (url === '/api/capabilities') return new Response(JSON.stringify({ features: { attachments: true, attachmentLimits: SET } }), { status: 200 });
    if (url === '/api/sessions/c1/files') {
      return new Response(JSON.stringify({ items: [{ name: 'sales.csv', size, attached: true },
        { name: 'b.csv', size, attached: true }, { name: 'outputs/summary.csv', size: 20 }] }), { status: 200 });
    }
    if (url.startsWith('/api/sessions/c1/files/delete?name=')) return new Response(JSON.stringify({ items: [] }), { status: 200 });
    if (url.startsWith('/api/sessions/c1/files?name=')) return new Response(JSON.stringify({ items: [{ name: 'c.csv', size: 20 }] }), { status: 200 });
    return new Response(JSON.stringify(detail), { status: 200 });
  }));
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/files')).toBe(true));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'compare', attachments: [{ name: 'sales.csv', size }, { name: 'b.csv', size }] } },
  ]);
  expect(await screen.findByTestId('sent-u1')).toBeTruthy();
  expect(screen.queryByTestId('attached')).toBeNull();

  // The files held count toward the total of text files, as web_quvi's AttachmentManager counts the chips beside it.
  const third = new File(['x'], 'c.csv', { type: 'text/csv' });
  Object.defineProperty(third, 'size', { value: MAX_FILE_BYTES });
  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [third] } });
  expect(await screen.findByText(`The attachments exceed the total size limit (max ${formatLimit(MAX_TOTAL_BYTES)}): c.csv`)).toBeTruthy();

  // Only the list takes a sent file out, and it does not start on a button that would.
  expect(within(screen.getByTestId('sent-u1')).queryByLabelText('Remove')).toBeNull();
  const list = within(screen.getByTestId('attachments-modal'));
  expect(document.activeElement?.textContent).toBe('Close');
  expect(list.queryByText('outputs/summary.csv')).toBeNull();
  fireEvent.click(list.getByRole('button', { name: 'Take out sales.csv' }));
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/files/delete?name=sales.csv')).toBe(true));
  expect(calls.find((c) => c.url === '/api/sessions/c1/files/delete?name=sales.csv')?.init?.method).toBe('POST');
  await waitFor(() => expect(list.queryByText('sales.csv')).toBeNull());
  expect(list.getByText('b.csv')).toBeTruthy();

  // Short of a limit the list opens from a sent file's menu, and the input carries nothing for it.
  fireEvent.click(list.getByText('Close'));
  fireEvent.contextMenu(screen.getByTestId('sent-u1'));
  fireEvent.click(await screen.findByText('Attachments in this conversation'));
  expect(within(screen.getByTestId('attachments-modal')).getByText('b.csv')).toBeTruthy();
  fireEvent.click(within(screen.getByTestId('attachments-modal')).getByText('Close'));

  // The room it freed takes the third file.
  fireEvent.change(screen.getByTestId('attach-input'), { target: { files: [third] } });
  expect((await screen.findByTestId('attached')).textContent).toContain('c.csv');
});

const MAX_FILE_BYTES = 5 * 1024 * 1024;
const MAX_TOTAL_BYTES = 20 * 1024 * 1024;
const SET = { maxFiles: 20, maxFileBytes: MAX_FILE_BYTES, maxTotalBytes: MAX_TOTAL_BYTES };

function offering(features: Record<string, unknown>, server: Record<string, unknown> = {}, session: Record<string, unknown> = {}) {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) return openStream();
    if (url === '/api/capabilities') return new Response(JSON.stringify({ ...server, features }), { status: 200 });
    if (/^\/api\/sessions\/[^/]+\/files\?name=/.test(url)) {
      const name = decodeURIComponent(url.split('name=')[1]);
      return new Response(JSON.stringify({ items: [{ name, size: 20 }] }), { status: 200 });
    }
    return new Response(JSON.stringify({ ...detail, ...session }), { status: 200 });
  }));
}

const png = (name = 'shot.png', bytes = 10) => new File([new Uint8Array(bytes)], name, { type: 'image/png' });

test('an image is refused by name where image attachment is closed, and taken where it is open', async () => {
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:x'), revokeObjectURL: vi.fn() }));
  offering({ attachments: true });
  const { unmount } = render(<SessionScreen id="c1" />);
  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [png()] } });
  expect(await screen.findByText(/^Images cannot be attached .*: shot\.png$/)).toBeTruthy();
  expect(calls.some((c) => c.url.startsWith('/api/sessions/c1/files?name='))).toBe(false);
  unmount();

  calls = [];
  offering({ attachments: true, imageInput: true });
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.filter((c) => c.url === '/api/capabilities').length).toBe(1));
  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [png()] } });
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/files?name=shot.png')).toBe(true));
  await waitFor(() => expect(screen.getByTestId('attached').querySelector('img')).toBeTruthy());
});

// incident 2026-12-27 (#12407) — a jpg was refused where the conversation's own orchestrator takes images, and for as long as the
// screen stayed open after a restart: the screen went by the deployment's default and by what it read on opening alone.
// CW-I20 — a model that takes no image is no reason to refuse the file: programs and people use it. The person is told instead.
test('an image goes in whatever the model takes, and the person is told when what runs the conversation may not see it', async () => {
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:x'), revokeObjectURL: vi.fn() }));
  const available = [{ adapter: 'native', imageInput: false }, { adapter: 'claude', imageInput: true }];
  for (const [orchestrator, taken] of [['claude', true], ['native', false]] as const) {
    calls = [];
    offering({ attachments: true, imageAttachments: true, imageInput: !taken }, { orchestrator: { adapter: 'native', available } }, { orchestrator });
    const { unmount } = render(<SessionScreen id="c1" />);
    fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [png(`${orchestrator}.jpg`)] } });
    await waitFor(() => expect(calls.some((c) => c.url === `/api/sessions/c1/files?name=${orchestrator}.jpg`)).toBe(true));
    expect(await screen.findByTestId('attached')).toBeTruthy();
    if (!taken) expect(await screen.findByText(/^Attached as a file\. .*: native\.jpg$/)).toBeTruthy();
    else expect(screen.queryByText(/^Attached as a file\. .*: claude\.jpg$/)).toBeNull();
    unmount();
  }
});

test('a no read on opening is asked again when an image comes, so a model found out meanwhile is not said to be blind', async () => {
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:x'), revokeObjectURL: vi.fn() }));
  offering({ attachments: true, imageAttachments: true, imageInput: false });
  render(<SessionScreen id="c1" />);
  const input = await screen.findByTestId('attach-input');
  offering({ attachments: true, imageAttachments: true, imageInput: true });
  fireEvent.change(input, { target: { files: [png('later.jpg')] } });
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/files?name=later.jpg')).toBe(true));
  await waitFor(() => expect(calls.filter((c) => c.url === '/api/capabilities').length).toBe(2));
  expect(screen.queryByText(/^Attached as a file\. /)).toBeNull();
});

test('the composer holds files to the limits the server said, and a front proxy that refuses the size is named as such', async () => {
  offering({ attachments: true, attachmentLimits: { maxFiles: 20, maxMediaBytes: 50 * 1024 * 1024 } });
  const answered = globalThis.fetch;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => (String(url).includes('/files?name=')
    ? new Response('<html>413 Request Entity Too Large</html>', { status: 413 }) : answered(url, init))));
  render(<SessionScreen id="c1" />);
  const clip = (name: string, mb: number) => {
    const f = new File(['x'], name, { type: 'video/mp4' });
    Object.defineProperty(f, 'size', { value: mb * 1024 * 1024 });
    return f;
  };
  await waitFor(() => expect(calls.some((c) => c.url === '/api/capabilities')).toBe(true));
  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [clip('long.mp4', 51), clip('fits.mp4', 50)] } });
  expect(await screen.findByText('The file is too large (max 50MB): long.mp4')).toBeTruthy();
  expect(await screen.findByText(/^Upload failed: It is over the size the server's front accepts/)).toBeTruthy();
});

test('an image too large for the model is attached, and the person is told the agent sees a smaller copy', async () => {
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: vi.fn(() => 'blob:x'), revokeObjectURL: vi.fn() }));
  offering({ attachments: true, imageInput: true });
  const answered = globalThis.fetch;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => (String(url).includes('/files?name=')
    ? new Response(JSON.stringify({ items: [{ name: 'photo.jpg', size: 9_000_000, attached: true, shownReduced: true }] }), { status: 200 })
    : answered(url, init))));
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/capabilities')).toBe(true));
  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [png('photo.jpg')] } });
  expect(await screen.findByText(/the agent is shown a smaller copy.*: photo\.jpg$/)).toBeTruthy();
  expect((await screen.findByTestId('attached')).textContent).toBeTruthy();
});

test('one batch past the limits keeps what fits and names what does not', async () => {
  offering({ attachments: true, imageInput: true, attachmentLimits: SET });
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/capabilities')).toBe(true));
  const big = new File(['x'], 'big.csv', { type: 'text/csv' });
  Object.defineProperty(big, 'size', { value: MAX_FILE_BYTES + 1 });
  const huge = png('huge.png', MAX_FILE_BYTES + 1);
  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [big, huge, png('a.png')] } });
  expect(await screen.findByText(`The file is too large (max ${formatLimit(MAX_FILE_BYTES)}): big.csv`)).toBeTruthy();
  expect(screen.getByText(`The file is too large (max ${formatLimit(MAX_FILE_BYTES)}): huge.png`)).toBeTruthy();
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/files?name=a.png')).toBe(true));
  expect(calls.some((c) => c.url.includes('name=big.csv') || c.url.includes('name=huge.png'))).toBe(false);
});

/** A turn runs and notes.txt stands in the input; what is sent is answered by `answer`. */
async function runningWithAChip(id: string, answer: () => Response | Promise<Response>, name = 'notes.txt') {
  offering({ attachments: true });
  const original = globalThis.fetch as unknown as (url: string, init?: RequestInit) => Promise<Response>;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url.endsWith('/words/withdraw')) return withdrawn(true);
    if (!url.endsWith('/messages')) return original(url, init);
    calls.push({ url, init });
    return answer();
  }));
  render(<SessionScreen id={id} />);
  await waitFor(() => expect(calls.some((c) => c.url === `/api/sessions/${id}/stream`)).toBe(true));
  await emit(replayed([{ seq: 1, type: 'workflow.started', workflowId: 't1' }]));
  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [new File(['a'], name, { type: 'text/plain' })] } });
  // Its chip stands from the start of the upload; until the end the button does not send.
  await waitFor(() => expect(screen.getByTestId('attached').querySelector('[aria-busy]')).toBeNull());
  expect((await screen.findByTestId('attached')).textContent).toContain(name);
}
const sentOf = (id: string) => calls.filter((c) => c.url === `/api/sessions/${id}/messages`)
  .map((c) => JSON.parse(c.init?.body as string) as { text: string; attachments?: string[] });
const joined = () => new Response(JSON.stringify({ workflowId: 't1', mode: 'joined' }), { status: 200 });
function type(text: string) {
  fireEvent.change(screen.getByLabelText('Message'), { target: { value: text } });
  fireEvent.click(screen.getByTestId('send'));
}

// incident — 2026-12-29: a picture attached while an answer ran stayed behind in the input without a word, and the agent got the words alone.
test('while a turn runs the attachments go with the message, and stand under it while it waits and once it is taken', async () => {
  await runningWithAChip('f1', joined);
  type('also last year');
  await waitFor(() => expect(sentOf('f1')).toEqual([expect.objectContaining({ text: 'also last year', attachments: ['notes.txt'] })]));
  await waitFor(() => expect(screen.queryByTestId('attached')).toBeNull());
  expect(screen.getByTestId('waiting-message').textContent).toContain('notes.txt');

  await emit([{ seq: 1, type: 'words.waiting', texts: ['also last year'], attachments: [['notes.txt']] }]);
  expect(screen.getAllByTestId('waiting-message')).toHaveLength(1);
  expect(screen.getByTestId('waiting-message').textContent).toContain('notes.txt');

  // The turn ends before it took them: until the next one shows them, they stand with their file.
  await emit([{ seq: 2, type: 'workflow.completed', workflowId: 't1', status: 'completed' }, { seq: 2, type: 'words.waiting', texts: [] }]);
  expect(screen.getByTestId('waiting-message').textContent).toContain('notes.txt');
  await emit([{ seq: 3, type: 'workflow.started', workflowId: 't2' },
    { seq: 4, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2', text: 'also last year', attachments: [{ name: 'notes.txt', size: 20 }] } }]);
  expect(screen.queryByTestId('waiting-message')).toBeNull();
  expect(screen.getByTestId('sent-u2').textContent).toContain('notes.txt');
});

test('attachments alone go into a running answer too, and wait as one message', async () => {
  await runningWithAChip('f2', joined);
  fireEvent.click(screen.getByTestId('send'));
  await waitFor(() => expect(sentOf('f2')).toEqual([expect.objectContaining({ attachments: ['notes.txt'] })]));
  await emit([{ seq: 1, type: 'words.waiting', texts: ['📎 notes.txt'], attachments: [['notes.txt']], withdrawable: true }]);
  expect(screen.getAllByTestId('waiting-message')).toHaveLength(1);

  await act(async () => { fireEvent.click(screen.getByTestId('edit-waiting')); });
  expect((await screen.findByTestId('attached')).textContent).toContain('notes.txt');
  expect((screen.getByLabelText('Message') as HTMLTextAreaElement).value).toBe('');
});

test('a message that could not be sent into a running answer leaves its words and its attachments in the input', async () => {
  let answer!: (r: Response) => void;
  await runningWithAChip('f3', () => new Promise((r) => { answer = r; }));
  type('also last year');
  await waitFor(() => expect(screen.queryByTestId('attached')).toBeNull());
  await act(async () => { answer(new Response(JSON.stringify({ code: 'workflow.running', message: 'no' }), { status: 409 })); });
  expect((await screen.findByTestId('attached')).textContent).toContain('notes.txt');
  expect((screen.getByLabelText('Message') as HTMLTextAreaElement).value).toBe('also last year');
  expect(screen.queryByTestId('waiting-message')).toBeNull();
});

test('a message sent as the answer ends opens the next turn with its attachments', async () => {
  await runningWithAChip('f4', () => new Response(JSON.stringify({ workflowId: 't2', mode: 'started' }), { status: 200 }));
  type('also last year');
  await waitFor(() => expect(sentOf('f4')[0].attachments).toEqual(['notes.txt']));
  await emit([{ seq: 2, type: 'workflow.completed', workflowId: 't1', status: 'completed' }, { seq: 3, type: 'workflow.started', workflowId: 't2' },
    { seq: 4, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2', text: 'also last year', attachments: [{ name: 'notes.txt', size: 20 }] } }]);
  expect(screen.getByTestId('sent-u2').textContent).toContain('notes.txt');
  expect(screen.queryByTestId('waiting-message')).toBeNull();
  expect(screen.queryByTestId('attached')).toBeNull();
});

test.each(['edit-waiting', 'cancel-waiting'])('a message withdrawn with %s gives its attachments back to the input', async (button) => {
  await runningWithAChip(`f5-${button}`, joined);
  type('also last year');
  await waitFor(() => expect(screen.queryByTestId('attached')).toBeNull());
  await emit([{ seq: 1, type: 'words.waiting', texts: ['also last year'], attachments: [['notes.txt']], withdrawable: true }]);
  await act(async () => { fireEvent.click(screen.getByTestId(button)); });
  expect((await screen.findByTestId('attached')).textContent).toContain('notes.txt');
  expect((screen.getByLabelText('Message') as HTMLTextAreaElement).value).toBe(button === 'edit-waiting' ? 'also last year' : '');
});

test('with an attachment in the input the word to stop still stops the answer, and the attachment stays', async () => {
  await runningWithAChip('f6', joined);
  type('stop');
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/f6/interrupt')).toBe(true));
  expect(sentOf('f6')).toEqual([]);
  expect(screen.getByTestId('attached').textContent).toContain('notes.txt');
});

test('the files sent with a message stand as chips under it', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'summarize it', attachments: [{ name: 'sales.csv', size: 2048 }] } },
  ]);
  const chips = await screen.findByTestId('sent-u1');
  expect(chips.textContent).toContain('sales.csv');
  expect(chips.textContent).toContain('2 KB');
  expect(screen.getByText('summarize it').textContent).not.toContain('📎');
});

test('without a workspace there is no attach button', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/capabilities')).toBe(true));
  expect(screen.queryByTestId('attach-input')).toBeNull();
});

const askedNode = {
  type: 'question', id: 'q1', kind: 'ask', state: 'open',
  prompt: '[Period] Which date?\n1) Ship date — when the goods left\n2) Order date\n\n[Branch] Which branch?',
  questions: [
    { header: 'Period', question: 'Which date?', options: [{ label: 'Ship date', description: 'when the goods left' }, { label: 'Order date' }] },
    { header: 'Branch', question: 'Which branch?' },
  ],
} as const;

const asking: StreamEvent[] = [
  { seq: 1, type: 'session.updated', state: 'running' },
  { seq: 2, type: 'workflow.started', workflowId: 't1' },
  { seq: 3, type: 'node.started', workflowId: 't1', node: askedNode },
  { seq: 4, type: 'session.updated', state: 'asking' },
] as StreamEvent[];

test("a question is drawn as the question card and goes back as one text with each question's own answer", async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit(asking);

  expect(await screen.findByText('Which date?')).toBeTruthy();
  expect(screen.getByText('when the goods left')).toBeTruthy();
  expect(screen.getByText('1/2')).toBeTruthy();
  fireEvent.click(screen.getByLabelText(/Ship date/));
  fireEvent.change(screen.getByLabelText('Type your answer'), { target: { value: 'North' } });
  fireEvent.click(screen.getByText('Send answer'));

  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/answers')).toBe(true));
  const sent = calls.find((c) => c.url === '/api/sessions/c1/answers');
  expect(JSON.parse(String(sent?.init?.body))).toEqual({
    questionId: 'q1',
    answer: 'Period: Ship date\nBranch: North',
    answers: [{ selected: ['Ship date'] }, { selected: [], text: 'North' }],
  });
});

test('an answered question keeps its words and shows the answer the card gave', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit([...asking, {
    seq: 5, type: 'node.completed', workflowId: 't1', node: { ...askedNode, state: 'answered', answer: 'Period: Ship date\nBranch: North' },
  } as StreamEvent]);

  expect((await screen.findAllByTestId('question-answer')).map((b) => b.textContent)).toEqual(['Ship date', 'North']);
  expect(screen.getAllByTestId('question-asked').map((b) => b.textContent)).toEqual(['Which date?', 'Which branch?']);
  expect(screen.queryByText('Send answer')).toBeNull();
  expect(screen.queryByTestId('edit-question')).toBeNull();
});

test('in a conversation of several people the answer stands under the name of the person who gave it, and mine is my bubble', async () => {
  detail = { members: [{ id: 'user1', kind: 'person', name: 'Kim' }, { id: 'user2', kind: 'person', name: 'Lee' }] };
  render(<SessionScreen id="c1" me="user1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  const turn = (id: string, author: string, seq: number) => [
    { seq, type: 'workflow.started', workflowId: id },
    { seq: seq + 1, type: 'message.completed', workflowId: id, message: { type: 'userMessage', id: `u-${id}`, text: `Ask of ${author}`, author: { id: author, kind: 'person' } } },
    { seq: seq + 2, type: 'node.completed', workflowId: id, node: { ...askedNode, id: `q-${id}`, state: 'answered', visibility: 'session', answer: `Period: ${author} date\nBranch: North` } },
    { seq: seq + 3, type: 'workflow.completed', workflowId: id, status: 'completed' },
  ] as unknown as StreamEvent[];
  await emit([...turn('t1', 'user2', 1), ...turn('t2', 'user1', 5)]);

  fireEvent.click(await screen.findByTestId('workflow-t1'));
  const panel = () => screen.getByTestId('workflow-panel');
  expect(within(panel()).queryAllByTestId('question-answer')).toHaveLength(0);
  expect(within(panel()).getByText('user2 date').closest('.cv-said')?.querySelector('[data-testid="author"]')?.textContent).toBe('Lee');
  fireEvent.click(screen.getByTestId('workflow-t2'));
  expect(within(panel()).getAllByTestId('question-answer').map((b) => b.textContent)).toEqual(['user1 date', 'North']);
});

test('Enter sends, Shift+Enter keeps writing, and an Enter that ends an IME composition never sends', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  const input = screen.getByLabelText('Message') as HTMLTextAreaElement;
  const sent = () => calls.filter((c) => c.url === '/api/sessions/c1/messages');
  expect(document.activeElement).toBe(input);
  expect((screen.getByTestId('send') as HTMLButtonElement).disabled).toBe(true);

  fireEvent.keyDown(input, { key: 'Enter' });
  fireEvent.change(input, { target: { value: 'hello' } });
  expect((screen.getByTestId('send') as HTMLButtonElement).disabled).toBe(false);
  fireEvent.keyDown(input, { key: 'Enter', isComposing: true });
  fireEvent.keyDown(input, { key: 'Enter', keyCode: 229 });
  fireEvent.keyDown(input, { key: 'Enter', shiftKey: true });
  expect(sent()).toHaveLength(0);
  expect(input.value).toBe('hello');

  fireEvent.keyDown(input, { key: 'Enter' });
  await waitFor(() => expect(sent()).toHaveLength(1));
  expect(JSON.parse(String(sent()[0].init?.body)).text).toBe('hello');
  expect(input.value).toBe('');
});

test('Ctrl or Cmd with Shift+O puts the cursor in the input from anywhere on the screen', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  const input = screen.getByLabelText('Message');
  const rename = screen.getByTestId('rename-session');

  rename.focus();
  fireEvent.keyDown(rename, { key: 'O', ctrlKey: true, shiftKey: true });
  expect(document.activeElement).toBe(input);
  rename.focus();
  fireEvent.keyDown(rename, { key: 'o', metaKey: true, shiftKey: true });
  expect(document.activeElement).toBe(input);
});

test('Escape in the input stops the running answer once, but not from elsewhere or while a confirm is up', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit(toolRunning);
  const input = screen.getByLabelText('Message');
  const interrupts = () => calls.filter((c) => c.url === '/api/sessions/c1/interrupt' && c.init?.method === 'POST');

  fireEvent.keyDown(screen.getByTestId('rename-session'), { key: 'Escape' });
  const dialog = document.body.appendChild(Object.assign(document.createElement('div'), { className: 'confirm-dialog' }));
  fireEvent.keyDown(input, { key: 'Escape' });
  dialog.remove();
  fireEvent.keyDown(input, { key: 'Escape', isComposing: true });
  expect(interrupts()).toHaveLength(0);

  fireEvent.keyDown(input, { key: 'Escape' });
  await waitFor(() => expect(interrupts()).toHaveLength(1));
  // the submit holds "Stopping" until the turn ends, so a second Esc sends nothing more
  expect(screen.getByTestId('stop-workflow').textContent).toBe('Stopping…');
  fireEvent.keyDown(input, { key: 'Escape' });
  expect(interrupts()).toHaveLength(1);
});

test('the tool calls of a turn stand as one line, and the work log it opens lists them with what the agent said between', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit([
    ...toolRunning,
    { seq: 4, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'RunQuery', state: 'ok' } },
    { seq: 5, type: 'node.started', workflowId: 't1', node: { type: 'toolCall', id: 'tc2', name: 'ListTables', state: 'ok' } },
  ]);
  await emit([
    { seq: 6, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a0', text: 'half way' } },
    { seq: 7, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc3', name: 'RunQuery', input: '{"sql":"select 1"}', state: 'fail' } },
    { seq: 8, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'done' } },
    { seq: 9, type: 'workflow.completed', workflowId: 't1', status: 'completed' },
  ]);
  const traces = await screen.findAllByTestId('progress');
  expect(traces.map((p) => p.querySelector('.tool-trace__text')?.textContent)).toEqual(['Used RunQuery and 1 more', 'Could not use RunQuery']);

  fireEvent.click(screen.getAllByTestId('open-work-log')[0]);
  const log = screen.getByTestId('work-log');
  expect([...log.querySelectorAll('[data-testid^="tool-tc"]')].map((r) => r.getAttribute('data-testid'))).toEqual(['tool-tc1', 'tool-tc2', 'tool-tc3']);
  expect(screen.getByTestId('tool-tc3').textContent).toContain('sql="select 1"');
  expect(log.textContent).toContain('half way');
  // 마지막 말은 답이다 — 기록에는 서지 않는다.
  expect(log.textContent).not.toContain('done');

  fireEvent.click(screen.getByLabelText('Close the work log'));
  expect(screen.queryByTestId('work-log')).toBeNull();
});

test('an empty conversation shows the heading and the first-question placeholder, then the follow-up one', async () => {
  await openWith([]);
  const input = await screen.findByPlaceholderText('What would you like to find out?');
  await waitFor(() => expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('What would you like to know about your company?'));
  expect(input.closest('.chat-pane')?.classList.contains('is-empty')).toBe(true);

  await emit([{ seq: 1, type: 'message.completed', message: { type: 'userMessage', id: 'u1', text: 'hi' } }]);
  await waitFor(() => expect(input.getAttribute('placeholder')).toBe('Ask a follow-up'));
  expect(screen.queryByRole('heading', { level: 1 })).toBeNull();
  expect(input.closest('.chat-pane')?.classList.contains('is-empty')).toBe(false);
});

// web_quvi steer-queue.js settle(…, false) → QuestionInput.prepend: a message that never reached the running answer comes back
// into the input, ahead of what was written since, and leaves the waiting row.
test('a message sent during a turn that never reaches the server comes back into the input', async () => {
  render(<SessionScreen id="c9" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c9/stream')).toBe(true));
  await emit(toolRunning);
  const original = globalThis.fetch as unknown as (url: string, init?: RequestInit) => Promise<Response>;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) =>
    url.endsWith('/messages') ? new Response('{}', { status: 503 }) : original(url, init)));

  const input = screen.getByLabelText('Message') as HTMLTextAreaElement;
  fireEvent.change(input, { target: { value: 'also this' } });
  await act(async () => { fireEvent.click(screen.getByTestId('send')); });

  await waitFor(() => expect(input.value).toBe('also this'));
  expect(screen.queryByTestId('waiting-message')).toBeNull();
});

// ===== 질문 고치기 — web_quvi 채팅의 연필(message-renderer.js)·handleQuestionEdit(app.js) 와 같은 주장 =====

const twoTurns: StreamEvent[] = [
  { seq: 1, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'first' } },
  { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'one' } },
  { seq: 3, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2', text: 'second' } },
  { seq: 4, type: 'node.completed', workflowId: 't2', node: { type: 'toolCall', id: 'tc2', name: 'RunQuery', state: 'ok' } },
  { seq: 5, type: 'message.completed', workflowId: 't2', message: { type: 'agentMessage', id: 'a2', text: 'two' } },
];

/** Answers the retraction with these bodies; everything else as the default stub. */
function stubAnswers(answers: Record<string, { status?: number; body: unknown }>) {
  const original = globalThis.fetch as unknown as (url: string, init?: RequestInit) => Promise<Response>;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    const hit = Object.entries(answers).find(([suffix]) => url.endsWith(suffix));
    if (!hit) return original(url, init);
    calls.push({ url, init });
    return new Response(JSON.stringify(hit[1].body), { status: hit[1].status ?? 200 });
  }));
}

async function openWith(events: StreamEvent[]) {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit(replayed(events));
}

test('editing a question takes back from it on the server first, folds that place, then asks the edited text', async () => {
  await openWith(twoTurns);

  fireEvent.click((await screen.findAllByLabelText('Edit question'))[1]);
  const editor = within(screen.getByTestId('question-editor')).getByRole('textbox') as HTMLTextAreaElement;
  expect(editor.value).toBe('second');
  fireEvent.change(editor, { target: { value: 'second, edited' } });
  fireEvent.keyDown(editor, { key: 'Enter' });

  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/messages')).toBe(true));
  const retract = calls.findIndex((c) => c.url === '/api/sessions/c1/messages/u2/retract' && c.init?.method === 'POST');
  const send = calls.findIndex((c) => c.url === '/api/sessions/c1/messages');
  expect(retract).toBeGreaterThanOrEqual(0);
  expect(retract).toBeLessThan(send);
  expect(JSON.parse(String(calls[send].init?.body))).toMatchObject({ text: 'second, edited', edits: 'u2' });
  expect(screen.getByText('Removed when a question was edited · 1 questions, 1 answers')).toBeTruthy();
  expect(screen.queryByText(/RunQuery/)).toBeNull();
  expect(screen.getByText('first')).toBeTruthy();
});

test('a failed edit asks nothing and folds nothing', async () => {
  stubAnswers({ '/retract': { status: 403, body: { code: 'auth.forbidden', message: 'no' } } });
  await openWith(twoTurns);

  fireEvent.click((await screen.findAllByLabelText('Edit question'))[1]);
  fireEvent.click(within(screen.getByTestId('question-editor')).getByText('Send'));

  await waitFor(() => expect(calls.some((c) => c.url.endsWith('/retract'))).toBe(true));
  expect(calls.some((c) => c.url === '/api/sessions/c1/messages')).toBe(false);
  expect(screen.queryByTestId('retracted')).toBeNull();
  expect(screen.getByText(/RunQuery/)).toBeTruthy();
});

test('escape closes the editor and takes nothing back', async () => {
  await openWith(twoTurns);

  fireEvent.click((await screen.findAllByLabelText('Edit question'))[0]);
  fireEvent.keyDown(within(screen.getByTestId('question-editor')).getByRole('textbox'), { key: 'Escape' });

  expect(screen.queryByTestId('question-editor')).toBeNull();
  expect(calls.some((c) => c.url.endsWith('/retract'))).toBe(false);
});

test('taken-back messages read back from the server fold into one line that opens to the questions alone', async () => {
  await openWith([
    { seq: 1, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'kept' } },
    { seq: 2, type: 'message.completed', workflowId: 't2', message: { type: 'userMessage', id: 'u2', text: 'cut question', retracted: true } },
    { seq: 3, type: 'message.completed', workflowId: 't2', message: { type: 'agentMessage', id: 'a2', text: 'cut answer', retracted: true } },
    { seq: 4, type: 'message.completed', workflowId: 't3', message: { type: 'userMessage', id: 'u3', text: 'edited' } },
  ]);

  const toggle = await screen.findByText('Removed when a question was edited · 1 questions, 1 answers');
  expect(screen.getAllByTestId('retracted')).toHaveLength(1);
  expect(screen.queryByText('cut question')).toBeNull();
  fireEvent.click(toggle);
  expect(screen.getByText('cut question')).toBeTruthy();
  expect(screen.queryByText('cut answer')).toBeNull();
});

const interrupted = () => calls.filter((c) => c.url === '/api/sessions/c1/interrupt');

test('only the stop word alone stops the running answer; a sentence holding it is added to the answer', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit(toolRunning);
  fetchJoined();
  const say = (value: string) => {
    fireEvent.change(screen.getByLabelText('Message'), { target: { value } });
    fireEvent.keyDown(screen.getByLabelText('Message'), { key: 'Enter' });
  };

  say('stop at the third row');
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/messages')).toBe(true));
  expect(interrupted()).toHaveLength(0);

  say('Stop.');
  await waitFor(() => expect(interrupted()).toHaveLength(1));
  expect(calls.filter((c) => c.url === '/api/sessions/c1/messages')).toHaveLength(1);
});

test('the Esc that stops the answer leaves the work log open; the next one closes it', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await emit(toolRunning);
  fireEvent.click(await screen.findByTestId('open-work-log'));
  const input = screen.getByLabelText('Message');

  fireEvent.keyDown(input, { key: 'Escape' });
  await waitFor(() => expect(interrupted()).toHaveLength(1));
  expect(screen.getByTestId('work-log')).toBeTruthy();

  fireEvent.keyDown(input, { key: 'Escape' });
  expect(screen.queryByTestId('work-log')).toBeNull();
});

test('the time stands on the last answer bubble of a run, and a person speaking ends the run', async () => {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  const at = (minute: number) => new Date(2026, 0, 2, 9, minute).getTime();
  const said = (seq: number, type: string, id: string) => (
    { seq, type: 'message.completed', workflowId: 't1', message: { type, id, text: id, at: at(seq) } } as StreamEvent);

  await emit([{ seq: 1, type: 'workflow.started', workflowId: 't1' }, said(2, 'agentMessage', 'first'), said(3, 'agentMessage', 'second'),
    said(4, 'userMessage', 'mine'), said(5, 'agentMessage', 'third'), { seq: 6, type: 'workflow.completed', workflowId: 't1', status: 'completed' }]);

  const timed = (text: string) => screen.getByText(text).closest('.said-line')!.querySelector('time') !== null;
  await screen.findByText('third');
  expect(['first', 'second', 'mine', 'third'].map(timed)).toEqual([false, true, true, true]);
});

test('a file taken off while it uploads is deleted from the conversation once it lands', async () => {
  offering({ attachments: true });
  const answer = globalThis.fetch;
  let land!: () => void;
  const landed = new Promise<void>((r) => { land = r; });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url.startsWith('/api/sessions/c1/files?name=')) await landed;
    return answer(url, init);
  }));
  render(<SessionScreen id="c1" />);

  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [new File(['x'], 'late.csv', { type: 'text/csv' })] } });
  fireEvent.click(within(await screen.findByTestId('attached')).getByLabelText('Remove'));
  expect(screen.queryByTestId('attached')).toBeNull();

  await act(async () => land());
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/files/delete?name=late.csv')).toBe(true));
  await waitFor(() => expect(screen.queryByTestId('attached')).toBeNull());
});

// invariant — opening a conversation draws its past at once: only an answer that comes while the person looks fades in, and a title still
// being read is not called untitled.
test('opening a conversation does not fade its old answers in or call it untitled before its title is read', async () => {
  detail = { title: 'Sales' };
  render(<SessionScreen id="opened-1" />);
  expect(screen.queryByText('Untitled conversation')).toBeNull();
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/opened-1/stream')).toBe(true));
  await emit([
    { seq: 1, type: 'workflow.started', workflowId: 'w1' },
    { seq: 2, type: 'node.completed', workflowId: 'w1', node: { type: 'agentMessage', id: 'a1', text: 'old answer' } },
    { seq: 3, type: 'workflow.completed', workflowId: 'w1', status: 'completed' },
    { seq: 4, type: 'session.updated', state: 'idle' },
  ]);
  expect((await screen.findByText('old answer')).closest('.animate-fade-in')).toBeNull();
  await emit([
    { seq: 5, type: 'workflow.started', workflowId: 'w2' },
    { seq: 6, type: 'node.completed', workflowId: 'w2', node: { type: 'agentMessage', id: 'a2', text: 'new answer' } },
  ]);
  expect((await screen.findByText('new answer')).closest('.animate-fade-in')).not.toBeNull();
});

test('a conversation opened again shows its title at once', async () => {
  detail = { title: 'Sales' };
  const first = render(<SessionScreen id="opened-2" />);
  await screen.findByText('Sales');
  first.unmount();
  render(<SessionScreen id="opened-2" />);
  expect(screen.getByText('Sales')).toBeTruthy();
});

// Rule: QAP-C24
test('the voice stops a running answer the way the stop button does, and there is none to stop before and after', async () => {
  render(<SessionScreen id="v1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/v1/stream')).toBe(true));
  expect(answeringNow()).toBeNull();
  await emit(replayed([{ seq: 1, type: 'workflow.started', workflowId: 't1' }]));
  const running = await waitFor(() => { expect(answeringNow()?.turn).toBe('t1'); return answeringNow()!; });
  await act(async () => { expect(await running.stop()).toBe(true); });
  expect(calls.filter((c) => c.url === '/api/sessions/v1/interrupt')).toHaveLength(1);
  expect(answeringNow()).toBeNull();
  expect((screen.getByTestId('stop-workflow') as HTMLButtonElement).disabled).toBe(true);
});
