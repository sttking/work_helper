import { useSyncExternalStore } from 'react';
import { getPersonalPrefs, usePersonalPrefs } from '../personal/prefs';

/**
 * 틀이 읽은 내 대화 목록에서 다른 화면이 쓰는 것 — 기본 채팅이 어느 대화인지와 안 읽은 답의 점. 목록을 읽는 것은 틀 하나다
 * (`useSessions`).
 */
export interface SessionNews {
  /** undefined: 아직 모른다. null: 읽었는데 기본 채팅이 없다. */
  defaultChatId: string | null | undefined;
  /** 보고 있지 않은 기본 채팅에 새 답이 있다. */
  defaultChatUnread: boolean;
  /** 보고 있지 않은 세션에 새 답이 있다 — 작업창 단추의 점. 기본 채팅이 켬이면 언제나 false. */
  workUnread: boolean;
}

const NOTHING: SessionNews = { defaultChatId: undefined, defaultChatUnread: false, workUnread: false };
let news: SessionNews = NOTHING;
const listeners = new Set<() => void>();

export function setSessionNews(next: SessionNews): void {
  if (next.defaultChatId === news.defaultChatId && next.defaultChatUnread === news.defaultChatUnread && next.workUnread === news.workUnread) return;
  news = next;
  listeners.forEach((l) => l());
}

export function resetSessionNews(): void {
  setSessionNews(NOTHING);
}

export function useSessionNews(): SessionNews {
  return useSyncExternalStore((l) => {
    listeners.add(l);
    return () => listeners.delete(l);
  }, () => news);
}

/** `/` 가 여는 것 — 켬이면 기본 채팅, 끔이면 새 대화. 설정이나 목록을 아직 못 읽었으면 `pending`. */
export type Home = { kind: 'pending' } | { kind: 'new' } | { kind: 'chat'; id: string };

const PENDING: Home = { kind: 'pending' };
const NEW: Home = { kind: 'new' };

export function homeOf(read: boolean, on: boolean, defaultChatId: string | null | undefined): Home {
  if (!read) return PENDING;
  if (!on || defaultChatId === null) return NEW;
  return defaultChatId === undefined ? PENDING : { kind: 'chat', id: defaultChatId };
}

export function useHome(): Home {
  const prefs = usePersonalPrefs();
  return homeOf(prefs.read, prefs.defaultChat, useSessionNews().defaultChatId);
}

export function currentHome(): Home {
  const prefs = getPersonalPrefs();
  return homeOf(prefs.read, prefs.defaultChat, news.defaultChatId);
}
