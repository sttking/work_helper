import { socketToken } from '../auth/token';
import { markReached, markUpdating } from '../shell/updating';

/**
 * The conversation and session-list streams over one WebSocket (`/api/ws`), for a deployment whose front buffers
 * SSE. A subscription is one stream by the rules of its SSE route — the same events, the same resume number, the same token
 * check — and one socket carries all of them, so they do not share the browser's few connections to one origin.
 *
 * The deployment chooses (`/api/ws/config`): `auto` tries a socket first and goes on over SSE once it is plain that none works
 * here — one that never opened, or never answered a subscription, before any had; `ws` and `sse` use that one only.
 */

export type StreamSpec =
  | { stream: 'session'; sessionId: string; after: number; turns?: number }
  | { stream: 'sessions' };

/** `id` is the event's resume number when it has one; `event` is `ping` for a keep-alive. */
export interface Frame {
  id?: string;
  event?: string;
  data: unknown;
}

/** The agent refused the subscription (a conversation that is not the person's, a token it does not know). */
export class SocketRefused extends Error {
  constructor(readonly status: number, readonly code: string, said: string) {
    super(said || `HTTP ${status}`);
  }
}

/** No socket works here — the caller carries the stream over SSE instead. */
export class SocketUnavailable extends Error {}

type Mode = 'auto' | 'ws' | 'sse';

// The agent answers a subscription at once; no answer past this means the socket is not carrying frames.
const ACK_MS = 8_000;
// The agent pings every 15 s on each subscription; three missed pings mean the socket died without closing.
const SILENCE_MS = 45_000;
// quring-web closes with this when it cannot reach the agent — the server is updating, not the socket blocked.
const AGENT_AWAY = 1012;

let known: Mode | null = null;
// Whether a subscription was ever acknowledged on this page: what a socket that opened and then dropped does not take back.
let worked = false;
let unavailable = false;
let socket: WebSocket | null = null;
let connecting: Promise<WebSocket> | null = null;
let counter = 0;
let silence: ReturnType<typeof setTimeout> | undefined;
let heardAt = 0;

interface Subscription {
  readonly ws: WebSocket;
  acked: boolean;
  frame(frame: Frame): void;
  ack(): void;
  end(): void;
  refused(status: number, code: string, said: string): void;
  closed(code: number): void;
}
const subscriptions = new Map<string, Subscription>();

/** The deployment's choice, or a test's. Everything learnt about the sockets of this page is forgotten with it. */
export function setStreamTransport(mode: Mode | null): void {
  known = mode;
  worked = false;
  unavailable = false;
  socket = null;
  connecting = null;
  subscriptions.clear();
  clearTimeout(silence);
  silence = undefined;
}

async function configured(): Promise<Mode> {
  if (known) return known;
  try {
    const res = await fetch('/api/ws/config');
    if (res.ok) {
      const body = (await res.json()) as { transport?: unknown };
      if (body.transport === 'auto' || body.transport === 'ws' || body.transport === 'sse') {
        known = body.transport;
        return known;
      }
    }
  } catch {
    // An unanswered ask is asked again at the next stream; until then the default holds.
  }
  return 'auto';
}

/** Whether the next stream is to be tried over the socket. */
export async function socketWanted(): Promise<boolean> {
  if (typeof WebSocket === 'undefined') return false;
  const mode = await configured();
  return mode === 'ws' || (mode === 'auto' && !unavailable);
}

function url(): string {
  return `${window.location.protocol === 'https:' ? 'wss:' : 'ws:'}//${window.location.host}/api/ws`;
}

function heard(): void {
  clearTimeout(silence);
  silence = undefined;
  if (subscriptions.size === 0 || !socket) return;
  heardAt = Date.now();
  watchSilence(socket, SILENCE_MS);
}

// One timer looks at when the last frame came: a replay is thousands of frames, and a timer set anew for each costs as much as
// reading them.
function watchSilence(ws: WebSocket, ms: number): void {
  silence = setTimeout(() => {
    const left = heardAt + SILENCE_MS - Date.now();
    if (left > 0) watchSilence(ws, left);
    else ws.close();
  }, ms);
}

function dropAll(ws: WebSocket, code: number): void {
  if (socket === ws) {
    socket = null;
    clearTimeout(silence);
    silence = undefined;
  }
  for (const [name, sub] of [...subscriptions]) {
    if (sub.ws !== ws) continue;
    subscriptions.delete(name);
    sub.closed(code);
  }
}

function open(): Promise<WebSocket> {
  if (socket && socket.readyState === WebSocket.OPEN) return Promise.resolve(socket);
  if (connecting) return connecting;
  connecting = new Promise<WebSocket>((resolve, reject) => {
    const ws = new WebSocket(url());
    let opened = false;
    ws.onopen = () => {
      opened = true;
      socket = ws;
      connecting = null;
      resolve(ws);
    };
    ws.onmessage = (e) => {
      if (silence === undefined) heard();
      else heardAt = Date.now();
      if (typeof e.data === 'string') route(e.data);
    };
    ws.onerror = () => undefined;
    ws.onclose = (e) => {
      if (!opened) {
        connecting = null;
        reject(new Error('the stream socket did not open'));
        return;
      }
      dropAll(ws, e.code);
    };
  });
  return connecting;
}

