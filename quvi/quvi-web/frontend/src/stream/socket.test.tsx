import { act, cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { forgetToken } from '../auth/token';
import { readStream } from '../session/api';
import { SessionScreen } from '../session/SessionScreen';
import type { StreamEvent } from '../session/types';
import { setStreamTransport } from './socket';

// boundary — the conversation stream can ride one WebSocket (`/api/ws`) as well as SSE: the same events end in the same screen,
// a socket that never opens (a front that does not pass the upgrade) hands the stream to SSE and is not tried again, a stream
// that dropped opens again from its last number and so receives a card that arrived meanwhile, and a deployment can ask for
// one carrier only.
// Rule: SHL-C4

type Frame = Record<string, unknown>;

class FakeSocket {
  static OPEN = 1;
  static made: FakeSocket[] = [];
  /** How the next sockets behave: they open, they never open (the front refuses the upgrade), or they open and never answer. */
  static behaviour: 'works' | 'refused' | 'mute' = 'works';
  static onSubscribe: (socket: FakeSocket, frame: Frame) => void = () => undefined;
  readyState = 0;
  sent: Frame[] = [];
  onopen: (() => void) | null = null;
  onmessage: ((e: { data: string }) => void) | null = null;
  onclose: ((e: { code: number }) => void) | null = null;
  onerror: (() => void) | null = null;

  constructor(readonly url: string) {
    FakeSocket.made.push(this);
    setTimeout(() => {
      if (FakeSocket.behaviour === 'refused') {
        this.onerror?.();
        this.onclose?.({ code: 1006 });
        return;
      }
      this.readyState = FakeSocket.OPEN;
      this.onopen?.();
    }, 0);
  }

  send(text: string) {
    const frame = JSON.parse(text) as Frame;
    this.sent.push(frame);
    if (frame.op !== 'subscribe' || FakeSocket.behaviour === 'mute') return;
    this.say({ op: 'subscribed', sub: frame.sub });
    FakeSocket.onSubscribe(this, frame);
  }

  say(frame: Frame) {
    this.onmessage?.({ data: JSON.stringify(frame) });
  }

  /** An event of the subscription, as the agent sends it. */
  event(sub: unknown, e: StreamEvent) {
    this.say({ op: 'event', sub, id: String(e.seq), data: e });
  }

  drop(code = 1006) {
    this.readyState = 3;
    this.onclose?.({ code });
  }

  close() {
    this.drop(1000);
  }
}

const encoder = new TextEncoder();
const json = (body: unknown) => new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } });
let fetched: string[];
let sse: ((e: StreamEvent) => void) | undefined;

beforeEach(() => {
  FakeSocket.made = [];
  FakeSocket.behaviour = 'works';
  FakeSocket.onSubscribe = () => undefined;
  fetched = [];
  sse = undefined;
  forgetToken();
  setStreamTransport('auto');
  vi.stubGlobal('WebSocket', FakeSocket);
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    fetched.push(url);
    if (url === '/api/auth/token') return json({ accessToken: 'tok-1', expiresIn: 600 });
    if (url.endsWith('/stream')) {
      return new Response(new ReadableStream<Uint8Array>({
        start(controller) {
          sse = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
          init?.signal?.addEventListener('abort', () => controller.error(new DOMException('aborted', 'AbortError')));
        },
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    return json({});
  }));
});
afterEach(() => {
  cleanup();
  setStreamTransport('sse');
  vi.unstubAllGlobals();
});

const events: StreamEvent[] = [
  { seq: 1, type: 'session.updated', state: 'running' },
  { seq: 2, type: 'workflow.started', workflowId: 't1' },
  { seq: 3, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'list the tables' } },
  { seq: 4, type: 'message.completed', workflowId: 't1', message: { type: 'agentMessage', id: 'a1', text: 'Three tables.' } },
  { seq: 5, type: 'workflow.completed', workflowId: 't1', status: 'completed' },
  { seq: 6, type: 'session.updated', state: 'idle' },
];

const card: StreamEvent = {
  seq: 7, type: 'node.started', workflowId: 't2',
  node: { type: 'confirmation', id: 'k1', tool: 'EditSemantic', summary: ['rename a column'], rowCap: 100, state: 'waiting', origin: 'declared' },
};

async function collect(open: (signal: AbortSignal, onEvent: (e: StreamEvent) => void, onOpen: () => void) => Promise<void>) {
  const got: StreamEvent[] = [];
  const abort = new AbortController();
  let opened = 0;
  const done = open(abort.signal, (e) => got.push(e), () => opened++);
  // What a test awaits after it aborted: the stream is over, however it says so.
  const over = done.then(() => undefined, () => undefined);
  return { got, abort, done, over, opened: () => opened };
}

test('a conversation opened over the socket names its token and where to resume, and ends when the agent ends it', async () => {
  FakeSocket.onSubscribe = (socket, frame) => {
    events.forEach((e) => socket.event(frame.sub, e));
    socket.say({ op: 'end', sub: frame.sub });
  };

  const run = await collect((signal, onEvent, onOpen) => readStream('c1', 4, onEvent, signal, onOpen));
  await run.done;

  const subscribe = FakeSocket.made[0].sent[0];
  expect(FakeSocket.made[0].url).toMatch(/^wss?:\/\/[^/]+\/api\/ws$/);
  expect(subscribe).toMatchObject({ op: 'subscribe', stream: 'session', sessionId: 'c1', after: 4, token: 'tok-1' });
  expect(run.got.map((e) => e.seq)).toEqual([1, 2, 3, 4, 5, 6]);
  expect(run.opened()).toBe(1);
  expect(fetched.filter((u) => u.endsWith('/stream'))).toEqual([]);
});

