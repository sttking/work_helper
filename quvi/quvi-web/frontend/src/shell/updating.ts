import { useSyncExternalStore } from 'react';

/**
 * 서버가 잠시 닿지 않는 동안 — 배포가 컨테이너를 새 이미지로 다시 만드는 몇 초. 그동안 화면은 "업데이트 중"을 보이고 짧은 간격으로
 * 다시 묻는다. 서버가 무엇이든 답하면 걷힌다.
 */
let updating = false;
const listeners = new Set<() => void>();
const reached = new Set<() => void>();

export const RETRY_WHILE_UPDATING_MS = 1000;

export function isUpdating(): boolean {
  return updating;
}

export function markUpdating(): void {
  if (updating) return;
  updating = true;
  listeners.forEach((l) => l());
}

export function markReached(): void {
  if (!updating) return;
  updating = false;
  listeners.forEach((l) => l());
  // 기다리던 다시 묻기가 다음 간격을 기다리지 않고 곧바로 붙는다.
  const waiting = [...reached];
  reached.clear();
  waiting.forEach((w) => w());
}

export function useUpdating(): boolean {
  return useSyncExternalStore(
    (l) => {
      listeners.add(l);
      return () => listeners.delete(l);
    },
    () => updating,
  );
}

/**
 * 다음에 다시 묻기까지 기다린다 — 업데이트 중이면 `ms` 와 짧은 간격 중 짧은 쪽, 서버가 돌아오거나 `signal` 이 끊기면 그때 바로.
 */
export function retryAfter(ms: number, signal?: AbortSignal | null): Promise<void> {
  const wait = updating ? Math.min(ms, RETRY_WHILE_UPDATING_MS) : ms;
  return new Promise((resolve) => {
    const done = () => {
      clearTimeout(timer);
      reached.delete(done);
      signal?.removeEventListener('abort', done);
      resolve();
    };
    const timer = setTimeout(done, wait);
    reached.add(done);
    signal?.addEventListener('abort', done);
  });
}

/**
 * 서버에 닿지 못한 답인가 — 앞의 프록시가 낸 502·503(JSON 이 아니다)과 quring-web 이 에이전트에 닿지 못한 502(`agent.unreachable`).
 * 에이전트가 제 일로 낸 502(도구·받아쓰기 실패 등)는 서버가 답한 것이다.
 */
export async function unreachable(res: Response): Promise<boolean> {
  if (res.status !== 502 && res.status !== 503) return false;
  if (!(res.headers.get('Content-Type') ?? '').includes('json')) return true;
  try {
    const body = (await res.clone().json()) as { code?: unknown } | null;
    return body?.code === 'agent.unreachable';
  } catch {
    return true;
  }
}

/** 연결 자체가 끊긴 실패 — `fetch` 의 TypeError. 중단(AbortError)은 아니다. */
export function dropped(e: unknown, signal?: AbortSignal | null): boolean {
  return e instanceof TypeError && !signal?.aborted;
}
