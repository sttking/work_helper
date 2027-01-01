import { useEffect, useRef, useState } from 'react';
import { retryAfter } from '../shell/updating';
import { announceSessionsChanged, earlierEvents, getSession, readStream } from './api';
import { applyEvent, emptySession, prependEarlier, retractFrom, type SessionState } from './reducer';
import type { Member, SessionBrief, StreamEvent, SubSession } from './types';
import type { Effort } from '../settings/api';

type Pin = { effort?: Effort; model?: string; universeId?: number; orchestrator?: 'native' | 'claude' | 'codex' };

/** 이 탭에서 본 대화의 머리 — 돌아오면 다시 읽는 동안 이것이 선다. 비워 두면 제목과 칩이 매번 사라졌다 선다. */
const seen = new Map<string, { title: string | undefined; pin: Pin; members: Member[]; opened: { by: boolean; brief: SessionBrief | null } | null }>();

export type Connection = 'connecting' | 'open' | 'reconnecting';

const RETRY_FIRST_MS = 1000;
const RETRY_MAX_MS = 15000;
// 재생이 이만큼 끊기면 끝 표시를 기다리지 않고 받은 데까지 그린다.
const REPLAY_STALL_MS = 300;
// 여는 데 드는 값이 대화의 길이와 무관하게, 처음에는 화면 몇 장을 채울 턴만 받는다. 나머지는 그린 뒤에 이어 받는다.
const FIRST_TURNS = 20;
const EARLIER_TURNS = 50;

