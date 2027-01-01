// invariant — where the deployment can stand two or more orchestrators, the new conversation offers them on a chip with the
// deployment's default first and opens on the one shown, and an open one offers the same chip and moves between turns; where it
// can stand one there is nothing to pick and the conversation names none. An open conversation says what runs it, and a refusal
// or an automatic move reads in the person's words.
// Rule: AGH-C16, AGH-C17
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { ApiError } from './api';
import { describeFailure } from './failure';
import { noticeText } from './format';
import { SessionScreen } from './SessionScreen';

let calls: { url: string; init?: RequestInit }[];
let capabilities: Record<string, unknown>;
let session: Record<string, unknown>;

beforeEach(() => {
  calls = [];
  capabilities = { orchestrator: { adapter: 'native', available: [{ adapter: 'native' }, { adapter: 'claude' }, { adapter: 'codex' }] },
    features: { attachments: false } };
  session = { id: 's1', title: 't', orchestrator: 'claude' };
  window.history.replaceState(null, '', '/');
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url === '/api/capabilities') return new Response(JSON.stringify(capabilities), { status: 200 });
    if (url === '/api/sessions' && init?.method === 'POST') return new Response(JSON.stringify({ id: 'n1' }), { status: 200 });
    if (url === '/api/sessions/s1') return new Response(JSON.stringify(session), { status: 200 });
    if (url.endsWith('/stream')) return new Response(new ReadableStream<Uint8Array>({ start() {} }), { status: 200 });
    const body = url === '/api/sessions' ? { items: [] } : url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

const input = () => screen.getByLabelText('Message') as HTMLTextAreaElement;
const opened = () => calls.filter((c) => c.url === '/api/sessions' && c.init?.method === 'POST')
  .map((c) => JSON.parse(c.init?.body as string) as Record<string, unknown>);

async function ask(text: string) {
  fireEvent.change(input(), { target: { value: text } });
  await act(async () => { fireEvent.keyDown(input(), { key: 'Enter' }); });
  await waitFor(() => expect(window.location.pathname).toBe('/session/n1'));
}

test('where several can stand the chip shows the deployment default first and the conversation opens on the one picked', async () => {
  render(<App />);
  const chip = await screen.findByTestId('orchestrator-chip');
  expect(chip.textContent).toBe('QUVI agent');
  fireEvent.click(chip);
  expect((await screen.findByTestId('orchestrator-item-native')).getAttribute('aria-checked')).toBe('true');
  expect(screen.getByTestId('orchestrator-item-native').textContent).toContain('Default');
  fireEvent.click(screen.getByTestId('orchestrator-item-codex'));
  expect(screen.getByTestId('orchestrator-chip').textContent).toBe('Codex');

  await ask('sales by region');
  expect(opened()[0].orchestrator).toBe('codex');
});

test('nothing picked: the one the chip shows goes along', async () => {
  render(<App />);
  await screen.findByTestId('orchestrator-chip');
  await ask('sales by region');
  expect(opened()[0].orchestrator).toBe('native');
});

test('where only one can stand there is nothing to pick and the conversation names none', async () => {
  capabilities = { orchestrator: { adapter: 'native', available: [{ adapter: 'native' }] }, features: { attachments: false } };
  render(<App />);
  await screen.findByLabelText('Message');
  // Until it is read again, what the last screen was offered stands (offersBefore).
  await waitFor(() => expect(screen.queryByTestId('orchestrator-chip')).toBeNull());
  await ask('sales by region');
  expect(opened()[0]).not.toHaveProperty('orchestrator');
});

test('an open conversation shows what runs it on the chip and moves to the one picked', async () => {
  render(<SessionScreen id="s1" />);
  const chip = await screen.findByTestId('orchestrator-chip');
  expect(chip.textContent).toBe('Claude Code');
  expect(screen.queryByTestId('session-orchestrator')).toBeNull();

  fireEvent.click(chip);
  session = { ...session, orchestrator: 'codex' };
  await act(async () => { fireEvent.click(await screen.findByTestId('orchestrator-item-codex')); });

  const moved = calls.filter((c) => c.url === '/api/sessions/s1/orchestrator');
  expect(moved.map((c) => JSON.parse(c.init?.body as string))).toEqual([{ orchestrator: 'codex' }]);
  await waitFor(() => expect(screen.getByTestId('orchestrator-chip').textContent).toBe('Codex'));
});

test('where only one can stand an open conversation has no chip and names what runs it only when it is not the QUVI agent', async () => {
  capabilities = { orchestrator: { adapter: 'native', available: [{ adapter: 'native' }] }, features: { attachments: false } };
  render(<SessionScreen id="s1" />);
  expect((await screen.findByTestId('session-orchestrator')).textContent).toBe('Claude Code');
  expect(screen.queryByTestId('orchestrator-chip')).toBeNull();
  cleanup();

  session = { id: 's1', title: 't', orchestrator: 'native' };
  render(<SessionScreen id="s1" />);
  await waitFor(() => expect(calls.filter((c) => c.url === '/api/capabilities').length).toBeGreaterThan(1));
  expect(screen.queryByTestId('session-orchestrator')).toBeNull();
});

/** The offers the screen asks for wait for `answer`, so what stands meanwhile can be looked at. */
function holdOffers() {
  const answered = globalThis.fetch;
  let answer!: (how?: 'refused' | 'unreadable') => Promise<void>;
  const held = new Promise<'refused' | 'unreadable' | undefined>((resolve) => {
    answer = async (how) => { await act(async () => { resolve(how); }); };
  });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url !== '/api/capabilities') return answered(url, init);
    calls.push({ url, init });
    const how = await held;
    if (how === 'unreadable') return new Response('<html>', { status: 200 });
    return new Response(JSON.stringify(capabilities), { status: how === 'refused' ? 403 : 200 });
  }));
  return answer;
}

