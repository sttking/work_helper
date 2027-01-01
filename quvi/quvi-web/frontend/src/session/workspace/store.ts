// 작업 공간의 모듈들은 web_quvi 처럼 상태를 제 몸에 들고 고친다 — 화면(React)은 고친 뒤의 알림 하나를 받아 다시 그린다.
import { useSyncExternalStore } from 'react';

const listeners = new Set<() => void>();
let version = 0;

/** 상태를 고쳤다 — 화면이 다시 그린다. */
export function notify(): void {
  version++;
  listeners.forEach((l) => l());
}

function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  return () => listeners.delete(listener);
}

/** 작업 공간의 상태가 바뀔 때마다 다시 그린다. */
export function useWorkspaceVersion(): number {
  return useSyncExternalStore(subscribe, () => version, () => version);
}
