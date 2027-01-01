import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { roomIdOf, roomPath } from '../messages/paths';
import { useWorksKept } from '../session/Work';
import { ApiError, deleteSession, listSessions, pinSession, SESSIONS_CHANGED } from '../session/api';
import { isUnread, withRead } from '../session/readMark';
import { sessionIdOf, sessionPath } from '../session/SessionList';
import type { SessionSummary, ToCheckRow } from '../session/types';
import { useDocumentVisible, useReadMark, useSessionListSignals } from '../session/useSessionList';
import { eventBus } from '../session/workspace/event-bus';
import { confirmDialog } from '../components/ConfirmDialog';
import { showAlert } from '../components/Toast';
import { t } from '../i18n';
import { canCall, notifyArrival, notifyCall } from '../personal/desktopNotify';
import { usePersonalPrefs } from '../personal/prefs';
import { inQuietHours } from '../personal/quietHours';
import { watchTabTitle } from '../personal/tabTitle';
import { PAGE, readDown, shortQuestion, type Listed } from './history';
import { setSessionNews } from './home';
import { navigate } from './router';
import { useCalls } from './useCalls';
import { peopleRows, useToCheck, type ToCheckList } from './useToCheck';

type Read = 'reset' | 'refresh' | 'more';
type Settle = (items: SessionSummary[]) => SessionSummary[];

/** 서버에서 쪽으로 읽는 목록 하나 — `term` 이 null 이면 읽지 않는다. `version` 이 바뀌면 읽어 둔 데까지 다시 읽는다. */
function useListed<V>(term: string | null, version: V, settle: Settle) {
  const [list, setList] = useState<Listed | null>(null);
  const [failed, setFailed] = useState(false);
  const [loadingMore, setLoadingMore] = useState(false);
  /** 지금 `list` 를 읽을 때의 `version` — 다시 읽는 사이의 옛 목록이 새 물음의 답으로 읽히지 않게 한다. */
  const [answers, setAnswers] = useState<V | undefined>(undefined);
  const seq = useRef(0);
  const busyMore = useRef(false);
  const loadedTerm = useRef<string | null>(null);
  // 최근 순서로 읽어 내려간 줄 수. 첫 쪽에 덤으로 실린 고정 줄은 세지 않는다 — 세면 다시 읽을 때마다 깊어진다.
  const depth = useRef(PAGE);

  const read = useCallback((kind: Read, forTerm: string, cursor?: string) => {
    const n = ++seq.current;
    if (kind === 'reset') {
      setList(null);
      setFailed(false);
      depth.current = PAGE;
    }
    busyMore.current = kind === 'more';
    setLoadingMore(kind === 'more');
    const ask = (limit: number, from?: string) => listSessions({ limit, search: forTerm || undefined, cursor: from });
    (kind === 'more' ? ask(PAGE, cursor) : readDown(depth.current, ask)).then(
      (got) => {
        if (n !== seq.current) return;
        const page = { ...got, items: settle(got.items) };
        if (kind === 'more') depth.current += PAGE;
        setFailed(false);
        if (kind !== 'more') setAnswers(() => version);
        setList((prev) => {
          if (kind !== 'more') return page;
          const have = new Set((prev?.items ?? []).map((c) => c.id));
          return { items: [...(prev?.items ?? []), ...page.items.filter((c) => !have.has(c.id))], next: page.next };
        });
      },
      () => {
        if (n !== seq.current) return;
        if (kind !== 'reset') return;
        setFailed(true);
        setList({ items: [] });
      },
    ).finally(() => {
      if (n !== seq.current) return;
      busyMore.current = false;
      setLoadingMore(false);
    });
  }, [settle, version]);

  useEffect(() => {
    if (term === null) {
      seq.current++;
      loadedTerm.current = null;
      setList(null);
      return;
    }
    const same = loadedTerm.current === term;
    loadedTerm.current = term;
    read(same ? 'refresh' : 'reset', term);
    // `read` 는 `version` 과 함께 바뀐다.
  }, [term, version]);
  useEffect(() => () => { seq.current++; }, []);

  return {
    list, failed, loadingMore, answers,
    more: () => { if (term !== null && list?.next && !busyMore.current) read('more', term, list.next); },
    retry: () => { if (term !== null) read('reset', term); },
    put: (change: (items: SessionSummary[]) => SessionSummary[]) => setList((prev) => (prev === null ? prev : { ...prev, items: change(prev.items) })),
  };
}

