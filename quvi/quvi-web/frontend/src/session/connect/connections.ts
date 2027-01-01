import { useEffect, useSyncExternalStore } from 'react';
import { authFetch } from '../../auth/token';

/** 보는 사람 자신의 MCP 서버 연결 하나 — GET /api/mcp-servers/my-connections. */
export interface Connection { serverName: string; ref: string; connected: boolean; connectedAt?: string }

/** `items` 가 없으면 아직 모른다(`asked` 전) 또는 읽지 못했다. `ahead` 는 서버의 시계가 이 PC 보다 앞선 ms 다. */
export interface Connections { asked: boolean; items?: Connection[]; ahead: number }

const FRESH_MS = 5_000;
const POLL_MS = 5_000;

let state: Connections = { asked: false, ahead: 0 };
let readAt = -Infinity;
let reading: Promise<void> | null = null;
const listeners = new Set<() => void>();
// 누른 카드 — 연결되거나 링크가 지날 때까지 다시 묻는다.
const awaited = new Map<string, { issuedAt: number; until: number }>();
let timer: ReturnType<typeof setInterval> | undefined;

function put(next: Connections) {
  state = next;
  listeners.forEach((l) => l());
}

function read(): Promise<void> {
  reading ??= (async () => {
    try {
      const res = await authFetch('/api/mcp-servers/my-connections');
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const body = (await res.json()) as { items?: Connection[] };
      const date = Date.parse(res.headers.get('Date') ?? '');
      put({ asked: true, items: body.items ?? [], ahead: Number.isNaN(date) ? 0 : date - Date.now() });
    } catch (e) {
      // 읽지 못하면 앞서 읽은 것도 지금의 것이라 말하지 않는다.
      console.warn('could not read the MCP Server connections:', e);
      put({ asked: true, ahead: state.ahead });
    } finally {
      readAt = Date.now();
      reading = null;
      settle();
    }
  })();
  return reading;
}

function settle() {
  for (const [ref, { issuedAt, until }] of awaited) {
    const found = state.items?.find((c) => c.ref === ref);
    if (Date.now() + state.ahead > until || (found && connectedSince(found, issuedAt) !== null)) awaited.delete(ref);
  }
  if (awaited.size > 0 && listeners.size > 0) {
    timer ??= setInterval(() => { if (!document.hidden) void read(); }, POLL_MS);
  } else {
    clearInterval(timer);
    timer = undefined;
  }
}

function onReturn() {
  if (!document.hidden) void read();
}

function subscribe(listener: () => void) {
  if (listeners.size === 0) {
    window.addEventListener('focus', onReturn);
    document.addEventListener('visibilitychange', onReturn);
  }
  listeners.add(listener);
  return () => {
    listeners.delete(listener);
    if (listeners.size > 0) return;
    window.removeEventListener('focus', onReturn);
    document.removeEventListener('visibilitychange', onReturn);
    settle();
  };
}

/** 카드가 서 있는 동안의 연결 — 창으로 돌아올 때마다, 누른 카드가 있으면 5초마다 다시 읽는다. */
export function useConnections(): Connections {
  const now = useSyncExternalStore(subscribe, () => state);
  useEffect(() => { if (Date.now() - readAt > FRESH_MS) void read(); }, []);
  return now;
}

/** 이 링크로 연결하러 갔다. */
export function awaitConnection(ref: string, issuedAt: number, until: number): void {
  awaited.set(ref, { issuedAt, until });
  settle();
}

/** 링크를 준 뒤에 연결됐으면 그때(ms), 아니면 null. */
export function connectedSince(c: Connection, issuedAt: number): number | null {
  const at = c.connected ? Date.parse(c.connectedAt ?? '') : NaN;
  return at >= issuedAt ? at : null;
}

export function forgetConnections(): void {
  awaited.clear();
  clearInterval(timer);
  timer = undefined;
  state = { asked: false, ahead: 0 };
  readAt = -Infinity;
}
