import { useCallback, useEffect, useLayoutEffect, useRef, useState, type CSSProperties, type PointerEvent, type KeyboardEvent, type ReactNode } from 'react';
import type { RailApp, RecentAppCount } from '../apps';
import { t } from '../i18n';
import { logout } from '../auth/api';
import { forgetToken, goToSignIn } from '../auth/token';
import { DESKTOP_PATH, appOffered, desktopShell, useAppUpdate, versions as desktopVersions } from '../desktop/api';
import { appAddress, arrivesForApp, canOpenInApp, openApp } from '../desktop/openInApp';
import { OpenInAppDialog } from '../desktop/OpenInAppDialog';
import { useDictateElsewhere } from '../desktop/dictateElsewhere';
import { giveUpHeld } from '../desktop/unsent';
import { SERVERS_PATH } from '../servers/api';
import { productName, useBranding } from '../branding';
import { pickTheme, useFramePart } from '../screen/frame';
import { useTheme } from '../theme';
import { cx } from '../components/cx';
import { Icon } from '../components/Icon';
import { Logo } from '../components/Logo';
import { NEW_CONVERSATION_PATH, sessionIdOf, sessionPath } from '../session/SessionList';
import { isMessagesPath, MESSAGES_PATH } from '../messages/paths';
import { RoomFace } from '../messages/RoomFace';
import { setAppBadge } from '../personal/appBadge';
import { SessionGuard } from '../personal/SessionGuard';
import { sessionClock } from '../personal/sessionClock';
import { SEARCH_WORK, useShellShortcuts } from '../session/chat/shortcuts';
import { askForNewApp } from '../session/chat/newApp';
import { isExplorePath, MY_APPS_PATH } from '../apps/paths';
import { foldRail } from './fold';
import { currentHome, useHome, useSessionNews } from './home';
import { leaveHeld, navigate, swapOnLinkClick } from './router';
import { Viewer } from '../session/chat/personTags';
import { toCheckName, toCheckPath, useSessions } from './useSessions';
import { PHONE, searchWork, useWorkPane } from './workPane';
import { WorkPaneSlot } from './WorkPaneView';
import { MySettings } from './MySettings';
import { RailApps } from './RailApps';
import { Waits } from './waits';
import { useUpdating } from './updating';
import { useKeptRows } from './useKeptRows';
import { AnnouncementBanner } from '../components/AnnouncementBanner';
import { ShellAnnouncement } from '../announcement/ShellAnnouncement';
import './shell.css';

// web_quvi global-sidebar.js 와 같은 열쇠·범위. 옛 열쇠(quvi.rail.folded)는 새 열쇠가 없을 때만 읽는다.
const COLLAPSE_KEY = 'gnbCollapsed';
const OLD_COLLAPSE_KEY = 'quvi.rail.folded';
const WIDTH_KEY = 'gnbWidth';
const WIDTH_MIN = 224;
const WIDTH_MAX = 448;

interface Props {
  path: string;
  title: string;
  /** What stands on the rail (QAP-C7) — the server's choice, not every app the person can open. */
  apps: RailApp[];
  /** `apps` is not all of them: the server could not read the rest, and it is being asked again. */
  appsUnread?: boolean;
  /** How many recent apps the person wants on it. */
  recentApps?: number;
  onOrderApps?: (appIds: string[]) => void;
  onRecentApps?: (count: RecentAppCount) => void;
  /** The Audit Log row — App decides from the agent's answer. */
  auditLogVisible?: boolean;
  /** 서버 (`/servers`) — the desktop app's work space and the managers' place. */
  serversVisible?: boolean;
  /** Agent settings stands only for a person who may change something on it. */
  settingsVisible?: boolean;
  /** 메시지 — 그 사람의 Group 이 끄지 않았으면 선다. */
  messagesVisible?: boolean;
  /** 아래 줄에 서는 계정 아이디 — 모르면 그 자리는 비어 있다. */
  userId?: string;
  children: ReactNode;
}

function isPhone(): boolean {
  return typeof window.matchMedia === 'function' && window.matchMedia(PHONE).matches;
}

