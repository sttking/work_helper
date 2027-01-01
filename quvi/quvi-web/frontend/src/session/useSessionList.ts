import { useEffect, useRef, useState } from 'react';
import { retryAfter } from '../shell/updating';
import { markSessionRead, readSessionListStream, SESSION_CHANGED, SESSION_READ } from './api';
import { isUnread } from './readMark';
import type { SessionSummary } from './types';

const RETRY_FIRST_MS = 1000;
const RETRY_MAX_MS = 15000;
// The server pings every 15 s; three missed pings mean the connection died without closing (a proxy dropped it).
const SILENCE_MS = 45_000;
// The 20 s safety re-read (q-play's) — a missed signal, or a server without the stream, is corrected within it.
const POLL_MS = 20_000;
// A burst of signals is one re-read: the first starts the window, the rest ride on it.
const COALESCE_MS = 300;
// Looking at a conversation reads it: the dot goes at once, the server hears it gathered (q-play READ_POST_MS).
const READ_POST_MS = 300;

export function useDocumentVisible(): boolean {
  const [visible, setVisible] = useState(() => document.visibilityState !== 'hidden');
  useEffect(() => {
    const onChange = () => setVisible(document.visibilityState !== 'hidden');
    document.addEventListener('visibilitychange', onChange);
    return () => document.removeEventListener('visibilitychange', onChange);
  }, []);
  return visible;
}

/**
 * 내 대화 목록이 바뀐 것을 듣는다 — 목록 스트림의 신호, 20 초마다, 탭이 돌아올 때 `onChanged`(다시 읽기), 읽음 표시(스트림의
 * `session.read` 와 이 화면이 올린 {@link SESSION_READ})는 `onRead`. 스트림이 없거나(404) 끊긴 동안에도 20 초 다시 읽기는 돈다.
 * 두 콜백은 바뀌어도 연결을 다시 열지 않는다.
 */
export function useSessionListSignals(onChanged: () => void, onRead: (sessionId: string, readAt: number) => void, visible: boolean): void {
  const changed = useRef(onChanged);
  changed.current = onChanged;
  const read = useRef(onRead);
  read.current = onRead;

  useEffect(() => {
    let timer: ReturnType<typeof setTimeout> | undefined;
    const soon = () => {
      if (timer !== undefined) return;
      timer = setTimeout(() => {
        timer = undefined;
        changed.current();
      }, COALESCE_MS);
    };
    const poll = setInterval(() => changed.current(), POLL_MS);
    const marked = (e: Event) => {
      const { sessionId, readAt } = (e as CustomEvent<{ sessionId: string; readAt: number }>).detail;
      read.current(sessionId, readAt);
    };
    window.addEventListener(SESSION_READ, marked);

    const abort = new AbortController();
    let retry = RETRY_FIRST_MS;
    let opened = false;
    (async () => {
      while (!abort.signal.aborted) {
        const connection = new AbortController();
        const stop = () => connection.abort();
        abort.signal.addEventListener('abort', stop);
        let silence: ReturnType<typeof setTimeout> | undefined;
        const heard = () => {
          clearTimeout(silence);
          silence = setTimeout(stop, SILENCE_MS);
        };
        try {
          await readSessionListStream(
            (event) => {
              retry = RETRY_FIRST_MS;
              if (event.type === 'session.read') read.current(event.sessionId, event.readAt);
              else {
                soon();
                if (event.sessionId) window.dispatchEvent(new CustomEvent(SESSION_CHANGED, { detail: { sessionId: event.sessionId } }));
              }
            },
            connection.signal,
            () => {
              // A reconnect after a drop: what changed while it was down comes with one re-read.
              if (opened) soon();
              opened = true;
              heard();
            },
            heard,
          );
        } catch {
          // 끊김·오류는 아래에서 같은 길로 다시 연다.
        }
        clearTimeout(silence);
        abort.signal.removeEventListener('abort', stop);
        if (abort.signal.aborted) return;
        await retryAfter(retry, abort.signal);
        retry = Math.min(retry * 2, RETRY_MAX_MS);
      }
    })();

    return () => {
      abort.abort();
      clearTimeout(timer);
      clearInterval(poll);
      window.removeEventListener(SESSION_READ, marked);
    };
  }, []);

  // When the tab comes back: what the stream missed while it slept.
  const wasVisible = useRef(visible);
  useEffect(() => {
    if (visible && !wasVisible.current) changed.current();
    wasVisible.current = visible;
  }, [visible]);
}

/**
 * 연 대화의 읽음 표시를 서버에 올린다(CCH-I24) — 열 때와 탭이 그 대화로 돌아올 때 한 번, 그 뒤로는 보는 동안 읽지 않은 답이나
 * 확인할 메시지(`toCheckAt`)가 올 때만. 렌더마다 쓰지 않는다. `onLocal` 은 응답을 기다리지 않고 점을 걷는다 — `at` 을 모르면(서버의
 * 지금) undefined 다.
 */
export function useReadMark(openId: string | null, openRow: SessionSummary | undefined, toCheckAt: number | undefined, visible: boolean,
  onLocal: (id: string, at: number | undefined) => void): void {
  const local = useRef(onLocal);
  local.current = onLocal;
  const looked = useRef<string | null>(null);
  const tried = useRef(new Map<string, number>());
  const known = [openRow?.answeredAt, toCheckAt].filter((at) => at !== undefined);
  const upTo = known.length === 0 ? undefined : Math.max(...known);
  const openUnread = toCheckAt !== undefined || (openRow !== undefined && isUnread(openRow));
  useEffect(() => {
    if (openId === null || !visible) {
      looked.current = null;
      return;
    }
    const first = looked.current !== openId;
    const fresh = openUnread && upTo !== undefined && (tried.current.get(openId) ?? -1) < upTo;
    if (!first && !fresh) return;
    const id = openId;
    const timer = setTimeout(() => {
      looked.current = id;
      tried.current.set(id, upTo ?? -1);
      local.current(id, upTo);
      // The response comes back through SESSION_READ; a refusal (not mine, a server without read marks) leaves the list's word.
      markSessionRead(id, upTo).catch(() => undefined);
    }, READ_POST_MS);
    return () => clearTimeout(timer);
  }, [openId, visible, upTo, openUnread]);
}