/** 작업창이 그리는 것 — 기본 채팅은 빠져 있고, 고정한 것이 먼저다. */
export interface WorkList {
  /** null: 읽는 중. */
  rows: SessionSummary[] | null;
  failed: boolean;
  hasMore: boolean;
  loadingMore: boolean;
  /** 지금 목록을 거른 검색어 — 빈 글이면 거르지 않은 목록이다. */
  term: string;
  setTerm: (term: string) => void;
  more: () => void;
  retry: () => void;
  refresh: () => void;
  togglePin: (row: SessionSummary) => void;
  remove: (row: SessionSummary) => void;
  /** 사이드바의 확인할 메시지. */
  toCheck: ToCheckList;
}

/** 사람이 부르는 그 줄의 이름. */
export function toCheckName(row: ToCheckRow): string {
  if (row.defaultChat === true) return t('shell.defaultChat');
  if (row.room !== undefined) return row.room.name;
  return (row.title ?? '').trim() || t('session.untitled');
}

/** 그 줄이 여는 곳. */
export function toCheckPath(row: ToCheckRow): string {
  return row.room !== undefined ? roomPath(row.sessionId) : sessionPath(row.sessionId);
}

// 다른 탭·창에 가 있는 사람에게 도착을 탭 제목으로 — 문서에 하나.
let tabTitle: ReturnType<typeof watchTabTitle> | null = null;
function arrivedTabTitle(): ReturnType<typeof watchTabTitle> {
  tabTitle ??= watchTabTitle({ window, document, t: (kind, title) => t(`personal.tabTitle.${kind}`, { title }) });
  return tabTitle;
}

/** 확인할 것이 왔다 — 보고 있는 세션의 것이 아니면 토스트로도 띄우고, 누르면 그 세션이 열린다. 보고 있는 세션의 카드는 기본 채팅에도 서지만 이미 앞에 있다. */
function tellToCheck(rows: ToCheckRow[], now: ToCheckRow[], openId: string | null): void {
  for (const row of rows) {
    if (row.sessionId === openId || (row.from !== undefined && row.from === openId)) continue;
    const said = row.why === 'waiting' ? 'shell.toCheck.waiting' : row.why === 'trigger' ? 'shell.toCheck.trigger' : row.tagged === true ? 'shell.toCheck.tagged' : 'shell.toCheck.words';
    showAlert(t(said, { name: toCheckName(row) }), 'info', undefined, { href: toCheckPath(row) });
  }
  arrivedTabTitle().arrived(rows.some((row) => row.why === 'waiting') ? 'waiting' : 'message');
  const chat = rows.find((row) => row.defaultChat === true && row.why === 'waiting');
  if (chat !== undefined) notifyArrival(t('personal.notify.waiting'), toCheckPath(chat));
  else notifyArrival(t('personal.notify.toCheck', { n: peopleRows(now, now.find((row) => row.defaultChat === true)).length }));
}

/** 고정한 것이 먼저, 나머지는 최근에 움직인 순서. */
export function workRows(items: SessionSummary[]): SessionSummary[] {
  return items.filter((c) => c.defaultChat !== true)
    .sort((a, b) => Number(b.pinned === true) - Number(a.pinned === true) || b.updatedAt - a.updatedAt);
}

/**
 * 내 AI 세션의 목록 — 틀이 하나만 두고 작업창이 닫혀 있어도 읽는다: 기본 채팅이 어느 대화인지와 안 읽은 답의 점이 여기서 나오고
 * (`setSessionNews`), 확인할 메시지도 같은 신호로 함께 읽는다. 한 쪽에 20개, 검색은 서버가 제목과 맡긴 일에서 찾는다. 화면을 옮기거나 목록이 바뀌었다는 알림이 오면 읽어 둔
 * 데까지 다시 읽는다.
 */
