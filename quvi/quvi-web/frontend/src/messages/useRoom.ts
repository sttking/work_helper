import { useCallback, useEffect, useRef, useState } from 'react';
import { ApiError, readStream, SESSION_READ } from '../session/api';
import { applyEvent, emptySession, type SessionState } from '../session/reducer';
import { retryAfter } from '../shell/updating';
import { useDocumentVisible } from '../session/useSessionList';
import { getRoom, listMessages, PAGE_MAX, readRoom, type RoomDetail, type RoomMessage } from './api';
import { useRoomSignals } from './useRooms';

const FIRST_PAGE = 50;
const RETRY_FIRST_MS = 1000;
const RETRY_MAX_MS = 15_000;

export interface RoomView {
  /** null: 읽는 중. `gone`: 없거나 내가 들어 있지 않은 방 — 서버는 둘을 가르지 않는다. */
  room: RoomDetail | null | 'gone' | 'failed';
  messages: RoomMessage[];
  /** 앞쪽이 더 있다. */
  hasOlder: boolean;
  loadingOlder: boolean;
  loadOlder: () => void;
  refresh: () => Promise<void>;
}

/** 열어 둔 방 하나 — 방에 일이 있을 때마다 방과 말을 다시 읽는다. 고치기·회수·읽음이 앞의 말도 바꾸므로 읽어 둔 쪽을 함께 다시 읽는다. */
export function useRoom(id: string): RoomView {
  const [room, setRoom] = useState<RoomView['room']>(null);
  const [messages, setMessages] = useState<RoomMessage[]>([]);
  const [before, setBefore] = useState<number | undefined>(undefined);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const seq = useRef(0);
  const count = useRef(0);
  const older = useRef(false);

  const refresh = useCallback(async () => {
    const n = ++seq.current;
    const limit = Math.min(PAGE_MAX, Math.max(FIRST_PAGE, count.current));
    try {
      const [detail, page] = await Promise.all([getRoom(id), listMessages(id, limit)]);
      if (n !== seq.current) return;
      setRoom(detail);
      setMessages((prev) => {
        // 다시 읽은 첫 말보다 앞에 읽어 둔 것은 그대로 둔다.
        const at = page.messages.length === 0 ? -1 : prev.findIndex((m) => m.id === page.messages[0].id);
        const all = [...(at > 0 ? prev.slice(0, at) : []), ...page.messages];
        if (at <= 0) setBefore(page.before);
        count.current = all.length;
        return all;
      });
    } catch (e) {
      if (n !== seq.current) return;
      if (e instanceof ApiError && e.status === 404) setRoom('gone');
      // 이미 그린 방은 잠깐 닿지 않아도 그대로 둔다 — 다음 신호가 다시 읽는다.
      else setRoom((prev) => (prev === null ? 'failed' : prev));
    }
  }, [id]);

  useEffect(() => {
    void refresh();
    return () => { seq.current++; };
  }, [refresh]);
  useRoomSignals(() => void refresh(), id);

  const loadOlder = () => {
    if (older.current || before === undefined) return;
    older.current = true;
    setLoadingOlder(true);
    listMessages(id, FIRST_PAGE, before).then((page) => {
      setBefore(page.before);
      setMessages((prev) => {
        const had = new Set(prev.map((m) => m.id));
        const all = [...page.messages.filter((m) => !had.has(m.id)), ...prev];
        count.current = all.length;
        return all;
      });
    }, () => undefined).finally(() => {
      older.current = false;
      setLoadingOlder(false);
    });
  };

  return { room, messages, hasOlder: before !== undefined, loadingOlder, loadOlder, refresh };
}

/** 보고 있는 방의 말을 읽은 것으로 올린다 — 새로 온 것이 있을 때만, 탭이 보일 때만. 사이드바의 줄은 응답을 기다리지 않고 걷힌다. */
export function useRoomRead(id: string, messages: RoomMessage[]): void {
  const visible = useDocumentVisible();
  const posted = useRef('');
  const seen = messages.map((m) => m.id).join(' ');
  useEffect(() => {
    if (!visible || messages.length === 0 || posted.current === seen) return;
    posted.current = seen;
    const last = messages[messages.length - 1];
    readRoom(id, last.id).then(() => {
      const readAt = Math.max(...messages.map((m) => m.at));
      window.dispatchEvent(new CustomEvent(SESSION_READ, { detail: { sessionId: id, readAt } }));
    }, () => {
      // 올리지 못했으면 다음에 다시 읽을 때 다시 올린다.
      posted.current = '';
    });
    // 말의 id 가 같으면 읽을 것도 같다.
  }, [id, visible, seen]);
}

/**
 * 내가 이 방에서 부른 턴 — 도는 동안(`after` 가 있는 동안) 세션 스트림을 그 번호 뒤부터 읽어 도구·생각·답·질문을 접는다. 끝난 뒤에도
 * 다음 턴까지 남아 있어, 답 없이 끝난 까닭을 그 자리에 보인다.
 */
export function useRoomTurn(id: string, after: number | undefined, onEnded: () => void): SessionState {
  const [state, setState] = useState<SessionState>(emptySession);
  const ended = useRef(onEnded);
  ended.current = onEnded;

  useEffect(() => {
    if (after === undefined) return;
    setState(emptySession);
    const abort = new AbortController();
    let last = after;
    let retry = RETRY_FIRST_MS;
    (async () => {
      while (!abort.signal.aborted) {
        try {
          await readStream(id, last, (event) => {
            retry = RETRY_FIRST_MS;
            last = Math.max(last, event.seq);
            setState((prev) => applyEvent(prev, event, Date.now()));
          }, abort.signal);
        } catch {
          // 끊김·오류는 아래에서 같은 길로 다시 연다.
        }
        if (abort.signal.aborted) return;
        await retryAfter(retry, abort.signal);
        retry = Math.min(retry * 2, RETRY_MAX_MS);
      }
    })();
    return () => abort.abort();
  }, [id, after]);

  const running = useRef(false);
  useEffect(() => {
    const now = state.workflowId !== null;
    if (running.current && !now) ended.current();
    running.current = now;
  }, [state.workflowId]);
  return state;
}
