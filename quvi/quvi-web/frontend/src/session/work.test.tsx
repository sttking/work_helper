// Purpose: invariant — work the default chat handed over stands as a card where it was handed over and says what it is doing;
// its result comes as a new message that names the work and carries its files; the conversation it opened starts with what was handed
// over and leads back. The default chat does not say that its beginning was folded. The panel on the right is one: a work log and a result page never stand together, and when the conversation would
// be left under 480px the work pane steps aside, without being remembered as closed.
// Rule: SBS-C5, SHL-A1
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest';
import { resetSessionNews, setSessionNews } from '../shell/home';
import { openWorkPane, resetWorkPane, useWorkPane } from '../shell/workPane';
import { setPersonalPrefs } from '../personal/prefs';
import type { SettingsResponse } from '../settings/api';
import { setTimePrefs } from '../time';
import { dayStarts } from './Said';
import { replayed } from './replayed';
import { SessionScreen } from './SessionScreen';
import type { StreamEvent, SubSession } from './types';
import { clockOf } from './clock';
import { doingText } from './WorkLine';
import { Workspace } from './workspace/workspace';
import { taken, testStream } from './testStream';

// A screen left while its turn runs is followed on (screen.test.ts); here that would read the next test's stream.
vi.mock('../screen/looks', async (original) => ({ ...(await original<object>()), followScreenLooks: vi.fn() }));

const encoder = new TextEncoder();
let push: ((event: StreamEvent) => void) | undefined;
let calls: { url: string; init?: RequestInit }[];
let detail: object;
let subs: SubSession[];

const prefs = (defaultChat: 'on' | 'off') => setPersonalPrefs({ settings: {}, applied: { defaultChat } } as unknown as SettingsResponse);

