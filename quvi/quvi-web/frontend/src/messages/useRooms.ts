import { useCallback, useEffect, useRef, useState } from 'react';
import { SESSION_CHANGED } from '../session/api';
import { findRooms, listRooms, PAGE_MAX, type FoundRooms, type KeepDays, type Room } from './api';

/** 신호를 놓쳤거나 스트림이 없는 서버라도 이 안에 따라온다. */
export const POLL_MS = 20_000;
const SETTLE_MS = 300;
const FIND_AFTER_MS = 300;

/** 방에 일이 있었다는 신호(`only` 면 그 방의 것만), 20 초마다, 탭이 돌아올 때 `again` 을 부른다. 잇달아 온 신호는 한 번이다. */
export function useRoomSignals(again: () => void, only?: string): void {
  const latest = useRef(again);
  latest.current = again;
  useEffect(() => {
    let timer: ReturnType<typeof setTimeout> | undefined;
    const soon = (e: Event) => {
      if (only !== undefined && (e as CustomEvent<{ sessionId?: string }>).detail?.sessionId !== only) return;
      timer ??= setTimeout(() => {
        timer = undefined;
        latest.current();
      }, SETTLE_MS);
    };
    const seen = () => { if (document.visibilityState !== 'hidden') latest.current(); };
    const poll = setInterval(seen, POLL_MS);
    window.addEventListener(SESSION_CHANGED, soon);
    document.addEventListener('visibilitychange', seen);
    return () => {
      clearTimeout(timer);
      clearInterval(poll);
      window.removeEventListener(SESSION_CHANGED, soon);
      document.removeEventListener('visibilitychange', seen);
    };
  }, [only]);
}

const newestFirst = (a: Room, b: Room) => b.updatedAt - a.updatedAt || (a.id < b.id ? -1 : 1);

/** 내 방의 목록 — 최근에 말이 온 것부터, 한 쪽씩. */
export function useRooms() {
  const [rooms, setRooms] = useState<Room[] | null>(null);
  const [keepDays, setKeepDays] = useState<KeepDays | undefined>(undefined);
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState(false);
  const next = useRef<string | undefined>(undefined);
  const count = useRef(0);
  const seq = useRef(0);
  const more = useRef(false);

  const refresh = useCallback(() => {
    const n = ++seq.current;
    more.current = false;
    setBusy(false);
    const limit = Math.min(PAGE_MAX, Math.max(50, count.current));
    listRooms(undefined, limit).then((page) => {
      if (n !== seq.current) return;
      setFailed(false);
      setKeepDays(page.keepDays);
      setRooms((prev) => {
        // 첫 쪽보다 뒤에 읽어 둔 줄은 남긴다 — 다만 첫 쪽이 전부면 거기 없는 방은 이제 내 것이 아니다.
        const oldest = page.rooms[page.rooms.length - 1];
        const kept = page.next === undefined || oldest === undefined ? []
          : (prev ?? []).filter((r) => newestFirst(oldest, r) < 0 && !page.rooms.some((x) => x.id === r.id));
        if (kept.length === 0) next.current = page.next;
        const all = [...page.rooms, ...kept].sort(newestFirst);
        count.current = all.length;
        return all;
      });
    }, () => { if (n === seq.current) setFailed(true); });
  }, []);

  useEffect(() => {
    refresh();
    return () => { seq.current++; };
  }, [refresh]);
  useRoomSignals(refresh);

  const loadMore = () => {
    if (more.current || next.current === undefined) return;
    more.current = true;
    setBusy(true);
    const n = seq.current;
    listRooms(next.current).then((page) => {
      if (n !== seq.current) return;
      next.current = page.next;
      setRooms((prev) => {
        const had = new Set((prev ?? []).map((r) => r.id));
        const all = [...(prev ?? []), ...page.rooms.filter((r) => !had.has(r.id))];
        count.current = all.length;
        return all;
      });
    }, () => undefined).finally(() => {
      if (n !== seq.current) return;
      more.current = false;
      setBusy(false);
    });
  };

  return { rooms, keepDays, failed, busy, refresh, loadMore };
}

/** 이름과 말에서 찾은 것 — 찾는 말이 없으면 null, 답이 오기 전에는 앞의 답이다. */
export function useFound(words: string): { found: FoundRooms | null; failed: boolean; waiting: boolean } {
  const [state, setState] = useState<{ words: string; found: FoundRooms | null; failed: boolean }>({ words: '', found: null, failed: false });
  useEffect(() => {
    if (words === '') {
      setState({ words: '', found: null, failed: false });
      return;
    }
    let live = true;
    const timer = setTimeout(() => {
      findRooms(words).then(
        (found) => { if (live) setState({ words, found, failed: false }); },
        () => { if (live) setState({ words, found: null, failed: true }); },
      );
    }, FIND_AFTER_MS);
    return () => {
      live = false;
      clearTimeout(timer);
    };
  }, [words]);
  return { found: words === '' ? null : state.found, failed: state.failed && state.words === words, waiting: state.words !== words };
}
