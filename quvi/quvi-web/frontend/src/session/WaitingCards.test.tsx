import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, onTestFinished, test, vi } from 'vitest';
import { t } from '../i18n';
import { setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import { resetSessionNews, setSessionNews } from '../shell/home';
import { SESSION_CHANGED } from './api';
import { draftOf } from './chat/drafts';
import { SessionScreen } from './SessionScreen';
import { issuedCards } from './issued';
import { SETTLING } from './settling';
import { taken, testStream } from './testStream';
import type { SessionCard, StreamEvent } from './types';

// invariant — every card that waits on the person stands in one line right above the message box, the one that has waited longest
// first: this conversation's own and, in the default chat, those of work handed over or left to a trigger. The card being read gives
// its place up only when it ends or the person moves; a press right after the card changed is not taken; each answer goes to the
// conversation the card came from; and what was asked and answered stays in the conversation itself.
// Rule: SBS-C7, SBS-C15, AGH-I47

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
/** 서버가 준 차례 그대로 선다. */
let cards: SessionCard[];
let answered: SessionCard[];
let posts: { url: string; body: any }[];
let answerWith: () => Response;
let asked: { url: string; body: any }[];
let askWith: () => object;

const confirmation = (id: string, sessionId: string, about: string, at: number, more: object = {}): SessionCard => ({
  sessionId, workflowId: `t-${id}`, about, at,
  card: { type: 'confirmation', id, tool: 'SendMail', summary: [`Send ${id}`], state: 'waiting', ...more },
});
const question = (id: string, sessionId: string, about: string, at: number): SessionCard => ({
  sessionId, workflowId: `t-${id}`, about, at, trigger: true,
  card: { type: 'question', id, kind: 'ask', prompt: 'Which month?', state: 'open',
    questions: [{ header: 'Month', question: 'Which month?', options: [{ label: 'March' }, { label: 'April' }] }] },
});

beforeEach(() => {
  cards = [];
  answered = [];
  posts = [];
  asked = [];
  askWith = () => ({});
  answerWith = () => new Response('{}');
  setPersonalPrefs({ settings: {}, applied: { defaultChat: 'on' } } as unknown as SettingsResponse);
  setSessionNews({ defaultChatId: 'chat', defaultChatUnread: false, workUnread: false });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url.endsWith('/stream')) {
      return new Response(testStream((controller) => { push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`)); }), { headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url.endsWith('/waiting-cards')) return new Response(JSON.stringify({ items: cards }));
    if (url.endsWith('/answered-cards')) return new Response(JSON.stringify({ items: answered }));
    if (/\/asks\/(open|decide)$/.test(url)) {
      asked.push({ url, body: JSON.parse(String(init?.body)) });
      return new Response(JSON.stringify(askWith()));
    }
    if (/\/(answers|decisions)$/.test(url)) {
      posts.push({ url, body: JSON.parse(String(init?.body)) });
      return answerWith();
    }
    return new Response('{}');
  }));
});
afterEach(() => {
  cleanup();
  SETTLING.ms = 0;
  issuedCards.reset();
  resetSessionNews();
  vi.unstubAllGlobals();
});

const emit = (...events: StreamEvent[]) => act(async () => { events.forEach(push); await taken(); });
const signal = () => act(async () => {
  window.dispatchEvent(new CustomEvent(SESSION_CHANGED, { detail: { sessionId: 'w1' } }));
  await new Promise((done) => setTimeout(done, 350));
});
async function open(id = 'chat') {
  render(<SessionScreen id={id} />);
  await waitFor(() => expect(push).toBeTypeOf('function'));
  await emit({ seq: 1, type: 'session.updated', state: 'idle' });
}

/** 지금 보이는 카드. */
const front = () => {
  const shown = [...screen.getByTestId('waiting-cards').querySelectorAll('article')].filter((a) => !a.hidden);
  expect(shown).toHaveLength(1);
  return shown[0] as HTMLElement;
};
const frontId = () => front().dataset.testid;
const position = () => screen.getByTestId('waiting-position').textContent;
const own = (id: string, more: object = {}) => ({ type: 'confirmation', id, tool: 'SendMail', summary: [`Send ${id}`], state: 'waiting', ...more });

test('cards that overlap stand oldest first, and one that comes later never takes the front', async () => {
  cards = [confirmation('c1', 'w1', 'Weekly mail', 10)];
  await open();
  await screen.findByTestId('waiting-c1');
  expect(screen.queryByTestId('waiting-position')).toBeNull();

  cards = [...cards, question('q2', 'w2', 'Morning summary', 20), confirmation('c3', 'w3', 'Clean up', 30)];
  await signal();
  expect(frontId()).toBe('waiting-c1');
  expect(position()).toMatch(/1.*3/);

  fireEvent.click(within(front()).getByTestId('confirm-run'));
  await waitFor(() => expect(frontId()).toBe('waiting-q2'));
  fireEvent.click(within(front()).getByText('April'));
  await waitFor(() => expect(frontId()).toBe('waiting-c3'));
  expect(posts).toMatchObject([
    { url: '/api/sessions/w1/decisions', body: { confirmationId: 'c1', decision: 'approve' } },
    { url: '/api/sessions/w2/answers', body: { questionId: 'q2', answer: 'April' } },
  ]);
});

test('the card being read keeps its place when one that waited longer turns up', async () => {
  cards = [confirmation('c2', 'w2', 'Clean up', 20)];
  await open();
  await screen.findByTestId('waiting-c2');
  cards = [confirmation('c1', 'w1', 'Weekly mail', 10), ...cards];
  await signal();
  expect(frontId()).toBe('waiting-c2');
  expect(position()).toMatch(/2.*2/);
  fireEvent.click(within(front()).getByTestId('confirm-run'));
  await waitFor(() => expect(frontId()).toBe('waiting-c1'));
});

test('this conversation\'s own card stands in the same line, in the order the server gives', async () => {
  cards = [confirmation('c1', 'w1', 'Weekly mail', 10), { sessionId: 'chat', workflowId: 't1', about: 'Home', at: 20, card: own('mine') } as SessionCard,
    confirmation('c3', 'w3', 'Clean up', 30)];
  await open();
  await emit({ seq: 2, type: 'workflow.started', workflowId: 't1' }, { seq: 3, type: 'node.started', workflowId: 't1', node: own('mine') });
  await screen.findByTestId('waiting-c1');
  expect(frontId()).toBe('waiting-c1');
  fireEvent.click(screen.getByTestId('waiting-next'));
  expect(frontId()).toBe('waiting-mine');
  expect(position()).toMatch(/2.*3/);

  // 기다리는 동안 대화에는 이 카드의 것이 아무것도 없다.
  expect(document.getElementById('messageList')?.textContent).not.toContain('Send mine');
  expect(screen.getAllByTestId('confirm-run').every((b) => screen.getByTestId('waiting-cards').contains(b))).toBe(true);

  // 스트림에서 끝난 카드는 서버의 목록을 기다리지 않고 빠지고, 대화에 답이 남는다.
  await emit({ seq: 4, type: 'node.completed', workflowId: 't1', node: own('mine', { state: 'rejected' }) });
  expect(screen.queryByTestId('waiting-mine')).toBeNull();
  expect(screen.getByTestId('confirm-done')).toBeTruthy();
  expect(frontId()).toBe('waiting-c1');
});

test('a question of this conversation leaves the line in the same moment its two bubbles stand, and takes no second answer meanwhile', async () => {
  const node = { ...question('q1', 'chat', 'Home', 10).card, id: 'q1' };
  cards = [{ sessionId: 'chat', workflowId: 't1', about: 'Home', at: 10, card: node } as SessionCard];
  await open();
  await emit({ seq: 2, type: 'workflow.started', workflowId: 't1' }, { seq: 3, type: 'node.started', workflowId: 't1', node });
  await screen.findByTestId('waiting-q1');
  expect(screen.getAllByText('Which month?')).toHaveLength(1);
  fireEvent.click(screen.getByLabelText('March'));
  await waitFor(() => expect(screen.getByTestId('waiting-q1').hasAttribute('inert')).toBe(true));
  expect(screen.queryByTestId('question-answer')).toBeNull();
  await emit({ seq: 4, type: 'node.completed', workflowId: 't1', node: { ...node, state: 'answered', answer: 'March' } as StreamEvent['node'] });
  expect(screen.queryByTestId('waiting-q1')).toBeNull();
  expect(screen.getByTestId('question-asked').textContent).toBe('Which month?');
  expect(screen.getByTestId('question-answer').textContent).toBe('March');
});

test('an answer half written survives moving to another card and back', async () => {
  cards = [question('q1', 'w1', 'Morning summary', 10), confirmation('c2', 'w2', 'Clean up', 20)];
  await open();
  await screen.findByTestId('waiting-q1');
  const field = front().querySelector('input[type="text"], textarea') as HTMLInputElement;
  fireEvent.change(field, { target: { value: 'The one before' } });
  fireEvent.click(screen.getByTestId('waiting-next'));
  expect(frontId()).toBe('waiting-c2');
  fireEvent.click(screen.getByTestId('waiting-previous'));
  expect((front().querySelector('input[type="text"], textarea') as HTMLInputElement).value).toBe('The one before');
});

test('a press right after the card changed answers nothing, and the same press a moment later does', async () => {
  SETTLING.ms = 300;
  // 시계는 이 시험이 쥔다 — 기계가 느리면 누름 사이에 진짜 300ms 가 지나가 버린다.
  let clock = 1_000;
  const now = vi.spyOn(performance, 'now').mockImplementation(() => clock);
  onTestFinished(() => now.mockRestore());
  cards = [confirmation('c1', 'w1', 'Weekly mail', 10), confirmation('c2', 'w2', 'Clean up', 20)];
  await open();
  await screen.findByTestId('waiting-c1');
  clock += 300;
  fireEvent.click(within(front()).getByTestId('confirm-run'));
  await waitFor(() => expect(frontId()).toBe('waiting-c2'));

  clock += 299;
  fireEvent.click(within(front()).getByTestId('confirm-run'));
  // 받은 누름은 그 자리에서 단추를 잠근다.
  expect((within(front()).getByTestId('confirm-run') as HTMLButtonElement).disabled).toBe(false);
  expect(posts).toHaveLength(1);
  clock += 1;
  fireEvent.click(within(front()).getByTestId('confirm-run'));
  await waitFor(() => expect(posts).toHaveLength(2));
  expect(posts[1].url).toBe('/api/sessions/w2/decisions');
});

test('a card answered elsewhere leaves, and what it was answered stays in the conversation', async () => {
  cards = [confirmation('c1', 'w1', 'Weekly mail', 10), confirmation('c2', 'w2', 'Clean up', 20)];
  await open();
  await emit({ seq: 2, type: 'message.completed', workflowId: 't0', message: { type: 'userMessage', id: 'u1', text: 'Hello', at: 5 } });
  await screen.findByTestId('waiting-c1');
  cards = [cards[1]];
  answered = [confirmation('c1', 'w1', 'Weekly mail', 10, { state: 'approved' })];
  await signal();
  expect(frontId()).toBe('waiting-c2');
  const record = await screen.findByTestId('answered-c1');
  expect(record.textContent).toContain('Weekly mail');
  expect(record.textContent).toContain('Send c1');
  await emit({ seq: 3, type: 'workflow.started', workflowId: 't2' });
  expect(screen.getByTestId('answered-c1')).toBeTruthy();
});

test('a question that ended with no answer on it is not said to be answered', async () => {
  const stopped = question('q1', 'w1', 'Weekly mail', 10);
  answered = [{ ...stopped, card: { ...stopped.card, state: 'answered' } as SessionCard['card'] }];
  await open();
  await emit({ seq: 2, type: 'message.completed', workflowId: 't0', message: { type: 'userMessage', id: 'u1', text: 'Hello', at: 5 } });
  const record = await screen.findByTestId('answered-q1');
  expect(within(record).getByTestId('question-passed').textContent).toBe(t('waiting.closed'));
  expect(within(record).queryByTestId('question-answer')).toBeNull();
});

test('a question of other work answered here stands as the two bubbles under the name of that work', async () => {
  const done = question('q1', 'w1', 'Weekly mail', 10);
  answered = [{ ...done, card: { ...done.card, state: 'answered', answer: 'March' } as SessionCard['card'] }];
  await open();
  await emit({ seq: 2, type: 'message.completed', workflowId: 't0', message: { type: 'userMessage', id: 'u1', text: 'Hello', at: 5 } });
  const record = await screen.findByTestId('answered-q1');
  expect(within(record).getByRole('link').textContent).toContain('Weekly mail');
  expect(within(record).getByTestId('question-asked').textContent).toBe('Which month?');
  expect(within(record).getByTestId('question-answer').textContent).toBe('March');
  expect(record.querySelector('details')).toBeNull();
});

test('a value made once stays until the person took it', async () => {
  cards = [confirmation('c1', 'w1', 'New account', 10), confirmation('c2', 'w2', 'Clean up', 20)];
  answerWith = () => new Response(JSON.stringify({ issued: [{ name: 'password', value: 'once-only' }] }));
  await open();
  await screen.findByTestId('waiting-c1');
  fireEvent.click(within(front()).getByTestId('confirm-run'));
  await screen.findByText('once-only');
  cards = [cards[1]];
  await signal();
  await emit({ seq: 2, type: 'workflow.started', workflowId: 't2' });
  expect(within(front()).getByText('once-only')).toBeTruthy();
});

// incident — 2026-12-28: three accounts were made and their passwords never seen. The agent tells of the approval before the write
// runs and answers the decision after it, so the card left the line and came back without its value and with nothing to press.
test('a value whose approval is told before the answer brings it stands with its button, and only cards with something left to do count', async () => {
  let answer: (r: Response) => void = () => undefined;
  answerWith = () => new Promise<Response>((done) => { answer = done; }) as unknown as Response;
  cards = [{ sessionId: 'chat', workflowId: 't1', about: 'Home', at: 10, card: own('k1') } as SessionCard, confirmation('c2', 'w2', 'Clean up', 20)];
  await open();
  await emit({ seq: 2, type: 'workflow.started', workflowId: 't1' }, { seq: 3, type: 'node.started', workflowId: 't1', node: own('k1') });
  await screen.findByTestId('waiting-k1');
  fireEvent.click(within(front()).getByTestId('confirm-run'));
  await waitFor(() => expect(posts).toHaveLength(1));

  cards = [cards[1]];
  await emit({ seq: 4, type: 'node.completed', workflowId: 't1', node: own('k1', { state: 'approved' }) });
  await signal();
  expect(frontId()).toBe('waiting-k1');
  await act(async () => answer(new Response(JSON.stringify({ issued: [{ name: 'password', value: 'once-only' }] }))));
  await emit({ seq: 5, type: 'node.completed', workflowId: 't1', node: own('k1', { state: 'done' }) });
  expect(within(front()).getByText('once-only')).toBeTruthy();
  expect(screen.getByTestId('waiting-fold').textContent).toContain(t('waiting.count', { count: 2 }));

  // 다른 대화에 다녀와도 남는다.
  cleanup();
  await open();
  await screen.findByText('once-only');
  expect(JSON.stringify([{ ...localStorage }, { ...sessionStorage }])).not.toContain('once-only');
  fireEvent.click(screen.getByText(t('confirm.issued.done')));
  expect(screen.queryByText('once-only')).toBeNull();
  await waitFor(() => expect(frontId()).toBe('waiting-c2'));
  expect(screen.getByTestId('waiting-fold').textContent).toContain(t('waiting.count', { count: 1 }));
});

test('an answer that comes with no value lets the card go, whichever of it and the stream comes first', async () => {
  let answer: (r: Response) => void = () => undefined;
  answerWith = () => new Promise<Response>((done) => { answer = done; }) as unknown as Response;
  cards = [{ sessionId: 'chat', workflowId: 't1', about: 'Home', at: 10, card: own('k1') } as SessionCard];
  await open();
  await emit({ seq: 2, type: 'workflow.started', workflowId: 't1' }, { seq: 3, type: 'node.started', workflowId: 't1', node: own('k1') });
  fireEvent.click(within(await screen.findByTestId('waiting-k1')).getByTestId('confirm-run'));
  await waitFor(() => expect(posts).toHaveLength(1));
  cards = [];
  await emit({ seq: 4, type: 'node.completed', workflowId: 't1', node: own('k1', { state: 'done' }) });
  await act(async () => answer(new Response('{}')));
  await waitFor(() => expect(screen.queryByTestId('waiting-cards')).toBeNull());
});

test('the record of an answered write says approved, and only that of a message says sent', async () => {
  const message = { to: 'Kim', kind: 'direct', text: 'The report', result: 'sent' };
  answered = [confirmation('c1', 'w1', 'New account', 10, { state: 'approved' }), confirmation('c2', 'w2', 'Weekly mail', 11, { state: 'done', message })];
  await open();
  await emit({ seq: 2, type: 'message.completed', workflowId: 't0', message: { type: 'userMessage', id: 'u1', text: 'Hello', at: 5 } });
  const said = async (id: string) => (await screen.findByTestId(id)).querySelector('.card-answered__answer')?.textContent;
  expect(await said('answered-c1')).toBe(t('confirm.done.approved'));
  expect(await said('answered-c2')).toBe(t('confirm.message.sent'));
  expect(t('confirm.done.approved')).not.toBe(t('confirm.message.sent'));
});

// incident 2026-12-29: a card nobody answered in time stood in the default chat as approved.
test('the record of a card whose time passed says so, and neither approved nor rejected', async () => {
  answered = [confirmation('c1', 'w1', 'New account', 10, { state: 'expired' })];
  await open();
  await emit({ seq: 2, type: 'message.completed', workflowId: 't0', message: { type: 'userMessage', id: 'u1', text: 'Hello', at: 5 } });
  const said = (await screen.findByTestId('answered-c1')).querySelector('.card-answered__answer')?.textContent;
  expect(said).toBe(t('confirm.state.expired'));
});

// incident 2026-12-29: a card whose turn the person stopped read as rejected, though nobody had rejected it.
test('a card closed by stopping its turn says so where it stood, a message to send as much as any write', async () => {
  const message = { to: 'Kim', kind: 'direct', text: 'The report' };
  await open();
  await emit({ seq: 2, type: 'node.completed', workflowId: 't0', node: own('k1', { state: 'cancelled' }) });
  await emit({ seq: 3, type: 'node.completed', workflowId: 't0', node: own('k2', { state: 'cancelled', message }) });
  const stopped = t('confirm.state.cancelled');
  expect((await screen.findByTestId('confirm-k1')).textContent).toContain(stopped);
  expect((await screen.findByTestId('confirm-k2')).textContent).toContain(stopped);
  expect([t('confirm.done.rejected'), t('confirm.message.notSent'), t('confirm.state.expired')]).not.toContain(stopped);
});

test('two works that gave their questions the same id are two cards, and answering one leaves the other', async () => {
  cards = [question('elicitation-0', 'w1', 'Weekly mail', 10), question('elicitation-0', 'w2', 'Morning summary', 20)];
  await open();
  await screen.findByTestId('waiting-elicitation-0');
  expect(front().textContent).toContain('Weekly mail');
  fireEvent.click(within(front()).getByText('March'));
  await waitFor(() => expect(front().textContent).toContain('Morning summary'));
  fireEvent.click(within(front()).getByText('April'));
  await waitFor(() => expect(posts.map((p) => p.url)).toEqual(['/api/sessions/w1/answers', '/api/sessions/w2/answers']));
});

test('a refused answer says why and leaves the card to be answered again', async () => {
  cards = [question('q1', 'w2', 'Morning summary', 20)];
  answerWith = () => new Response(JSON.stringify({ code: 'x', message: 'It could not be taken' }), { status: 500 });
  await open();
  await screen.findByTestId('waiting-q1');
  fireEvent.click(within(front()).getByText('March'));
  await waitFor(() => expect(front().querySelector('.alert')).not.toBeNull());
  answerWith = () => new Response('{}');
  fireEvent.click(within(front()).getByText('April'));
  await waitFor(() => expect(posts).toHaveLength(2));
  expect(posts[1].body.answer).toBe('April');
});

test('asking for a change rejects the card there and starts the words here, naming the work', async () => {
  cards = [confirmation('c1', 'w1', 'Weekly mail', 10)];
  await open();
  fireEvent.click(await screen.findByTestId('confirm-amend'));
  await waitFor(() => expect(posts).toHaveLength(1));
  expect(posts[0].body.decision).toBe('reject');
  await waitFor(() => expect(draftOf('chat')).toContain('Weekly mail'));
});

test('folded, the line still says how many wait and for what', async () => {
  cards = [confirmation('c1', 'w1', 'Weekly mail', 10), confirmation('c2', 'w2', 'Clean up', 20)];
  await open();
  await screen.findByTestId('waiting-c1');
  fireEvent.click(screen.getByTestId('waiting-fold'));
  const bar = screen.getByTestId('waiting-fold');
  expect(bar.getAttribute('aria-expanded')).toBe('false');
  expect(bar.textContent).toContain('2');
  expect(bar.textContent).toContain('Weekly mail');
});

test('every card shows the number it is named by, whatever is being read', async () => {
  const numbered = (item: SessionCard, no: string) => ({ ...item, card: { ...item.card, no } }) as SessionCard;
  cards = [numbered(question('q1', 'w1', 'Morning summary', 10), '4'), numbered(confirmation('c2', 'w2', 'Weekly mail', 20), '7')];
  await open();
  await screen.findByTestId('waiting-q1');
  expect(front().textContent).toContain('Card 4');
  fireEvent.click(screen.getByTestId('waiting-next'));
  expect(front().textContent).toContain('Card 7');
  fireEvent.click(screen.getByTestId('waiting-fold'));
  expect(screen.getByTestId('waiting-fold').textContent).toContain('Card 7');
});

test('a kind of card this screen does not know is left out, not drawn as a confirmation', async () => {
  cards = [{ ...confirmation('n1', 'w1', 'Weekly mail', 5), card: { type: 'news', id: 'n1' } as never }, confirmation('c1', 'w1', 'Weekly mail', 10)];
  await open();
  await screen.findByTestId('waiting-c1');
  expect(screen.queryByTestId('waiting-n1')).toBeNull();
});

test('any other conversation shows its own card above its message box, and reads nothing while none waits', async () => {
  await open('w1');
  await signal();
  expect(screen.queryByTestId('waiting-cards')).toBeNull();
  expect(vi.mocked(fetch).mock.calls.some(([url]) => /-cards$/.test(String(url)))).toBe(false);

  cards = [{ sessionId: 'w1', workflowId: 't1', about: 'Work', at: 20, card: own('mine') } as SessionCard];
  await emit({ seq: 2, type: 'workflow.started', workflowId: 't1' }, { seq: 3, type: 'node.started', workflowId: 't1', node: own('mine') });
  await screen.findByTestId('waiting-mine');
  // 끝난 턴의 카드는 답할 곳이 없다.
  cards = [];
  await emit({ seq: 4, type: 'workflow.completed', workflowId: 't1' });
  await waitFor(() => expect(screen.queryByTestId('waiting-cards')).toBeNull());
  expect(screen.queryByTestId('confirm-run')).toBeNull();
});

test("a document on another work's card opens beside this conversation, read from that work", async () => {
  cards = [confirmation('c1', 'w1', 'Weekly mail', 10, { message: { to: 'Kim', kind: 'direct', text: 'The report', files: [{ name: 'outputs/report.pdf', size: 10 }] } })];
  await open();
  await screen.findByTestId('waiting-c1');
  fireEvent.click(within(front()).getByText('report.pdf'));
  await waitFor(() => expect(vi.mocked(fetch).mock.calls.some(([url]) => /^\/api\/sessions\/w1\/files\/.*report\.pdf/.test(String(url)))).toBe(true));
  expect(posts).toHaveLength(0);
  expect(frontId()).toBe('waiting-c1');
});

test('what another person\'s agent asks says whose it is and why, and can be passed on', async () => {
  cards = [{ ...question('ask-order-7', 'a1', 'What does code 7 mean?', 10), trigger: undefined,
    asked: { by: 'Ada', reason: 'No document names it.', before: ['Bob'] } }];
  await open();
  await screen.findByTestId('waiting-ask-order-7');
  expect(front().textContent).toContain(t('ask.asked', { name: 'Ada' }));
  expect(front().textContent).toContain('No document names it.');
  expect(front().textContent).toContain(t('ask.before', { names: 'Bob' }));

  cards = [];
  fireEvent.click(within(front()).getByTestId('ask-pass'));
  await waitFor(() => expect(screen.queryByTestId('waiting-cards')).toBeNull());
  expect(posts).toMatchObject([{ url: '/api/sessions/a1/answers', body: { questionId: 'ask-order-7', passes: true } }]);
});

test('a decision is asked of the server only once the person opens it, and pressed on quring\'s card of the call, then on the server\'s own', async () => {
  cards = [{ ...question('ask-order-7', 'a1', 'Which drawing?', 10), trigger: undefined,
    asked: { by: 'Ada', reason: 'They differ in one place.', before: [], decides: true } }];
  await open();
  await screen.findByTestId('waiting-ask-order-7');
  expect(asked).toEqual([]);
  expect(front().querySelector('input[type="text"], textarea')).toBeNull();

  askWith = () => ({ message: 'Connect first: https://quring.example/connect' });
  fireEvent.click(within(front()).getByTestId('ask-open'));
  await waitFor(() => expect(front().querySelector('a[href="https://quring.example/connect"]')).toBeTruthy());

  askWith = () => ({ token: 't-0', state: '', card: { type: 'confirmation', id: 'ask-order-7', tool: 'pick', state: 'waiting',
    summary: ['pick (drawings)'], arguments: [`note: ${'a'.repeat(400)} the end`] } });
  fireEvent.click(within(front()).getByTestId('ask-open'));
  await waitFor(() => expect(front().querySelector('.call-lines__more')).toBeTruthy());
  expect(front().textContent).not.toContain('the end');
  fireEvent.click(front().querySelector('.call-lines__more')!);
  expect(front().textContent).toContain('the end');

  askWith = () => ({ token: 't-1', state: 's-1', card: { type: 'confirmation', id: 'ask-order-7', tool: 'pick', state: 'waiting',
    summary: ['drawings', 'Take which?'], form: { properties: { pick: { type: 'string', enum: ['old', 'new'] }, why: { type: 'string', default: 'clear' } }, required: ['pick'] } } });
  fireEvent.click(within(front()).getByTestId('confirm-run'));
  await waitFor(() => expect(front().textContent).toContain('Take which?'));
  expect(within(front()).getByTestId('ask-pass')).toBeTruthy();

  askWith = () => ({ ended: true });
  cards = [];
  fireEvent.click(front().querySelector('.cv-confirm-reject')!);
  await waitFor(() => expect(screen.queryByTestId('waiting-cards')).toBeNull());
  expect(asked.map((p) => p.url)).toEqual(['/api/sessions/a1/asks/open', '/api/sessions/a1/asks/open',
    '/api/sessions/a1/asks/decide', '/api/sessions/a1/asks/decide']);
  expect(asked[2].body).toEqual({ questionId: 'ask-order-7', token: 't-0', state: '', decision: 'approve' });
  expect(asked[3].body).toEqual({ questionId: 'ask-order-7', token: 't-1', state: 's-1', decision: 'reject' });
  expect(posts).toEqual([]);
});

test('a conversation opened only for such a question shows its card', async () => {
  setSessionNews({ defaultChatId: 'chat', defaultChatUnread: false, workUnread: false });
  cards = [{ ...question('ask-order-7', 'a1', 'What does code 7 mean?', 10), asked: { by: 'Ada', reason: 'Why.', before: [] } }];
  await open('a1');
  expect(screen.queryByTestId('waiting-cards')).toBeNull();
  await emit({ seq: 2, type: 'message.completed', workflowId: 'n1',
    message: { type: 'notice', id: 'ask-order-7', level: 'info', code: 'ask.asked', source: 'Ada', text: 'asks', detail: 'What?' } } as StreamEvent);
  await screen.findByTestId('waiting-ask-order-7');
});
