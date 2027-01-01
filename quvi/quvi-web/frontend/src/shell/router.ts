import { useSyncExternalStore } from 'react';
import { confirmDialog } from '../components/ConfirmDialog';
import { heldOnLeaving, lossOnLeaving } from '../desktop/unsent';
import { t } from '../i18n';
import { isMessagesPath } from '../messages/paths';

const listeners = new Set<() => void>();
const notify = () => listeners.forEach((l) => l());

/** 셸 안에서 바꿔 끼우는 화면의 주소 — 대화(`/`·`/new`·`/session/<id>`)·메시지(`/messages`·`/messages/new`·`/messages/<방>`)·앱(`/app/<id>`)·둘러보기(`/apps`·`/apps/market`)·사용자 관리(`/users`)·설정(`/settings`)·서버(`/servers`)·Audit Log(`/audit-log`)·Memory·Skill(`/custom-context`)·데스크톱 앱 내려받기(`/native`)·MCP client 가 링크로 여는 비밀 카드(`/quvi-bot/secret-card`)·열린 Question 의 답하기(`/admin/inbox/answer`)와 Issue 한 건(`/admin/inbox/<id>`). 그 밖은 서버가 답한다. */
export function isScreenPath(pathname: string): boolean {
  return pathname === '/' || pathname === '/new' || pathname === '/settings' || pathname === '/servers' || pathname === '/native' || isMessagesPath(pathname) || /^\/apps(\/market)?\/?$/.test(pathname) || /^\/(session|app)\/[^/]+\/?$/.test(pathname)
    || /^\/audit-log(\/|$)/.test(pathname) || pathname === '/quvi-bot/secret-card' || /^\/admin\/inbox\/(answer|\d+)\/?$/.test(pathname);
}

/**
 * 옛 주소(`/c`·`/c/<id>`·`/a/<id>`, web_quvi 의 `/chat`·`/chat/<id>`)가 옮겨 간 곳 — 이미 나간 알림 링크·북마크와 이 문서의 history 에 남은 줄이 산다. 문서를 새로 여는
 * 길은 서버가 넘기고(`ShellRouteController`), 이 문서 안의 뒤로·앞으로는 화면이 주소를 바꿔 넘긴다. 옛 주소가 아니면 null.
 */
export function movedPath(pathname: string): string | null {
  if (/^\/(c|chat)\/?$/.test(pathname)) return '/';
  const match = /^\/(c|chat|a)\/([^/]+)\/?$/.exec(pathname);
  if (!match) return null;
  return `/${match[1] === 'a' ? 'app' : 'session'}/${match[2]}`;
}

/**
 * 지금 화면이 떠나기 전에 물을 것 — 대화의 결과 패널이 그 대화에서 사라질 고친 SQL 을 들고 있을 때(CW-I19). `needsConfirm` 은 묻지
 * 않고 곧바로 판정해야 한다 — 물을 것이 없는 이동은 그대로 같은 틱에 일어난다.
 */
export interface LeaveGuard {
  needsConfirm(to: string): boolean;
  confirm(): Promise<boolean>;
}

let leaveGuard: LeaveGuard | null = null;

export function setLeaveGuard(guard: LeaveGuard | null): void {
  leaveGuard = guard;
}

let agreed = false;

/** Runs `move` without asking about what the screen holds: the person has agreed already, or it goes along. {@link LeaveGuard} still asks. */
export function withoutAsking(move: () => void): void {
  const before = agreed;
  agreed = true;
  try {
    move();
  } finally {
    agreed = before;
  }
}

/** For whatever takes away what the screen holds unsaved, a move within the screen too: runs at once when there is nothing, else asks first. False when it asked. */
export function leaveHeld(move: () => void): boolean {
  if (agreed || !heldOnLeaving()) {
    move();
    return true;
  }
  void confirmDialog(lossOnLeaving(t('screen.leave.body')), {
    title: t('inbox.leave.title'), confirmLabel: t('inbox.leave.discard'), cancelLabel: t('inbox.leave.stay'), danger: true,
  }).then((ok) => { if (ok) withoutAsking(move); });
  return false;
}

/**
 * 화면만 바꾼다 — 틀(레일·스트림)은 그대로다. `state` 는 옮겨 간 history 줄에 남는다. 옮기기 전에 사람에게 물었으면 false.
 * `replace` 는 하던 일이 끝나 화면이 스스로 넘어가는 것이라, 화면이 들고 있다고 밝힌 것(`useHoldsUnsent`)을 묻지 않는다.
 */