/** 대화 스트림을 열어 상태로 접는다. 끊기면 마지막 `seq` 뒤부터 다시 연다. 참가자·제목은 대화가 바뀌었다는 알림마다 다시 읽는다. */
export function useSession(id: string): {
  state: SessionState; connection: Connection;
  /** 지난 사건을 끝까지 받았다 — 다시 붙는 동안에도 그대로다. */
  caughtUp: boolean;
  members: Member[]; title: string | undefined;
  /** 제목을 읽었거나 읽지 못했다 — 그 전에 「제목 없는 대화」라고 하면 있는 제목이 뒤늦게 선다. */
  titleKnown: boolean;
  setTitle: (title: string) => void;
  /** 서버가 이 말부터 아래를 물린 뒤 — 화면에서도 같은 자리를 접는다. */
  retract: (entryId: string) => void;
  /** 이 대화가 고른 모델과 생각 수준, 선 Universe — 읽기 전에는 null. 칩이 바꾸면 `reread` 로 다시 읽는다. */
  pin: Pin | null;
  reread: () => void;
  /** 기본 채팅이 맡길 때 적은 것 — 사람이 연 대화에는 null 이다. */
  brief: SessionBrief | null;
  /** 기본 채팅이 연 대화인가 — 읽기 전에는 undefined. */
  openedByDefaultChat: boolean | undefined;
  /** 기본 채팅 초기 상세 응답에 함께 온 서브 세션 목록 — 없거나 아직 읽기 전에는 undefined. */
  subSessions: SubSession[] | undefined;
} {
  const [state, setState] = useState<SessionState>(emptySession);
  const [members, setMembers] = useState<Member[]>(() => seen.get(id)?.members ?? []);
  const [title, setTitle] = useState<string | undefined>(() => seen.get(id)?.title);
  const [titleKnown, setTitleKnown] = useState(() => seen.has(id));
  const [pin, setPin] = useState<Pin | null>(() => seen.get(id)?.pin ?? null);
  const [opened, setOpened] = useState<{ by: boolean; brief: SessionBrief | null } | null>(() => seen.get(id)?.opened ?? null);
  const [subSessions, setSubSessions] = useState<SubSession[] | undefined>(undefined);
  const [reads, setReads] = useState(0);
  // null: 이 대화를 아직 읽지 않았다.
  const shownTitle = useRef<string | undefined | null>(null);
  const [connection, setConnection] = useState<Connection>('connecting');
  const [caughtUp, setCaughtUp] = useState(false);
  const lastSeq = useRef(0);

  useEffect(() => {
    setState(emptySession);
    setTitle(seen.get(id)?.title);
    setTitleKnown(seen.has(id));
    setSubSessions(undefined);
    shownTitle.current = null;
    setConnection('connecting');
    setCaughtUp(false);
    lastSeq.current = 0;
    const abort = new AbortController();
    let retry = RETRY_FIRST_MS;
    let stalled: ReturnType<typeof setTimeout> | undefined;

    (async () => {
      while (!abort.signal.aborted) {
        // 붙을 때마다 서버는 놓친 사건을 다시 내고 `session.updated` 하나로 끝을 알린다. 그때까지 모아 한 번에 그린다 — 하나씩 그리면
        // 긴 대화가 위에서부터 차례로 자라며 그때마다 전체를 다시 그린다.
        let replaying = true;
        let held: StreamEvent[] = [];
        let heardAt = 0;
        const settle = () => {
          clearTimeout(stalled);
          stalled = undefined;
          const batch = held;
          held = [];
          if (batch.length === 0) return;
          const now = Date.now();
          setState((prev) => batch.reduce((s, event) => applyEvent(s, event, now), prev));
          setConnection('open');
        };
        // 타이머 하나가 마지막 사건의 때를 본다 — 사건마다 새로 걸면 수천 사건의 재생에서 그 값이 받는 값만큼 든다.
        const watch = (ms: number) => {
          stalled = setTimeout(() => {
            const left = heardAt + REPLAY_STALL_MS - Date.now();
            if (left > 0) watch(left);
            else settle();
          }, ms);
        };
        try {
          await readStream(
            id,
            lastSeq.current,
            (event) => {
              retry = RETRY_FIRST_MS;
              lastSeq.current = Math.max(lastSeq.current, event.seq);
              if (!replaying) {
                setState((prev) => applyEvent(prev, event, Date.now()));
                return;
              }
              held.push(event);
              heardAt = Date.now();
              if (event.type === 'session.updated') {
                replaying = false;
                settle();
                setCaughtUp(true);
              } else if (stalled === undefined) {
                watch(REPLAY_STALL_MS);
              }
            },
            abort.signal,
            undefined,
            FIRST_TURNS,
          );
        } catch {
          // 끊김·오류는 아래에서 같은 길로 다시 연다.
        }
        if (abort.signal.aborted) return;
        // 재생 중에 끊겨도 받은 것은 그린다 — 다시 붙으면 그 뒤부터 온다.
        settle();
        setConnection('reconnecting');
        await retryAfter(retry, abort.signal);
        retry = Math.min(retry * 2, RETRY_MAX_MS);
      }
    })();

    return () => {
      clearTimeout(stalled);
      abort.abort();
    };
  }, [id]);

  // 남은 앞을 한 쪽씩 끝까지 — 찾기·인쇄와 위로 올리기가 대화 전체를 본다.
  const { earlier } = state;
  useEffect(() => {
    if (!caughtUp || earlier === undefined) return undefined;
    const abort = new AbortController();
    (async () => {
      for (let retry = RETRY_FIRST_MS; !abort.signal.aborted; retry = Math.min(retry * 2, RETRY_MAX_MS)) {
        try {
          const page = await earlierEvents(id, earlier, EARLIER_TURNS, abort.signal);
          if (!abort.signal.aborted) setState((prev) => (prev.earlier === earlier ? prependEarlier(prev, page.events, page.earlier, Date.now()) : prev));
          return;
        } catch {
          await retryAfter(retry, abort.signal);
        }
      }
    })();
    return () => abort.abort();
  }, [id, caughtUp, earlier]);

  useEffect(() => {
    let live = true;
    getSession(id).then(
      (detail) => {
        if (!live) return;
        setMembers(Array.isArray(detail.members) ? detail.members : []);
        setPin({ effort: detail.effort, model: detail.model, universeId: detail.universeId, orchestrator: detail.orchestrator });
        setOpened({ by: detail.parentSessionId !== undefined, brief: detail.brief ?? null });
        setSubSessions(Array.isArray(detail.subSessions) ? detail.subSessions : undefined);
        const read = detail.title ?? undefined;
        setTitle(read);
        setTitleKnown(true);
        // 첫 말로 제목이 지어졌거나 다른 참가자가 바꿨다 — 레일의 목록도 따라오게 한다.
        if (shownTitle.current !== null && shownTitle.current !== read) announceSessionsChanged();
        shownTitle.current = read;
      },
      () => { if (live) setTitleKnown(true); },
    );
    return () => {
      live = false;
    };
  }, [id, state.updates, reads]);

  useEffect(() => {
    if (pin !== null && titleKnown) seen.set(id, { title, pin, members, opened });
  }, [id, title, titleKnown, pin, members, opened]);

  const retract = (entryId: string) => setState((prev) => retractFrom(prev, entryId));

  // 연 대화의 상태가 바뀌면(돌기 시작했다, 끝났다, 묻는다) 레일의 그 줄도 따라오게 한다 — 목록 스트림이 없는 서버에서도.
  const phase = useRef(state.phase);
  useEffect(() => {
    if (phase.current === state.phase) return;
    phase.current = state.phase;
    announceSessionsChanged();
  }, [state.phase]);

  return { state, connection, caughtUp, members, title, titleKnown, setTitle, retract, pin, reread: () => setReads((n) => n + 1),
    brief: opened?.brief ?? null, openedByDefaultChat: opened?.by, subSessions };
}

/** `active` 인 동안 `periodMs` 마다 바뀌는 현재 시각 — 도는 도구의 경과를 올리는 데 쓴다. */
export function useNow(active: boolean, periodMs = 1000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!active) return;
    setNow(Date.now());
    const timer = setInterval(() => setNow(Date.now()), periodMs);
    return () => clearInterval(timer);
  }, [active, periodMs]);
  return now;
}