export function useSessions(path: string): WorkList {
  const [term, setTerm] = useState('');
  const [changes, setChanges] = useState(0);
  const on = usePersonalPrefs().defaultChat;
  const visible = useDocumentVisible();
  // 응답이 오기 전에 이 화면이 바꾼 것 — 그 사이 다시 읽은 목록이 되돌리지 않게 얹는다.
  const marks = useRef(new Map<string, number>());
  const pinning = useRef(new Map<string, boolean>());
  const settle = useCallback<Settle>((items) => items.map((row) => {
    const mark = marks.current.get(row.id);
    const read = mark === undefined ? row : withRead(row, mark);
    const pinned = pinning.current.get(row.id);
    return pinned === undefined || read.pinned === pinned ? read : { ...read, pinned };
  }), []);

  const version = useMemo(() => ({ path, on, changes }), [path, on, changes]);
  const all = useListed('', version, settle);
  const found = useListed(term === '' ? null : term, version, settle);
  const shown = term === '' ? all : found;
  const putAll = (change: (items: SessionSummary[]) => SessionSummary[]) => {
    all.put(change);
    found.put(change);
  };
  const putRow = (id: string, change: (row: SessionSummary) => SessionSummary) =>
    putAll((items) => items.map((row) => (row.id === id ? change(row) : row)));
  const applyRead = (id: string, readAt: number) => {
    marks.current.set(id, Math.max(marks.current.get(id) ?? 0, readAt));
    putRow(id, (row) => withRead(row, readAt));
    toCheck.read(id, readAt);
  };
  const refresh = useCallback(() => setChanges((n) => n + 1), []);

  useEffect(() => {
    window.addEventListener(SESSIONS_CHANGED, refresh);
    return () => window.removeEventListener(SESSIONS_CHANGED, refresh);
  }, [refresh]);
  useSessionListSignals(refresh, applyRead, visible);

  const items = all.list?.items ?? [];
  const openId = sessionIdOf(path) ?? null;
  // 방의 읽음은 방 화면이 올린다 — 여기서는 보고 있는 곳이 어디인지만 안다.
  const here = openId ?? roomIdOf(path);
  const toCheck = useToCheck(version, visible ? here : null, (rows, now) => {
    // 울리지 않는 시간에도 사람이 방에서 한 말은 전한다 — 시스템의 카드·답·실패만 조용하다.
    const told = inQuietHours() ? rows.filter((row) => row.room !== undefined && row.why !== 'waiting') : rows;
    if (told.length > 0) tellToCheck(told, now, here);
  });
  useCalls(version, {
    reach: (id) => {
      const front = visible && document.hasFocus();
      if (front) return id === here ? 'watching' : 'here';
      return canCall() ? 'notify' : 'none';
    },
    ring: ({ id, sessionId }, reach) => {
      if (reach === 'notify') {
        notifyCall(id, t('personal.notify.call'), sessionPath(sessionId));
        return;
      }
      const row = items.find((c) => c.id === sessionId);
      const name = row?.defaultChat === true ? t('shell.defaultChat') : (row?.title ?? '').trim() || t('session.untitled');
      showAlert(t('shell.call', { name }), 'info', undefined, { href: sessionPath(sessionId) });
    },
    mark: () => arrivedTabTitle().arrived('message'),
  });
  const openRow = openId === null ? undefined : items.find((row) => row.id === openId) ?? found.list?.items.find((row) => row.id === openId);
  useReadMark(openId, openRow, toCheck.liveOf(openId)?.at, visible, (id, at) => {
    if (at !== undefined) applyRead(id, at);
    else putRow(id, (row) => (row.unread ? { ...row, unread: false } : row));
  });

  // 내 턴의 답은 확인할 메시지에 서지 않는다 — 딴 데 가 있는 사람에게 왔다는 것만 전한다. 켬에서 기본 채팅이 연 세션의 답은 기본 채팅이 전한다.
  // 에이전트가 도구로 한 말은 여기서 울리지 않는다 — 울릴지는 부름(useCalls)만 정한다. 켬에서 트리거가 연 턴의 답도 울리지 않는다: 전할
  // 것이 있으면 그 에이전트가 부른다.
  const answered = useRef<number | null>(null);
  useEffect(() => {
    if (all.list === null || all.failed) return;
    const before = answered.current;
    answered.current = Math.max(before ?? 0, ...all.list.items.map((row) => row.answeredAt ?? 0));
    if (before === null || inQuietHours()) return;
    if (!all.list.items.some((row) => (row.answeredAt ?? 0) > before && row.answeredAt !== row.saidAt && isUnread(row)
      && !(on && (row.parentSessionId || row.answeredAt === row.triggerAnsweredAt)))) return;
    arrivedTabTitle().arrived('answer');
    notifyArrival(t('personal.notify.answer'));
  }, [all.list, all.failed, on]);

  const chat = items.find((row) => row.defaultChat === true);
  // 스위치를 막 켠 동안의 목록에는 기본 채팅이 없다 — 그 뒤에 읽은 목록이 올 때까지는 모르는 것이다.
  const defaultChatId = chat?.id ?? (all.list !== null && (all.answers?.on === on || all.failed) ? null : undefined);
  useWorksKept(chat !== undefined && chat.id !== openId ? chat.id : null, items);
  const elsewhere = (row: SessionSummary) => isUnread(row) && !(row.id === openId && visible);
  const defaultChatUnread = chat !== undefined && elsewhere(chat);
  // 켬에서는 기본 채팅이 다른 세션을 돌보고 사람을 부를 일도 거기 선다 — 안 읽은 답은 작업창을 열었을 때 그 줄에만 보인다.
  const workUnread = !on && items.some((row) => row.defaultChat !== true && elsewhere(row));
  useEffect(() => {
    setSessionNews({ defaultChatId, defaultChatUnread, workUnread });
  }, [defaultChatId, defaultChatUnread, workUnread]);

  async function pin(c: SessionSummary) {
    const pinned = !c.pinned;
    pinning.current.set(c.id, pinned);
    putRow(c.id, (row) => ({ ...row, pinned }));
    try {
      const now = await pinSession(c.id, pinned);
      pinning.current.delete(c.id);
      putRow(c.id, (row) => ({ ...row, pinned: now }));
    } catch (e) {
      pinning.current.delete(c.id);
      putRow(c.id, (row) => ({ ...row, pinned: !pinned }));
      showAlert(e instanceof ApiError && e.said ? e.said : t(pinned ? 'work.pinFailed' : 'work.unpinFailed'), 'error');
    }
  }

  async function remove(c: SessionSummary) {
    const named = shortQuestion(c.title);
    const ok = await confirmDialog(named ? t('work.deleteConfirmNamed', { name: named }) : t('work.deleteConfirm'), {
      title: t('work.deleteTitle'),
      confirmLabel: t('part.delete'),
      danger: true,
    });
    if (!ok) return;
    try {
      await deleteSession(c.id);
    } catch (e) {
      showAlert(e instanceof ApiError && e.said ? e.said : t('work.deleteFailed'), 'error');
      return;
    }
    putAll((rows) => rows.filter((x) => x.id !== c.id));
    eventBus.emit('chat:conversation-deleted', { sessionId: c.id });
    if (sessionIdOf(window.location.pathname) === c.id) navigate('/', true);
    showAlert(t('work.deleted'), 'success');
  }

  return {
    rows: shown.list === null ? null : workRows(shown.list.items),
    failed: shown.failed,
    hasMore: shown.list?.next !== undefined,
    loadingMore: shown.loadingMore,
    term, setTerm,
    more: shown.more,
    retry: shown.retry,
    refresh,
    togglePin: (row) => void pin(row),
    remove: (row) => void remove(row),
    toCheck: { rows: toCheck.rows, count: toCheck.count, chatWaiting: toCheck.chatWaiting },
  };
}