/** The conversation is read and drawn, and the offers are asked for but not answered. */
async function openedWithOffersPending() {
  render(<SessionScreen id="s1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/capabilities')).toBe(true));
  await screen.findByTestId('model-chip');
}

test('until what can stand is read the header does not name what runs it, so nothing shows and goes where the chip says it', async () => {
  const answer = holdOffers();
  await openedWithOffersPending();
  expect(screen.queryByTestId('session-orchestrator')).toBeNull();

  await answer();
  expect((await screen.findByTestId('orchestrator-chip')).textContent).toBe('Claude Code');
  expect(screen.queryByTestId('session-orchestrator')).toBeNull();
});

test('where only one can stand the header names it once that is read', async () => {
  capabilities = { orchestrator: { adapter: 'claude', available: [{ adapter: 'claude' }] }, features: { attachments: false } };
  const answer = holdOffers();
  await openedWithOffersPending();
  expect(screen.queryByTestId('session-orchestrator')).toBeNull();

  await answer();
  expect((await screen.findByTestId('session-orchestrator')).textContent).toBe('Claude Code');
});

test.each(['refused', 'unreadable'] as const)('what can stand could not be read (%s): there is no chip, so the header names what runs it', async (how) => {
  const answer = holdOffers();
  await openedWithOffersPending();
  expect(screen.queryByTestId('session-orchestrator')).toBeNull();

  await answer(how);
  expect((await screen.findByTestId('session-orchestrator')).textContent).toBe('Claude Code');
  expect(screen.queryByTestId('orchestrator-chip')).toBeNull();
});

test('a conversation that went on on another because its own could not stand says which and why', () => {
  expect(noticeText({ type: 'notice', id: 'n1', level: 'warn', text: 'codex is not available', code: 'failure.orchestrator.moved',
    source: 'codex', detail: 'native' })).toBe('Codex is not available right now, so QUVI agent carries on with this conversation.');
});

test("the server's orchestrator refusals read in the person's words", () => {
  expect(describeFailure(new ApiError(400, 'the orchestrator codex is not available in this deployment', 'orchestrator.notAvailable')))
    .toBe('What you picked to run this conversation is not available here right now. Pick another.');
  expect(describeFailure(new ApiError(400, 'no orchestrator can run a conversation here', 'orchestrator.noneAvailable')))
    .toBe('Nothing can run a conversation here yet. Ask an administrator to register a model or connect an account.');
});

test("the person's own default opens their new conversation when it can stand, else the deployment's", async () => {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    if (url === '/api/capabilities') return new Response(JSON.stringify(capabilities), { status: 200 });
    if (url === '/api/settings') {
      return new Response(JSON.stringify({ settings: { orchestrator: 'codex' }, applied: { language: 'en' } }), { status: 200 });
    }
    if (url === '/api/sessions' && init?.method === 'POST') return new Response(JSON.stringify({ id: 'n1' }), { status: 200 });
    if (url.endsWith('/stream')) return new Response(new ReadableStream<Uint8Array>({ start() {} }), { status: 200 });
    const body = url === '/api/sessions' ? { items: [] } : url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return new Response(JSON.stringify(body), { status: 200 });
  }));
  render(<App />);
  await waitFor(() => expect(screen.getByTestId('orchestrator-chip').textContent).toBe('Codex'));
  await ask('sales by region');
  expect(opened()[0].orchestrator).toBe('codex');
});

test("the line that another person's background work was ended reads in the page's language", () => {
  expect(noticeText({ type: 'notice', id: 'n1', level: 'warn', text: 'Background work was ended', code: 'failure.sandbox.background_ended', source: '' }))
    .toBe("Background work left running was ended when the person asking changed. The files are still there.");
  expect(noticeText({ type: 'notice', id: 'n2', level: 'warn', text: 'x', code: 'failure.sandbox.background_ended_by_reopening', source: '' }))
    .toBe('Background work left running was ended because the conversation had to be opened again. The files are still there.');
});

test("the line that a conversation started over on a new record reads in the page's language", () => {
  expect(noticeText({ type: 'notice', id: 'n1', level: 'warn', text: 'x', code: 'failure.sandbox.started_over', source: '' }))
    .toContain("This conversation's workspace was cleaned up, so it started over.");
});

test("a result file that did not reach the person is named in the page's language", () => {
  expect(noticeText({ type: 'notice', id: 'n1', level: 'warn', text: 'x', code: 'failure.sandbox.file_too_large', source: '', detail: 'outputs/guide.pdf (15.0 MB > 10.0 MB)' }))
    .toBe('Not attached, over the file size limit: outputs/guide.pdf (15.0 MB > 10.0 MB)');
});