// 사이트 데이터가 막힌 브라우저에서는 localStorage 가 던진다 — 잃는 것은 기억뿐이어야 한다.
function rememberedCollapsed(): boolean {
  try {
    const saved = window.localStorage.getItem(COLLAPSE_KEY);
    return saved !== null ? saved === '1' : window.localStorage.getItem(OLD_COLLAPSE_KEY) === '1';
  } catch {
    return false;
  }
}

function rememberCollapsed(collapsed: boolean): void {
  try {
    window.localStorage.setItem(COLLAPSE_KEY, collapsed ? '1' : '0');
  } catch {
    // 저장할 수 없는 브라우저는 이 문서 동안만 접힌다.
  }
}

function rememberedWidth(): number | null {
  try {
    const w = parseInt(window.localStorage.getItem(WIDTH_KEY) ?? '', 10);
    return w >= WIDTH_MIN && w <= WIDTH_MAX ? w : null;
  } catch {
    return null;
  }
}

const clampWidth = (px: number) => Math.min(WIDTH_MAX, Math.max(WIDTH_MIN, Math.round(px)));

// web_quvi session-timeout.js QuviSignOut 과 같은 값.
const SIGN_OUT_RETRY_MS = 1000;
const SIGN_OUT_RETRY_MAX_MS = 30_000;
const SIGN_OUT_WAIT_MS = 10_000;

// logout 이 서버에 닿지 못하면(연결 끊김, 앞단의 502·503·504) 로그인 세션이 산 채로 남아 다음 사람이 뒤로가기로 그 계정에 들어온다 —
// 닿을 때까지 다시 보낸다. 서버가 받은 답은 무엇이든 다시 보내지 않는다: 받고도 끊지 못한 요청을 되풀이하면 그 요청이 세션을 살린다.
function endSignIn(): Promise<void> {
  return new Promise((resolve) => {
    const send = (wait: number) => {
      void logout().then((reached) => {
        if (reached) resolve();
        else setTimeout(() => send(Math.min(wait * 2, SIGN_OUT_RETRY_MAX_MS)), wait);
      });
    };
    send(SIGN_OUT_RETRY_MS);
  });
}

/**
 * 로그인 세션을 닫고 로그인 화면으로 — 손에 든 토큰도 버린다. 로그인 화면으로는 logout 이 닿은 뒤에 가고, 닿지 않는 동안 사람을
 * 붙잡아 두지 않게 SIGN_OUT_WAIT_MS 에서 그만 기다린다. 다른 탭은 자동 로그아웃 시계가 만료 화면으로 바꾼다.
 */
function signOut(): Promise<void> {
  giveUpHeld();
  sessionClock.markSignedOut();
  return Promise.race([endSignIn(), new Promise<void>((resolve) => setTimeout(resolve, SIGN_OUT_WAIT_MS))]).then(() => {
    forgetToken();
    goToSignIn(true);
  });
}

/** 좁은 자리에 다는 수 — 세 자리는 앉지 못한다. */
const shortCount = (n: number) => (n > 99 ? '99+' : String(n));

/** 대화 화면인가 — 작업창은 이 화면들의 왼쪽에만 선다. */
const isConversation = (path: string) => sessionIdOf(path) !== undefined;

/**
 * 틀 — 사이드바(`aside.gnb`), 대화 화면에서는 작업창, 그 옆의 화면 하나. 화면만 바뀌고 틀은 남는다. 넓은 화면에서 접으면 아이콘만
 * 남고, 폰에서 접으면 접기 단추만 남는다.
 * 접힘은 `html.gnb-collapsed`, 끌어 정한 폭은 `html` 의 `--gnb-width` 에 산다 — 화면의 CSS(대화 칸 머리가 비워 둘 폭)도 그것을 읽는다.
 */