beforeEach(() => {
  push = undefined;
  calls = [];
  detail = {};
  subs = [];
  window.localStorage.clear();
  Workspace.reset();
  resetWorkPane();
  prefs('on');
  setSessionNews({ defaultChatId: 'chat', defaultChatUnread: false, workUnread: false });
  setTimePrefs({ timeDisplay: 'absolute', clock: '24h' });
  window.matchMedia = (() => ({ matches: false, addEventListener() {}, removeEventListener() {} })) as unknown as typeof window.matchMedia;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url.endsWith('/stream')) {
      return new Response(testStream((controller) => {
        push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    const body = url.endsWith('/sub-sessions') ? { items: subs } : /^\/api\/sessions\/[^/?]+$/.test(url) ? detail : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  prefs('off');
  resetSessionNews();
  resetWorkPane();
  delete (window as { matchMedia?: unknown }).matchMedia;
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

async function open(id: string, events: StreamEvent[]) {
  render(<SessionScreen id={id} />);
  await waitFor(() => expect(push).toBeDefined());
  await act(async () => { replayed(events).forEach((e) => push!(e)); await taken(); });
}

const said = (seq: number, workflowId: string | undefined, message: object) => ({ seq, type: 'message.completed', workflowId, message }) as StreamEvent;
const handed: StreamEvent[] = [
  said(1, undefined, { type: 'userMessage', id: 'u1', text: 'compare the two years' }),
  { seq: 2, type: 'workflow.started', workflowId: 't1' },
  { seq: 3, type: 'node.completed', workflowId: 't1', node: { type: 'toolCall', id: 'tc1', name: 'EditSessions', state: 'ok' } },
  said(4, 't1', { type: 'agentMessage', id: 'a1', text: 'I handed it over.' }),
  { seq: 5, type: 'workflow.completed', workflowId: 't1', status: 'completed' },
];

describe('in the default chat', () => {
  test('that its beginning was folded into a summary is not said there, and is in any other session', async () => {
    const folded: StreamEvent[] = [...handed.slice(0, 2), { seq: 3, type: 'node.completed', workflowId: 't1', node: { type: 'compaction', id: 'cp1' } } as StreamEvent, ...handed.slice(3)];
    const line = 'The conversation so far was summarized';
    await open('chat', folded);
    expect(screen.getByText('I handed it over.')).toBeTruthy();
    expect(document.body.textContent).not.toContain(line);
    cleanup();

    push = undefined;
    await open('other', folded);
    // 날짜와 같은 줄로 선다 — 경고 상자가 아니다.
    const mark = screen.getByText(line, { exact: false }).closest('.said-mark');
    expect(mark?.getAttribute('role')).toBe('status');
    expect(document.querySelector('.message-list .alert')).toBeNull();
  });

  test('the card stands where the work was handed over, above the answer, and leads into it', async () => {
    subs = [{ id: 's1', title: 'Two years compared', state: 'running', updatedAt: 1, startedAt: Date.now() - 5000, doing: 'RunQuery', parentSessionId: 'chat', openedByWorkflowId: 't1' }];
    await open('chat', handed);

    const card = await screen.findByTestId('work-card-s1');
    expect(card.getAttribute('href')).toBe('/session/s1');
    expect(card.textContent).toMatch(/^Two years comparedUsing RunQuery · 0:0\d$/);
    expect(screen.getByText('I handed it over.').compareDocumentPosition(card) & Node.DOCUMENT_POSITION_PRECEDING).toBeTruthy();
    // 기본 채팅에는 돌아갈 곳도 제목도 없다.
    expect(screen.queryByTestId('back-to-default-chat')).toBeNull();
  });

  test('the result is a new message: it names the work, carries its file, and shows nothing of the words sent to the agent', async () => {
    await open('chat', [
      ...handed,
      said(6, 't2', { type: 'userMessage', id: 'r1', text: '[report] internal words', origin: 'report',
        reports: [{ sessionId: 's1', title: 'Two years compared', status: 'completed', files: ['outputs/years.csv', 'outputs/years.html'] },
          { sessionId: 's2', title: 'Another', status: 'failed' }] }),
      { seq: 7, type: 'workflow.started', workflowId: 't2' },
      said(8, 't2', { type: 'agentMessage', id: 'a2', text: 'Here is the comparison.' }),
      { seq: 9, type: 'workflow.completed', workflowId: 't2', status: 'completed' },
    ]);

    const reports = await screen.findByTestId('work-reports');
    expect([...reports.querySelectorAll('a')].map((a) => [a.getAttribute('href'), a.textContent])).toEqual([
      ['/session/s1', 'Two years compared'], ['/session/s2', 'AnotherFailed']]);
    expect(document.body.textContent).not.toContain('internal words');
    const end = await screen.findByTestId('turn-end-t2');
    expect(end.textContent).toContain('years.csv');
    vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined);
    // 판에서 열 수 있는 것은 열고, 없는 것은 이 대화의 작업 공간에서 내려받는다.
    fireEvent.click(within(end).getByText('years.csv'));
    await waitFor(() => expect(calls.some((c) => c.url.startsWith('/api/sessions/chat/files') && c.url.includes('years.csv'))).toBe(true));
  });

  test('news of what the conversation waited for is not drawn as the person’s words and cannot be edited', async () => {
    await open('chat', [
      said(1, 't1', { type: 'userMessage', id: 'w1', text: '1 update on internal words', origin: 'waited' }),
      { seq: 2, type: 'workflow.started', workflowId: 't1' },
      said(3, 't1', { type: 'agentMessage', id: 'a1', text: 'It is merged.' }),
      { seq: 4, type: 'workflow.completed', workflowId: 't1', status: 'completed' },
    ]);

    expect((await screen.findByTestId('wait-news')).textContent).toBe('News of what this conversation waited for');
    expect(document.body.textContent).not.toContain('internal words');
    expect(document.querySelector('.message-user')).toBeNull();
    expect(screen.queryByTestId('edit-question')).toBeNull();
  });

  test('a reopened list of work follows the signal that a conversation changed', async () => {
    subs = [{ id: 's1', title: 'w', state: 'running', updatedAt: 1, parentSessionId: 'chat', openedByWorkflowId: 't1' }];
    await open('chat', handed);
    await screen.findByTestId('work-card-s1');
    subs = [{ ...subs[0], state: 'idle', status: 'completed', endedAt: Date.now() }];
    act(() => { window.dispatchEvent(new Event('quvi:sessions-changed')); });
    await waitFor(() => expect(screen.getByTestId('work-card-s1').textContent).toContain('Done'));
  });
});

test('a conversation the default chat opened starts with what was handed over, leads back, and asks for no work of its own', async () => {
  detail = { id: 's1', parentSessionId: 'chat', title: 'Two years compared',
    brief: { request: 'compare the two years', requestFiles: ['a.csv'], goal: 'say what changed', scope: 'only the ledger', tell: 'tell me when the year closes' } };
  await open('s1', [
    said(1, 't1', { type: 'userMessage', id: 'b1', text: 'the whole brief as sent', origin: 'brief' }),
    { seq: 2, type: 'workflow.started', workflowId: 't1' },
    said(3, 't1', { type: 'agentMessage', id: 'a1', text: 'Working on it.' }),
  ]);

  const brief = await screen.findByTestId('brief');
  expect(brief.textContent).toContain('compare the two years');
  expect(brief.textContent).toContain('a.csv');
  expect(brief.textContent).toContain('say what changed');
  expect(brief.textContent).not.toContain('only the ledger');
  fireEvent.click(screen.getByTestId('brief-toggle'));
  expect(brief.textContent).toContain('only the ledger');
  expect(brief.textContent).toContain('tell me when the year closes');
  // 맡긴 글은 상자가 보인다 — 같은 말이 말풍선으로 또 서지 않는다.
  expect(screen.queryByText('the whole brief as sent')).toBeNull();
  expect(screen.getByTestId('back-to-default-chat').getAttribute('href')).toBe('/session/chat');
  expect(calls.some((c) => c.url.endsWith('/sub-sessions'))).toBe(false);
});

describe('the panel on the right', () => {
  function Pane() {
    return <output data-testid="pane">{String(useWorkPane().open)}</output>;
  }

  test('a work log gives way to the result panel, and opening the log closes that panel', async () => {
    await open('chat', handed);
    fireEvent.click(await screen.findByTestId('open-work-log'));
    expect(screen.getByTestId('work-log')).toBeTruthy();
    act(() => Workspace.open());
    expect(screen.queryByTestId('work-log')).toBeNull();
    fireEvent.click(screen.getByTestId('open-work-log'));
    expect(screen.getByTestId('work-log')).toBeTruthy();
    expect(Workspace.isOpen()).toBe(false);
  });

  test('the work pane steps aside while the conversation would be under 480px, and is not remembered as closed', async () => {
    openWorkPane(true);
    render(<Pane />);
    await open('chat', handed);
    vi.spyOn(document.getElementById('chatPane')!, 'getBoundingClientRect').mockReturnValue({ width: 470 } as DOMRect);
    fireEvent.click(await screen.findByTestId('open-work-log'));
    expect(screen.getByTestId('pane').textContent).toBe('false');
    expect(window.localStorage.getItem('quvi.workPane')).toBe('1');
    fireEvent.click(screen.getByLabelText('Close the work log'));
    expect(screen.getByTestId('pane').textContent).toBe('true');
  });
});

test('changing a write that has nothing to fill in rejects it and leaves the person writing how to change it', async () => {
  await open('chat', [
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'node.started', workflowId: 't1', node: { type: 'confirmation', id: 'k1', tool: 'EditSemantic', summary: ['rename a column'], state: 'waiting', origin: 'declared' } } as StreamEvent,
  ]);
  fireEvent.click(await screen.findByTestId('confirm-amend'));
  await waitFor(() => expect(screen.getByLabelText<HTMLTextAreaElement>('Message').value).toBe('Change it like this and do it again: '));
  const sent = calls.find((c) => c.url === '/api/sessions/chat/decisions');
  expect(JSON.parse(String(sent?.init?.body))).toEqual({ confirmationId: 'k1', decision: 'reject' });
  expect(calls.some((c) => c.url.endsWith('/messages'))).toBe(false);
});

test('a day line stands where the day changes, and before the first words only when they are not of today', () => {
  const at = (day: number, hour: number) => new Date(2026, 0, day, hour).getTime();
  const row = (key: string, time: number | undefined) => ({ key, workflowId: '', entry: { type: 'userMessage', id: key, text: key, at: time } }) as never;
  const rows = [row('a', at(2, 9)), row('b', at(2, 23)), row('c', undefined), row('d', at(3, 1))];
  expect([...dayStarts(rows, at(3, 12)).keys()]).toEqual(['a', 'd']);
  expect([...dayStarts(rows, at(2, 23)).keys()]).toEqual(['d']);
});

test('what a running work does is a sentence, and how long is a clock', () => {
  expect(doingText('RunQuery')).toBe('Using RunQuery');
  expect(doingText('reading the ledger')).toBe('reading the ledger');
  expect(doingText('  ')).toBe('Working');
  expect([42_000, 725_000, 3_723_000, -1].map(clockOf)).toEqual(['0:42', '12:05', '1:02:03', '0:00']);
});
