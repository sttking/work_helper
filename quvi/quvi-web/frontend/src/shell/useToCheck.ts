import { useCallback, useEffect, useRef, useState } from 'react';
import { listToCheck } from '../session/api';
import type { ToCheckRow } from '../session/types';

/** 사이드바가 그리는 확인할 메시지. */
export interface ToCheckList {
  /** null: 아직 읽지 못했다. */
  rows: ToCheckRow[] | null;
  /** 아직 볼 것이 남은 줄의 수 — 보고 있어서 자리만 지키는 줄은 세지 않는다. */
  count: number;
  /** 기본 채팅에 내 답이나 승인을 기다리는 카드가 있다 — 줄이 아니라 기본 채팅의 자리에 표시한다. */
  chatWaiting: boolean;
}

interface Held {
  /** 지금 보고 있는 세션. */
  at: string | null;
  /** 보게 된 순간 그려져 있던 그 세션의 줄. */
  row?: ToCheckRow;
}

const newestFirst = (a: ToCheckRow, b: ToCheckRow) => b.at - a.at || (a.sessionId < b.sessionId ? -1 : 1);

/**
 * 지금 그릴 줄 — 보고 있는 세션의 줄은 그것을 보게 된 순간 그려져 있었으면 그 자리를 지키고, 아니었으면 떠날 때까지 서지 않는다.
 */
export function shownRows(live: ToCheckRow[], held: Held): ToCheckRow[] {
  const rows = live.filter((row) => row.sessionId !== held.at);
  if (held.row !== undefined) {
    const now = live.find((row) => row.sessionId === held.at);
    // 서버가 이미 뺀 줄은 더 기다리는 것이 아니다.
    // 보고 있는 동안 온 말은 오는 대로 읽힌다 — 읽지 않은 수도 태그 표시도 달지 않는다.
    const room = held.row.room && { ...held.row.room, unread: undefined };
    rows.push({ ...held.row, title: now?.title ?? held.row.title, why: now?.why ?? 'words', room, tagged: undefined });
  }
  return rows.sort(newestFirst);
}

/** 확인할 메시지에 그릴 줄 — 기본 채팅의 카드는 기본 채팅의 자리가 말한다. `chat` 은 서버가 지금 둔 기본 채팅의 줄이다. */
export function peopleRows(rows: ToCheckRow[], chat: ToCheckRow | undefined): ToCheckRow[] {
  return rows.filter((row) => row.defaultChat !== true || (chat !== undefined && chat.why !== 'waiting'));
}

/** 사람에게 전할 줄 — 앞의 읽기에 없던 세션이거나, 있던 세션이 이제 답·승인을 기다리거나 나를 태그했다. 기본 채팅에는 여러 일의 카드가 서므로 하나 더 와도 전한다. */
export function arrivedRows(before: ToCheckRow[], after: ToCheckRow[]): ToCheckRow[] {
  const had = new Map(before.map((row) => [row.sessionId, row]));
  return after.filter((row) => {
    const old = had.get(row.sessionId);
    return old === undefined || (row.tagged === true && old.tagged !== true) || (row.why === 'waiting' && (old.why !== 'waiting' || (row.defaultChat === true && row.at > old.at)));
  });
}

/**
 * 확인할 메시지 — `version` 이 바뀔 때마다 서버에서 통째로 다시 읽는다. 무엇이 들어오고 빠지는지는 서버가 정한다.
 *
 * @param here      사람이 지금 보고 있는 세션(열려 있고 탭이 보인다). 없으면 null
 * @param onArrived 첫 읽기 뒤에 새로 들어온 줄들. `now` 는 그 뒤의 모든 줄이다
 */
export function useToCheck(version: unknown, here: string | null, onArrived: (rows: ToCheckRow[], now: ToCheckRow[]) => void): ToCheckList & {
  /** 이 세션에 서버가 지금 둔 줄 — 그려지지 않는 줄도 있다. 기본 채팅에 선 이 세션의 카드도 이 세션을 보면 본 것이다. */
  liveOf: (sessionId: string | null) => ToCheckRow | undefined;
  /** 읽음 표시가 `readAt` 까지 올랐다 — 답을 기다리는 줄은 읽어도 빠지지 않는다. */
  read: (sessionId: string, readAt: number) => void;
} {
  const [live, setLive] = useState<ToCheckRow[] | null>(null);
  const [held, setHeld] = useState<Held>({ at: null });
  const seq = useRef(0);
  const last = useRef<ToCheckRow[] | null>(null);
  // 서버의 응답보다 먼저 이 화면이 읽은 것 — 그 사이 다시 읽은 목록이 되돌리지 않게 한다.
  const marks = useRef(new Map<string, number>());
  const arrived = useRef(onArrived);
  arrived.current = onArrived;

  const unread = useCallback((rows: ToCheckRow[]) =>
    rows.filter((row) => row.why === 'waiting' || row.at > (marks.current.get(row.sessionId) ?? -1)), []);

  useEffect(() => {
    const n = ++seq.current;
    listToCheck().then(
      (got) => {
        // 늦게 온 답이 더 새 답을 덮지 않는다.
        if (n !== seq.current) return;
        const next = unread(got);
        const before = last.current;
        last.current = next;
        setLive(next);
        if (before === null) return;
        const news = arrivedRows(before, next);
        if (news.length > 0) arrived.current(news, next);
      },
      () => undefined,
    );
  }, [version, unread]);
  useEffect(() => () => { seq.current++; }, []);

  const read = useCallback((sessionId: string, readAt: number) => {
    marks.current.set(sessionId, Math.max(marks.current.get(sessionId) ?? 0, readAt));
    if (last.current === null) return;
    last.current = unread(last.current);
    setLive(last.current);
  }, [unread]);

  let now = held;
  if (held.at !== here) {
    now = { at: here, row: here === null || live === null ? undefined : shownRows(live, held).find((row) => row.sessionId === here) };
    setHeld(now);
  }

  const chatRow = live?.find((row) => row.defaultChat === true);
  const rows = live === null ? null : peopleRows(shownRows(live, now), chatRow);
  const left = new Set((live ?? []).map((row) => row.sessionId));
  return {
    rows,
    count: (rows ?? []).filter((row) => left.has(row.sessionId)).length,
    chatWaiting: chatRow?.why === 'waiting',
    liveOf: (sessionId) => live?.find((row) => row.sessionId === sessionId)
      ?? live?.find((row) => sessionId !== null && row.from === sessionId),
    read,
  };
}
