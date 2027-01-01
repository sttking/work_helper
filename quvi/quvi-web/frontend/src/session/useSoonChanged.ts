import { useEffect, useRef } from 'react';
import { SESSION_CHANGED, SESSIONS_CHANGED } from './api';

// 목록 신호는 몰려 온다 — 한 번의 읽기로 모은다.
const COALESCE_MS = 300;

/** 내 대화 가운데 무엇이든 바뀌었다는 신호마다, 몰려 온 것은 한 번에 `onChanged` 를 부른다. `on` 이 아니면 듣지 않는다. */
export function useSoonChanged(on: boolean, onChanged: () => void): void {
  const changed = useRef(onChanged);
  changed.current = onChanged;
  useEffect(() => {
    if (!on) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const soon = () => { timer ??= setTimeout(() => { timer = undefined; changed.current(); }, COALESCE_MS); };
    window.addEventListener(SESSION_CHANGED, soon);
    window.addEventListener(SESSIONS_CHANGED, soon);
    return () => {
      clearTimeout(timer);
      window.removeEventListener(SESSION_CHANGED, soon);
      window.removeEventListener(SESSIONS_CHANGED, soon);
    };
  }, [on]);
}