export function navigate(path: string, replace = false, state: object | null = null): boolean {
  if (`${window.location.pathname}${window.location.search}` === path) return true;
  const to = path.split('?')[0];
  const move = () => go(path, replace, state);
  return replace ? guarded(to, move) : leave(to, move);
}

/** How many screens this page has put before the one that stands. It rides in the history entry, so that a reload and the browser's own buttons keep it. */
const screensBefore = (): number => {
  const before = (window.history.state as { before?: unknown } | null)?.before;
  return typeof before === 'number' ? before : 0;
};

/** Whether the entry before is a screen of the product: beyond the first lies whatever the tab held, and the page ends there. */
export const canGoBack = (): boolean => screensBefore() > 0;

/** The screen before, as the browser's own button goes there, but asked about first like any other move. False as in {@link navigate}. */
export function goBack(): boolean {
  // Which screen that is the browser does not tell, so it counts as another one.
  return leave('', () => window.history.back());
}

/** How many screens stand before the last one this tab went to: those beyond the one that stands lie ahead of it. Kept with the tab, as its history is. */
const AHEAD_KEY = 'quvi.lastScreen';
const lastScreen = (): number => {
  try {
    return Number(window.sessionStorage.getItem(AHEAD_KEY)) || 0;
  } catch {
    return 0;
  }
};

/** Whether the entry ahead is a screen of the product. The browser knows when another site took its place meanwhile, where it tells so. */
export const canGoForward = (): boolean => screensBefore() < lastScreen()
  && (window as { navigation?: { canGoForward: boolean } }).navigation?.canGoForward !== false;

/** The screen a step back came from, as {@link goBack}. */
export function goForward(): boolean {
  return leave('', () => window.history.forward());
}

function leave(to: string, move: () => void): boolean {
  // The same screen under another query stands on, with what it holds.
  if (to === window.location.pathname) return guarded(to, move);
  let went = true;
  return leaveHeld(() => { went = guarded(to, move); }) && went;
}

function guarded(to: string, move: () => void): boolean {
  const guard = leaveGuard;
  if (guard && guard.needsConfirm(to)) {
    // 거절하면 지금 화면이 그대로 선다.
    void guard.confirm().then((ok) => { if (ok) move(); });
    return false;
  }
  move();
  return true;
}

/** Changes the query of the screen that stands, adding no step to back; the fragment stays. */
export function swapSearch(search: string): void {
  if (window.location.search === search) return;
  window.history.replaceState(window.history.state, '', `${window.location.pathname}${search}${window.location.hash}`);
  notify();
}

function go(path: string, replace: boolean, state: object | null): void {
  const before = screensBefore() + (replace ? 0 : 1);
  const entry = before > 0 ? { ...state, before } : state;
  if (replace) window.history.replaceState(entry, '', path);
  else {
    window.history.pushState(entry, '', path);
    try {
      window.sessionStorage.setItem(AHEAD_KEY, String(before));
    } catch {
      // Without a store nothing is known to lie ahead.
    }
  }
  notify();
}

/** Told of every move and every change of this screen's own address. */
export function subscribe(listener: () => void): () => void {
  listeners.add(listener);
  if (listeners.size === 1) window.addEventListener('popstate', notify);
  return () => {
    listeners.delete(listener);
    if (listeners.size === 0) window.removeEventListener('popstate', notify);
  };
}

export function usePath(): string {
  return useSyncExternalStore(subscribe, () => window.location.pathname);
}

/**
 * 같은 origin 의 화면 링크를 누르면 화면만 바꾼다. 보조 키·가운데 클릭·target 이 있는 링크와 화면이 아닌 주소는 브라우저가
 * 그대로 연다.
 */
export function swapOnLinkClick(e: MouseEvent): void {
  if (e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return;
  const anchor = (e.target as Element | null)?.closest?.('a[href]') as HTMLAnchorElement | null;
  if (!anchor || anchor.target || anchor.hasAttribute('download')) return;
  const url = new URL(anchor.href, window.location.href);
  if (url.origin !== window.location.origin || !isScreenPath(url.pathname)) return;
  e.preventDefault();
  navigate(`${url.pathname}${url.search}`);
}