test('the same events end in the same screen whichever way they came', async () => {
  const shown = async () => {
    render(<SessionScreen id="c1" />);
    await waitFor(() => expect(sse !== undefined || FakeSocket.made.length > 0).toBe(true));
    await act(async () => {
      if (sse) events.forEach(sse);
      else FakeSocket.made[0].sent.filter((f) => f.op === 'subscribe').forEach((f) => events.forEach((e) => FakeSocket.made[0].event(f.sub, e)));
    });
    await screen.findByText('Three tables.');
    const text = document.body.textContent;
    cleanup();
    return text;
  };

  setStreamTransport('sse');
  const bySse = await shown();
  FakeSocket.made = [];
  sse = undefined;
  setStreamTransport('ws');
  const bySocket = await shown();

  expect(bySocket).toBe(bySse);
  expect(FakeSocket.made.length).toBeGreaterThan(0);
});

test('a socket that never opens hands the stream to SSE once and is not tried again', async () => {
  FakeSocket.behaviour = 'refused';

  const first = await collect((signal, onEvent, onOpen) => readStream('c1', 0, onEvent, signal, onOpen));
  await waitFor(() => expect(sse).toBeDefined());
  sse!(events[0]);
  await waitFor(() => expect(first.got.length).toBe(1));
  first.abort.abort();
  await first.over;
  const second = await collect((signal, onEvent, onOpen) => readStream('c2', 0, onEvent, signal, onOpen));
  await waitFor(() => expect(fetched.filter((u) => u.endsWith('/stream')).length).toBe(2));
  second.abort.abort();
  await second.over;

  expect(FakeSocket.made).toHaveLength(1);
});

test('a socket that opens and never answers a subscription is given up on the same way', async () => {
  vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout'], shouldAdvanceTime: true });
  FakeSocket.behaviour = 'mute';
  try {
    const run = await collect((signal, onEvent, onOpen) => readStream('c1', 0, onEvent, signal, onOpen));
    await vi.advanceTimersByTimeAsync(9_000);
    await waitFor(() => expect(fetched.filter((u) => u.endsWith('/stream')).length).toBe(1));
    run.abort.abort();
    await run.over;
  } finally {
    vi.useRealTimers();
  }
});

test('a stream that dropped opens again from its last number and gets the card that came meanwhile', async () => {
  let drop: (() => void) | undefined;
  FakeSocket.onSubscribe = (socket, frame) => {
    const after = Number(frame.after);
    events.filter((e) => e.seq > after).forEach((e) => socket.event(frame.sub, e));
    // The agent has the card in its log; a stream resumed after the last number holds it.
    if (after >= 6 && FakeSocket.made.length > 1) socket.event(frame.sub, card);
    drop = () => socket.drop();
  };
  render(<SessionScreen id="c1" />);
  await screen.findByText('Three tables.');

  await act(async () => drop!());
  await waitFor(() => expect(FakeSocket.made).toHaveLength(2), { timeout: 4000 });

  const card1 = await screen.findByTestId('confirm-k1', {}, { timeout: 4000 });
  expect(card1.textContent).toContain('rename a column');
  expect(FakeSocket.made[1].sent[0]).toMatchObject({ op: 'subscribe', stream: 'session', sessionId: 'c1', after: 6 });
}, 15_000);

test('a token the agent does not accept is renewed once, then the refusal stands', async () => {
  let tokens = 0;
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url === '/api/auth/token') return json({ accessToken: `tok-${++tokens}`, expiresIn: 600 });
    return json({});
  }));
  FakeSocket.onSubscribe = (socket, frame) => {
    if (frame.token === 'tok-1') {
      socket.say({ op: 'error', sub: frame.sub, status: 401, error: { code: 'auth.required', message: 'identity token required' } });
    } else {
      socket.say({ op: 'end', sub: frame.sub });
    }
  };

  const run = await collect((signal, onEvent, onOpen) => readStream('c1', 0, onEvent, signal, onOpen));
  await run.done;

  expect(FakeSocket.made[0].sent.filter((f) => f.op === 'subscribe').map((f) => f.token)).toEqual(['tok-1', 'tok-2']);
});

test('a conversation that is not the person\'s is refused as the SSE route answers it', async () => {
  FakeSocket.onSubscribe = (socket, frame) => {
    socket.say({ op: 'error', sub: frame.sub, status: 404, error: { code: 'session.notFound', message: 'no such session' } });
  };

  const run = await collect((signal, onEvent, onOpen) => readStream('c9', 0, onEvent, signal, onOpen));

  await expect(run.done).rejects.toMatchObject({ status: 404, code: 'session.notFound' });
});

test('a deployment set to SSE never reaches for a socket, and one set to sockets does not fall back', async () => {
  setStreamTransport('sse');
  const bySse = await collect((signal, onEvent, onOpen) => readStream('c1', 0, onEvent, signal, onOpen));
  await waitFor(() => expect(sse).toBeDefined());
  bySse.abort.abort();
  await bySse.over;
  expect(FakeSocket.made).toHaveLength(0);

  setStreamTransport('ws');
  FakeSocket.behaviour = 'refused';
  const byWs = await collect((signal, onEvent, onOpen) => readStream('c1', 0, onEvent, signal, onOpen));
  await expect(byWs.done).rejects.toThrow();
  expect(fetched.filter((u) => u.endsWith('/stream'))).toHaveLength(1);
});