export function Shell({ path, title, apps, appsUnread = false, recentApps = 5, onOrderApps = () => undefined, onRecentApps = () => undefined, auditLogVisible = false, serversVisible = false, settingsVisible = false, messagesVisible = true, userId, children }: Props) {
  const theme = useTheme();
  useBranding();
  const product = productName();
  const [collapsed, setCollapsedState] = useState(() => isPhone() || rememberedCollapsed());
  const work = useSessions(path);
  const pane = useWorkPane();
  const home = useHome();
  const news = useSessionNews();
  const appUpdate = useAppUpdate();
  useDictateElsewhere();
  const [desktopReleased, setDesktopReleased] = useState(() => desktopShell() !== null);
  const [appHere, setAppHere] = useState(false);
  const [openingApp, setOpeningApp] = useState(false);
  const openInApp = () => {
    openApp();
    setOpeningApp(true);
  };
  useEffect(() => {
    let alive = true;
    desktopVersions().then(
      (v) => {
        if (!alive) return;
        if (appOffered(v)) setDesktopReleased(true);
        if (!canOpenInApp(v)) return;
        setAppHere(true);
        if (appAddress() !== null && arrivesForApp()) openInApp();
      },
      () => {},
    );
    return () => { alive = false; };
  }, []);
  // 서버가 잠시 닿지 않는 동안(자동 업데이트) 상단에 서는 상태 — 다시 닿으면 스스로 걷힌다.
  const updating = useUpdating();
  const toCheck = work.toCheck;
  const waits = toCheck.count + (toCheck.chatWaiting ? 1 : 0);
  useEffect(() => setAppBadge(waits), [waits]);
  const gnb = useRef<HTMLElement>(null);
  const width = useRef<number | null>(null);
  const [dragging, setDragging] = useState(false);
  // 기다리는 동안 다시 누른 로그아웃은 logout 을 더 보내지 않는다.
  const leaving = useRef<Promise<void> | null>(null);

  useEffect(() => {
    document.addEventListener('click', swapOnLinkClick);
    return () => document.removeEventListener('click', swapOnLinkClick);
  }, []);

  // 첫 그림 전에 심는다 — 그림 뒤에 심으면 접힌 채로 연 화면에서 레일이 한 번 그려졌다 사라진다.
  const drawn = useRef(collapsed);
  useLayoutEffect(() => {
    const draw = () => document.documentElement.classList.toggle('gnb-collapsed', collapsed);
    if (drawn.current === collapsed || gnb.current === null) draw();
    else foldRail(gnb.current, draw);
    drawn.current = collapsed;
  }, [collapsed]);
  useLayoutEffect(() => {
    const root = document.documentElement;
    const w = rememberedWidth();
    width.current = w;
    if (w !== null) root.style.setProperty('--gnb-width', `${w}px`);
    return () => {
      root.classList.remove('gnb-collapsed', 'gnb-resizing');
      root.style.removeProperty('--gnb-width');
    };
  }, []);

  const setCollapsed = useCallback((next: boolean, persist: boolean) => {
    setCollapsedState(next);
    // 폰에서 여닫은 것은 남기지 않는다 — 폰의 패널은 잠깐 펴는 것이라 넓은 화면의 선택을 덮으면 안 된다.
    if (persist && !isPhone()) rememberCollapsed(next);
  }, []);

  useFramePart('sidebar', collapsed ? 'closed' : 'open', (way) => setCollapsed(way === 'closed', true));

  // SHL-I7b — 단축키는 틀이 한 번 건다. 대화 검색은 작업창의 검색 칸이고, 작업창이 서지 않는 화면에서 누르면 대화 화면으로 간다.
  useShellShortcuts();
  useEffect(() => {
    const search = () => {
      if (!isConversation(window.location.pathname) && !navigate('/')) return;
      searchWork();
    };
    window.addEventListener(SEARCH_WORK, search);
    return () => window.removeEventListener(SEARCH_WORK, search);
  }, []);

  // 폭이 폰으로 줄면 접고, 넓어지면 저장된 선택으로 돌아간다.
  useEffect(() => {
    if (typeof window.matchMedia !== 'function') return;
    const phone = window.matchMedia(PHONE);
    const onChange = (e: MediaQueryListEvent) => setCollapsed(e.matches || rememberedCollapsed(), false);
    phone.addEventListener?.('change', onChange);
    return () => phone.removeEventListener?.('change', onChange);
  }, [setCollapsed]);

  // 폰에서 펴 둔 패널은 바깥을 누르면 접힌다. 그 누름은 밑의 화면에 닿지 않게 여기서 멈춘다 — 막 위에 뜬 창(모달·확인·토스트)은
  // 바깥이 아니다. 줄을 고르면 그 화면이 보이게 패널을 접는다.
  useEffect(() => {
    if (collapsed) return;
    const outside = (e: globalThis.MouseEvent) => {
      if (!isPhone()) return;
      const target = e.target as Element | null;
      if (target?.closest?.('.gnb, .modal, .modal-overlay, .confirm-dialog, .toast, .session-timeout-dim, .session-timeout-expired')) return;
      e.preventDefault();
      e.stopPropagation();
      setCollapsed(true, false);
    };
    const picked = (e: globalThis.MouseEvent) => {
      if (!isPhone()) return;
      const target = e.target as Element | null;
      if (target?.closest?.('.gnb-item, a.gnb-bottom-btn')) setCollapsed(true, false);
    };
    document.addEventListener('click', outside, true);
    document.addEventListener('click', picked);
    return () => {
      document.removeEventListener('click', outside, true);
      document.removeEventListener('click', picked);
    };
  }, [collapsed, setCollapsed]);

  useEffect(() => {
    document.title = title === '' ? product : `${title} · ${product}`;
  }, [title, product]);

  function toggleCollapse() {
    setCollapsed(!collapsed, true);
  }

  // ----- 폭 손잡이 — 끌면 --gnb-width 가 바뀌고, 놓으면 이 브라우저에 남는다. 두 번 누르면 기본 폭.
  function applyWidth(px: number) {
    width.current = px;
    document.documentElement.style.setProperty('--gnb-width', `${px}px`);
  }
  function saveWidth() {
    try {
      if (width.current !== null) window.localStorage.setItem(WIDTH_KEY, String(width.current));
    } catch {
      // 저장하지 못하면 이 문서 동안만이다.
    }
  }
  function gripDown(e: PointerEvent<HTMLDivElement>) {
    if (e.button !== 0) return;
    setDragging(true);
    // 커서가 본문의 iframe(앱 화면) 위로 지나가도 끊기지 않게 잡아 둔다.
    e.currentTarget.setPointerCapture?.(e.pointerId);
    document.documentElement.classList.add('gnb-resizing');
    e.preventDefault();
  }
  function gripMove(e: PointerEvent<HTMLDivElement>) {
    if (!dragging || !gnb.current) return;
    applyWidth(clampWidth(e.clientX - gnb.current.getBoundingClientRect().left));
  }
  function gripUp(e: PointerEvent<HTMLDivElement>) {
    if (!dragging) return;
    setDragging(false);
    e.currentTarget.releasePointerCapture?.(e.pointerId);
    document.documentElement.classList.remove('gnb-resizing');
    saveWidth();
  }
  function gripReset() {
    width.current = null;
    try {
      window.localStorage.removeItem(WIDTH_KEY);
    } catch {
      // 지우지 못해도 이 문서에서는 기본 폭이다.
    }
    document.documentElement.style.removeProperty('--gnb-width');
  }
  function gripKey(e: KeyboardEvent<HTMLDivElement>) {
    if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
    const step = e.shiftKey ? 48 : 16;
    const from = width.current ?? gnb.current?.getBoundingClientRect().width ?? WIDTH_MIN;
    applyWidth(clampWidth(from + (e.key === 'ArrowRight' ? step : -step)));
    saveWidth();
    e.preventDefault();
  }

  // 갈 곳과 앱의 줄이 아래로 더 있으면 끝이, 확인할 메시지가 위로 넘어가 있으면 위가 흐려진다 — 가려진 것이 없으면 첫 줄도 마지막 줄도
  // 또렷해야 하므로 재서 정한다.
  const menu = useRef<HTMLDivElement>(null);
  const messages = useRef<HTMLDivElement>(null);
  const [moreBelow, setMoreBelow] = useState(false);
  const [messagesAbove, setMessagesAbove] = useState(false);
  const measureScroll = useCallback(() => {
    const el = menu.current;
    if (el) setMoreBelow(el.scrollHeight - el.scrollTop - el.clientHeight > 1);
    if (messages.current) setMessagesAbove(messages.current.scrollTop > 1);
  }, []);
  useLayoutEffect(measureScroll);
  useEffect(() => {
    if (typeof ResizeObserver === 'undefined' || menu.current === null || messages.current === null) return;
    const observer = new ResizeObserver(measureScroll);
    observer.observe(menu.current);
    observer.observe(messages.current);
    return () => observer.disconnect();
  }, [measureScroll]);

  const here = (href: string) => (path === href ? 'page' : undefined);
  const toggleLabel = t(collapsed ? 'shell.rail.unfold' : 'shell.rail.fold');
  const chatting = home.kind === 'chat';
  const atHome = path === '/' || (chatting ? path === sessionPath(home.id) : path === NEW_CONVERSATION_PATH);
  // 연 방이 확인할 메시지에 서 있으면 그 줄이 지금 자리다 — 두 줄을 함께 칠하지 않는다.
  const inMessages = isMessagesPath(path) && !toCheck.rows?.some((r) => path === toCheckPath(r));
  // 폰에서 접으면 이 단추만 남는다 — 확인할 것의 수를, 그것이 없으면 기본 채팅의 점을 대신 단다. 넓은 화면은 접어도 줄마다 아이콘이 남는다.
  const awayCount = collapsed && pane.phone ? waits : 0;
  const awayDot = collapsed && pane.phone && waits === 0 && news.defaultChatUnread;

  function newApp() {
    const at = currentHome();
    navigate(askForNewApp(at.kind === 'chat' ? at.id : null));
  }

  const waitMark = <span className="gnb-wait" aria-hidden>!</span>;

  // 사이드바의 한 줄 — 접으면 아이콘만 남으므로 이름은 `title` 로도 단다(목록이 스크롤 상자라 툴팁은 잘린다).
  const row = (opts: { href: string; on: boolean; icon: ReactNode; name: string; testId?: string; dot?: string; dotTestId?: string; state?: string }) => (
    <a href={opts.href} className={cx('gnb-item', opts.on && 'is-active')} aria-current={opts.on ? 'page' : undefined}
      title={opts.state === undefined ? opts.name : `${opts.name} · ${opts.state}`} data-testid={opts.testId}>
      <span className="gnb-item-icon">
        {opts.icon}
        {opts.dot !== undefined && <span className="gnb-badge gnb-badge--dot" role="img" aria-label={opts.dot} data-testid={opts.dotTestId ?? 'rail-chat-dot'} />}
        {opts.state !== undefined && waitMark}
      </span>
      <span className="gnb-item-text">{opts.name}</span>
      {opts.state !== undefined && <span className="gnb-item-state">{opts.state}</span>}
    </a>
  );

  const tipSide = collapsed ? 'right' : 'top';
  const showDesktop = desktopReleased || path === DESKTOP_PATH;
  const showOpenInApp = appHere && appAddress() !== null;
  // 데스크톱 앱 안에서는 받을 것이 아니라 이 앱의 버전과 업데이트를 보러 가는 단추다.
  const inDesktop = desktopShell() !== null;
  const desktopName = t(inDesktop ? 'desktop.about' : 'desktop.title');
  // 접은 줄의 계정 단추와 확인할 메시지가 차지할 높이 — 수를 알아야 CSS 가 펼친 높이에서 그리로 이어 간다.
  const count = (name: string, n: number) => ({ [name]: n }) as CSSProperties;
  const keptRows = useKeptRows(gnb, toCheck.rows?.length, pane.phone && !collapsed);
  // 계정 줄 — 아이디, 그리고 밝기·로그아웃. 접으면 단추만 세로로 선다.
  const bottom = (
    <div className="gnb-bottom" style={count('--gnb-buttons', 2 + (appUpdate !== null ? 1 : 0) + (showOpenInApp ? 1 : 0) + (showDesktop ? 1 : 0))}>
      {userId === undefined ? <span className="gnb-user-id" />
        : <MySettings userId={userId} folded={collapsed} onAsk={() => { if (isPhone()) setCollapsed(true, false); }} />}
      {appUpdate !== null && (
        <button type="button" className="gnb-bottom-btn" data-testid="app-update" onClick={appUpdate.restart}
          aria-label={t('desktop.updateNow', { version: appUpdate.version })}
          data-tooltip={t('desktop.updateNow', { version: appUpdate.version })} data-tooltip-pos={tipSide}>
          <Icon name="refresh" />
        </button>
      )}
      {showOpenInApp && (
        <button type="button" className="gnb-bottom-btn" data-testid="open-in-app" onClick={openInApp}
          aria-label={t('desktop.open.button')} data-tooltip={t('desktop.open.button')} data-tooltip-pos={tipSide}>
          <Icon name="openPane" />
        </button>
      )}
      {showDesktop && (
        <a className="gnb-bottom-btn" href={DESKTOP_PATH} data-testid="open-desktop" aria-current={here(DESKTOP_PATH)}
          aria-label={desktopName} data-tooltip={desktopName} data-tooltip-pos={tipSide}>
          <Icon name={inDesktop ? 'info' : 'download'} />
        </a>
      )}
      <button type="button" className="gnb-bottom-btn" data-testid="theme-toggle" onClick={() => { pickTheme(theme === 'dark' ? 'light' : 'dark').catch(() => undefined); }}
        aria-label={t(theme === 'dark' ? 'shell.theme.toLight' : 'shell.theme.toDark')}
        data-tooltip={t(theme === 'dark' ? 'shell.theme.toLight' : 'shell.theme.toDark')} data-tooltip-pos={tipSide}>
        <Icon name={theme === 'dark' ? 'sun' : 'moon'} />
      </button>
      <button type="button" className="gnb-bottom-btn gnb-logout" data-testid="sign-out" onClick={() => leaveHeld(() => { leaving.current ??= signOut(); })}
        aria-label={t('auth.signOut')} data-tooltip={t('auth.signOut')} data-tooltip-pos={tipSide}>
        <Icon name="logout" />
      </button>
    </div>
  );

  return (
    <div className="shl">
      <aside className="gnb" id="gnb" ref={gnb} aria-label={t('shell.rail.label')}>
        <div className="gnb-inner" translate="no">
          <div className="gnb-head">
            <a className="gnb-logo" href="/">
              <Logo className="gnb-logo__img" />
            </a>
            <button type="button" className="gnb-hamburger" id="gnbToggle" onClick={toggleCollapse}
              data-tooltip={toggleLabel} data-tooltip-pos={collapsed ? 'right' : 'bottom'}
              aria-label={awayCount > 0 ? `${toggleLabel} · ${t('personal.notify.toCheck', { n: awayCount })}` : awayDot ? `${toggleLabel} · ${t('shell.rail.unread')}` : toggleLabel}
              aria-expanded={!collapsed} aria-controls="gnb">
              <svg fill="none" stroke="currentColor" viewBox="0 0 24 24" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" aria-hidden>
                <rect x="3" y="4" width="18" height="16" rx="2" />
                <line x1="9" y1="4" x2="9" y2="20" />
              </svg>
              {awayCount > 0 && <span className="gnb-count" aria-hidden data-testid="rail-toggle-count">{shortCount(awayCount)}</span>}
              {awayDot && <span className="gnb-badge gnb-badge--dot" aria-hidden data-testid="rail-toggle-dot" />}
            </button>
          </div>

          <nav className="gnb-nav" aria-label={t('shell.rail.label')}>
            <div className="gnb-menu">
              <div className="gnb-menu__scroll" ref={menu} data-more={moreBelow || undefined} onScroll={measureScroll} onTransitionEnd={measureScroll} data-testid="rail-menu">
                {row({
                  href: '/', on: atHome, icon: <Icon name="chat" />, name: t(chatting ? 'shell.defaultChat' : 'shell.newConversation'), testId: 'rail-home',
                  dot: news.defaultChatUnread ? t('shell.defaultChat.unread') : undefined,
                  state: toCheck.chatWaiting ? t('work.needsHuman') : undefined,
                })}
                {messagesVisible && row({ href: MESSAGES_PATH, on: inMessages, icon: <Icon name="message" />, name: t('shell.messages'), testId: 'rail-messages' })}
                {row({ href: MY_APPS_PATH, on: isExplorePath(path), icon: <Icon name="compass" />, name: t('shell.explore'), testId: 'rail-explore' })}
                {settingsVisible && row({ href: '/settings', on: path === '/settings', icon: <Icon name="settings" />, name: t('shell.settings'), testId: 'open-settings' })}
                {serversVisible && row({ href: SERVERS_PATH, on: path === SERVERS_PATH, icon: <Icon name="code" />, name: t('servers.title'), testId: 'rail-servers' })}
                {auditLogVisible && row({ href: '/audit-log', on: path === '/audit-log', icon: <Icon name="fileText" />, name: t('audit.title'), testId: 'rail-audit-log' })}
                {/* 서버가 고른 앱만 싣는다(QAP-C7) — 나머지는 둘러보기에서 찾는다. */}
                <RailApps path={path} apps={apps} unread={appsUnread} recentApps={recentApps} onOrder={onOrderApps} onRecentApps={onRecentApps} />
              </div>
              <button type="button" className="gnb-item gnb-item--quiet" onClick={newApp} title={t('shell.newApp')} data-testid="rail-new-app">
                <span className="gnb-item-icon"><Icon name="plusLg" /></span>
                <span className="gnb-item-text">{t('shell.newApp')}</span>
              </button>
            </div>
            <section className={cx('gnb-section', !toCheck.rows?.length && 'is-empty')} style={{ ...count('--gnb-rows', toCheck.rows?.length ?? 0), ...count('--gnb-kept-rows', Math.max(keptRows, 1)) }} aria-labelledby="gnbToCheck" data-testid="to-check">
              <h2 className="gnb-section__title" id="gnbToCheck">{t('shell.toCheck')}</h2>
              <div className="gnb-section__list" ref={messages} data-before={messagesAbove || undefined} onScroll={measureScroll} data-testid="to-check-list">
                {toCheck.rows?.map((r) => {
                  const href = toCheckPath(r);
                  const on = path === href;
                  const name = toCheckName(r);
                  const waiting = r.why === 'waiting';
                  // 줄이 있다는 것이 이미 하나라는 말이다 — 수는 둘부터 단다.
                  const unread = r.room?.unread !== undefined && r.room.unread > 1 ? r.room.unread : undefined;
                  const state = waiting ? t('work.needsHuman') : r.tagged === true ? t('shell.toCheck.taggedMark') : undefined;
                  const label = [name, state, unread !== undefined && t('shell.toCheck.unread', { n: unread })]
                    .filter(Boolean).join(' · ');
                  return (
                    <a key={r.sessionId} href={href} className={cx('gnb-item gnb-item--message', on && 'is-active')} aria-current={on ? 'page' : undefined}
                      title={label} aria-label={label} data-testid={`to-check-${r.sessionId}`}>
                      <span className="gnb-item-icon">
                        {r.room === undefined ? <Logo mark aria-hidden />
                          : <RoomFace id={r.sessionId} kind={r.room.kind} name={name} personId={r.room.personId} size="sm" />}
                        {waiting && waitMark}
                      </span>
                      <span className="gnb-item-text" translate={r.title && !r.defaultChat && !r.room ? 'yes' : 'no'}>{name}</span>
                      {state !== undefined && <span className="gnb-item-state" data-testid={waiting ? undefined : 'tagged'}>{state}</span>}
                      {unread !== undefined && <span className={cx('gnb-count', unread > 99 && 'gnb-count--wide')} data-testid="to-check-unread">{shortCount(unread)}</span>}
                    </a>
                  );
                })}
                {toCheck.rows?.length === 0 && <p className="gnb-section__empty">{t('shell.toCheck.empty')}</p>}
              </div>
            </section>
          </nav>

          {bottom}
        </div>

        <div className="gnb-grip" role="separator" aria-orientation="vertical" aria-valuemin={WIDTH_MIN} aria-valuemax={WIDTH_MAX}
          tabIndex={0} aria-label={t('shell.rail.resize')} title={t('shell.rail.resize')}
          onPointerDown={gripDown} onPointerMove={gripMove} onPointerUp={gripUp} onPointerCancel={gripUp}
          onDoubleClick={gripReset} onKeyDown={gripKey} />
      </aside>

      {isConversation(path) && <WorkPaneSlot path={path} list={work} />}

      <main className="shl-body"><Waits.Provider value={waits}><Viewer.Provider value={userId}>{children}</Viewer.Provider></Waits.Provider></main>

      {/* 업데이트 중 띠가 서는 동안은 그것이 공지 자리를 갖는다 — 돌아오면 공지를 다시 읽는다. */}
      {updating ? <AnnouncementBanner message={t('shell.updating')} /> : <ShellAnnouncement />}

      {openingApp && <OpenInAppDialog onClose={() => setOpeningApp(false)} />}

      <SessionGuard />
    </div>
  );
}