function route(text: string): void {
  let frame: { op?: unknown; sub?: unknown; id?: unknown; event?: unknown; data?: unknown; status?: unknown; error?: unknown };
  try {
    frame = JSON.parse(text);
  } catch {
    return;
  }
  const sub = typeof frame.sub === 'string' ? subscriptions.get(frame.sub) : undefined;
  if (!sub) return;
  if (frame.op === 'subscribed') sub.ack();
  else if (frame.op === 'event') {
    sub.frame({
      id: typeof frame.id === 'string' ? frame.id : undefined,
      event: typeof frame.event === 'string' ? frame.event : undefined,
      data: frame.data,
    });
  } else if (frame.op === 'end') sub.end();
  else if (frame.op === 'error') {
    const error = (frame.error ?? {}) as { code?: unknown; message?: unknown };
    sub.refused(typeof frame.status === 'number' ? frame.status : 0,
      typeof error.code === 'string' ? error.code : '', typeof error.message === 'string' ? error.message : '');
  }
}

/** A socket that opens, or: in `auto` and before any ever worked, "use SSE"; otherwise the failure itself. */
async function opened(mode: Mode): Promise<WebSocket> {
  try {
    return await open();
  } catch (e) {
    if (mode === 'auto' && !worked) {
      unavailable = true;
      throw new SocketUnavailable();
    }
    // A socket that worked and cannot open now: the server is away, as when a request cannot reach it.
    if (worked) markUpdating();
    throw e;
  }
}

type Outcome = 'ended' | 'unauthorized';

function subscribe(ws: WebSocket, mode: Mode, spec: StreamSpec, token: string, onFrame: (frame: Frame) => void,
  onOpen: () => void, signal: AbortSignal): Promise<Outcome> {
  return new Promise<Outcome>((resolve, reject) => {
    const name = `s${++counter}`;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const leave = () => {
      clearTimeout(timer);
      signal.removeEventListener('abort', onAbort);
      subscriptions.delete(name);
      heard();
    };
    const onAbort = () => {
      leave();
      if (ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify({ op: 'unsubscribe', sub: name }));
      resolve('ended');
    };
    // No answer to the subscription: before any ever came, the socket is not carrying frames — SSE takes over; later it is a
    // drop like any other, and the screen opens again.
    const unanswered = () => {
      leave();
      ws.close();
      if (mode === 'auto' && !worked) {
        unavailable = true;
        reject(new SocketUnavailable());
      } else {
        reject(new Error('the stream socket did not answer a subscription'));
      }
    };
    const subscription: Subscription = {
      ws,
      acked: false,
      frame: onFrame,
      ack() {
        subscription.acked = true;
        clearTimeout(timer);
        worked = true;
        markReached();
        onOpen();
      },
      end() {
        leave();
        resolve('ended');
      },
      refused(status, code, said) {
        leave();
        if (status === 401) resolve('unauthorized');
        else reject(new SocketRefused(status, code, said));
      },
      closed(code) {
        leave();
        if (code === AGENT_AWAY) {
          markUpdating();
          reject(new Error('the agent could not be reached'));
        } else if (!subscription.acked && mode === 'auto' && !worked) {
          unavailable = true;
          reject(new SocketUnavailable());
        } else {
          resolve('ended');
        }
      },
    };
    subscriptions.set(name, subscription);
    if (signal.aborted) {
      subscriptions.delete(name);
      resolve('ended');
      return;
    }
    signal.addEventListener('abort', onAbort, { once: true });
    timer = setTimeout(unanswered, ACK_MS);
    ws.send(JSON.stringify({ op: 'subscribe', sub: name, token, ...spec }));
    heard();
  });
}

/**
 * One stream over the socket, until it ends — the server ending it, the socket dropping, or `signal`. Opening it again, from the
 * last number the reader holds, is the caller's, as with the SSE readers. Throws {@link SocketUnavailable} when SSE is to take
 * over, {@link SocketRefused} when the agent refused it.
 */
export async function readSocket(spec: StreamSpec, onFrame: (frame: Frame) => void, signal: AbortSignal,
  onOpen: () => void): Promise<void> {
  const mode = await configured();
  for (let attempt = 0; ; attempt++) {
    const token = await socketToken(attempt > 0);
    if (!token) throw new Error('no access token');
    if (signal.aborted) return;
    const ws = await opened(mode);
    if (signal.aborted) return;
    const outcome = await subscribe(ws, mode, spec, token, onFrame, onOpen, signal);
    if (outcome === 'ended') return;
    // The held token was not accepted: one new token, then the refusal is the answer.
    if (attempt > 0) throw new SocketRefused(401, 'auth.required', '');
  }
}
