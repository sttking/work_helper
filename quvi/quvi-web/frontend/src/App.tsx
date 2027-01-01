import { useCallback, useEffect, useRef, useState } from 'react';
import { tellOffered } from './screen/places';
import { useTellScreen } from './screen/situation';
import { AppScreen } from './AppScreen';
import { tellCameAnew } from './screen/anew';
import { CopyPress } from './screen/CopyPress';
import { FoundBar } from './screen/FoundBar';
import { PressBar } from './screen/PressBar';
import { Voice } from './voice/Voice';
import { AUDIT_LOG_PATH, AuditLog } from './audit/AuditLog';
import { auditLogAccess, type AuditLogAccess } from './audit/api';
import { EmptyState } from './components/EmptyState';
import { ConsentScreen } from './auth/ConsentScreen';
import { SignInScreen } from './auth/SignInScreen';
import { LinkUnavailable, errorIdOf, reasonOf } from './links/LinkUnavailable';
import { OLD_SCREEN_PATH, OldScreenLink } from './links/OldScreenLink';
import { REPORT_PATH, ReportMoved } from './links/ReportMoved';
import { NotificationResponseScreen } from './links/NotificationResponseScreen';
import { RESULT_FILE_PATH, ResultFileScreen } from './links/ResultFileScreen';
import { AppGuide } from './AppGuide';
import { DESKTOP_PATH } from './desktop/api';
import { DesktopApp } from './desktop/DesktopApp';
import { NATIVE_LOGIN_PATH, NativeLogin } from './desktop/NativeLogin';
import {
  appIdOf, appPath, fetchApp, fetchAppStar, fetchAppsOrigin, fetchRail, orderPins, starApp, unstarApp, type ListedApp, type Rail, type RecentAppCount,
} from './apps';
import { withAppView } from './apps/appView';
import { isExplorePath } from './apps/paths';
import { ExploreScreen } from './explore/ExploreScreen';
import { landingOf } from './landing';
import { useAskAgain } from './askAgain';
import { Loading, LoadFailed } from './components/Loading';
import { TopLoadingBar } from './components/TopLoadingBar';
import { useTopLoading, useTopLoadingState } from './components/topLoading';
import { showAlert } from './components/Toast';
import { SECRET_CARD_PATH } from './secretcard/path';
import { SecretCardScreen } from './secretcard/SecretCardScreen';
import { SessionScreen } from './session/SessionScreen';
import { NewConversation } from './session/NewConversation';
import { MessagesScreen } from './messages/MessagesScreen';
import { isMessagesPath } from './messages/paths';
import { sessionIdOf, sessionPath } from './session/SessionList';
import { getAccount, openingSettings, saveSettings } from './settings/api';
import { AGENT_SETTING_ACTIONS, SettingsScreen } from './settings/SettingsScreen';
import { serverSpace, serversShown, SERVERS_PATH } from './servers/api';
import { ServersScreen } from './servers/ServersScreen';
import { ME_CHANGED, me as fetchMe, type Me } from './people/api';
import { t } from './i18n';
import { Shell } from './shell/Shell';
import { useHome } from './shell/home';
import { movedPath, navigate, usePath } from './shell/router';
import { setTimePrefs } from './time';
import { prefsUnavailable, setPersonalPrefs, usePersonalPrefs } from './personal/prefs';
import { getThemeId, setTheme } from './theme';
import { ANSWER_PATH, AnswerQueue } from './inbox/AnswerQueue';
import { isInboxScreen } from './inbox/IssueScreen';
import { IssueScreen } from './inbox/IssueScreen';


export function App() {
  const path = usePath();
  const moved = movedPath(path);
  useEffect(() => {
    if (moved !== null) navigate(`${moved}${window.location.search}${window.location.hash}`, true);
  }, [moved]);
  if (moved !== null) return null;
  // 로그인·가입과 동의는 셸 밖에 홀로 선다 — 아직 토큰이 없어 셸이 읽을 것이 없다.
  if (path === '/login') return <SignInScreen />;
  if (path === '/signup') return <SignInScreen start="signup" />;
  if (path === '/oauth/authorize') return <ConsentScreen />;
  // 이미 나간 결과 파일 링크와 그것을 못 열었을 때의 안내 — 셸 밖에 홀로 선다.
  if (RESULT_FILE_PATH.test(path)) return <ResultFileScreen />;
  // The answer queue and one Issue are drawn by the shell; every other old operator address opens a conversation.
  if (OLD_SCREEN_PATH.test(path) && !isInboxScreen(path)) return <OldScreenLink />;
  if (REPORT_PATH.test(path)) return <ReportMoved />;
  // 앱이 시스템 브라우저로 여는 로그인 넘김 — 셸 밖에 홀로 선다.
  if (path === NATIVE_LOGIN_PATH) return <NativeLogin />;
  if (path === '/notification-response') return <NotificationResponseScreen />;
  if (path === '/link-unavailable') {
    return <LinkUnavailable reason={reasonOf(window.location.search)} errorId={errorIdOf(window.location.search)} />;
  }
  return <Console path={path} />;
}

const NO_RAIL: Rail = { items: [], recentApps: 5, incomplete: false };

/** `whole`: a whole rail was read once. `unread`: the last read gave less than the whole — a new object each time. */
interface RailRead { rail: Rail; whole: boolean; unread: object | null }

function Console({ path }: { path: string }) {
  // 레일에 서는 앱 — 서버가 고른 것만이다(QAP-C7). 사람이 열 수 있는 앱 전체는 이 화면이 읽지 않는다.
  const [{ rail, whole: railWhole, unread: railUnread }, setRailRead] = useState<RailRead>({ rail: NO_RAIL, whole: false, unread: null });
  // 열린 앱 하나 — 그 앱만 서버에 묻는다. app 이 null 이면 서버가 이 사람에게 없다고 답한 것이다.
  const [opened, setOpened] = useState<{ id: string; app: ListedApp | null | 'failed' } | null>(null);
  const [appAsked, setAppAsked] = useState(0);
  // 사람의 첫 화면인 앱 하나 — undefined 는 아직 못 읽은 것, null 은 정하지 않은 것이다.
  const [starred, setStarred] = useState<string | null | undefined>(undefined);
  // 로그인해서 루트로 들어온 문서에서만 첫 화면인 앱을 연다 — 그 뒤 새 대화로 가는 길은 루트여도 그대로 대화 화면이다(QAP-C5).
  const [landing, setLanding] = useState<'pending' | 'guide' | 'done'>(path === '/' ? 'pending' : 'done');
  const [guideBusy, setGuideBusy] = useState(false);
  const [appsOrigin, setAppsOrigin] = useState('');
  const [me, setMe] = useState<Me | null>(null);
  const [meRead, setMeRead] = useState(false);
  const [auditAccess, setAuditAccess] = useState<AuditLogAccess | null>(null);
  // 서버는 데스크톱 앱 안이면 늘(트레이의 "터미널"이 이 화면을 연다), 밖이면 그 사람의 호스트가 있거나 관리자일 때만 레일에 선다.
  const [serversVisible, setServersVisible] = useState(serverSpace() !== null);
  // Null while unread. An account that cannot be read has no Agent settings.
  const [adminActions, setAdminActions] = useState<string[] | null>(null);
  // YouTube 스타일 fetch-and-render: 새 앱 데이터를 받아오는 동안 현재 화면(shownPath)을 유지하고 상단 로딩바만 보여 준다.
  const [shownPath, setShownPath] = useState(path);
  const [navLoading, setNavLoading] = useState(false);
  const [navFailed, setNavFailed] = useState(false);
  useTopLoading(navLoading, navFailed);
  const topLoading = useTopLoadingState();
  const appCacheRef = useRef<Map<string, ListedApp>>(new Map());
  const targetAppId = appIdOf(path);
  const appId = appIdOf(shownPath);
  const sessionId = sessionIdOf(shownPath);

  useEffect(() => {
    // 첫 화면을 읽지 못하면 대화 화면이다 — 빈 화면으로 두지 않는다.
    fetchAppStar().then(setStarred, () => setStarred(null));
    fetchAppsOrigin().then(setAppsOrigin, () => setAppsOrigin(''));
    fetchMe().then((m) => setMe(Array.isArray(m.roles) ? m : null), () => setMe(null)).finally(() => setMeRead(true));
    // Audit Log 는 서버가 읽기를 허락한 사람에게만 레일에 서고, 화면을 끈 배포(404)에는 주소로 열어도 없다 — 역할도 설정도 서버 하나에 둔다.
    auditLogAccess().then(setAuditAccess);
    getAccount().then((a) => setAdminActions(a.adminActions ?? []), () => setAdminActions([]));
    if (serverSpace() === null) serversShown().then(setServersVisible, () => undefined);
    // The default Universe chosen in Settings — the new conversation's chip preselects it, so read again.
    const reread = () => { fetchMe().then((m) => { if (Array.isArray(m.roles)) setMe(m); }, () => undefined); };
    window.addEventListener(ME_CHANGED, reread);
    // 언어·밝기는 서버가 첫 응답에 굽고, 시간 표시는 여기서 읽어 모든 화면에 싣는다 — 못 읽으면 기본(날짜·시각, 24시간, 브라우저 시간대).
    // 이 브라우저에 남은 값이 없거나 다른 곳에서 바꿨으면 구운 밝기가 계정과 다르다 — 그때만 다시 칠하고, 읽는 사이 사람이 바꾼 것은 두고 간다.
    const painted = getThemeId();
    openingSettings().then(({ settings: r, repaint }) => {
      // 언어는 첫 응답에만 굽는다 — 남은 값이 없던 앱이나 브라우저의 첫 화면은 배포의 언어라, 남긴 뒤 한 번 다시 연다.
      if (repaint) {
        window.location.reload();
        return;
      }
      if (r.applied) setTimePrefs({ timeDisplay: r.applied.timeDisplay, clock: r.applied.clock, timeZone: r.applied.timeZone });
      if (r.applied?.theme && getThemeId() === painted) setTheme(r.applied.theme);
      setPersonalPrefs(r);
    }, prefsUnavailable);
    return () => window.removeEventListener(ME_CHANGED, reread);
  }, []);

  // 레일은 서버가 고른 앱만 싣는다. 못 읽은 것은 앱이 없는 것이 아니다 — 마지막으로 다 읽은 것을 두고 다시 묻는다.
  const refreshRail = useCallback(() => {
    const unread = (partial?: Rail) => setRailRead((now) => ({ ...now, rail: now.whole ? now.rail : partial ?? now.rail, unread: {} }));
    fetchRail().then((read) => (read.incomplete ? unread(read) : setRailRead({ rail: read, whole: true, unread: null })), () => unread());
  }, []);
  useAskAgain(railUnread, refreshRail);
  // 누른 그대로 먼저 보이고, 저장하지 못하면 서버의 것으로 돌아간다.
  const orderApps = (appIds: string[]) => {
    setRailRead((now) => {
      const byId = new Map(now.rail.items.map((a) => [a.id, a]));
      const next = appIds.flatMap((id) => byId.get(id) ?? []);
      return { ...now, rail: { ...now.rail, items: now.rail.items.map((a) => (appIds.includes(a.id) ? next.shift() ?? a : a)) } };
    });
    orderPins(appIds).catch(() => showAlert(t('shell.apps.move.failed'), 'error')).finally(refreshRail);
  };
  const chooseRecentApps = (count: RecentAppCount) => {
    saveSettings({ recentApps: `${count}` }).catch(() => showAlert(t('shell.apps.recent.failed'), 'error')).finally(refreshRail);
  };
  useEffect(refreshRail, [refreshRail]);
  useEffect(tellCameAnew, []);

  // 앱 화면은 그 앱 하나만 묻는다. 이 문서에서 연 적이 있으면 마지막 것을 곧바로 그리고 뒤에서 다시 읽는다 — 그 사이 바뀌었거나 거둬진 앱이 옛것으로 남지 않는다.
  // 없으면 현재 화면을 유지한 채 상단 로딩바를 띄운다. 로딩 도중 다른 화면을 누르면 cleanup(live = false)으로 이전 요청을 무시하고 마지막 선택만 반영한다.
  useEffect(() => {
    if (targetAppId === null) {
      setShownPath(path);
      setNavLoading(false);
      setNavFailed(false);
      return;
    }
    const cached = appCacheRef.current.get(targetAppId);
    if (cached) {
      setOpened({ id: targetAppId, app: cached });
      setShownPath(path);
    }
    let live = true;
    setNavLoading(!cached);
    setNavFailed(false);
    fetchApp(targetAppId).then(
      (fetched) => {
        if (!live) return;
        if (fetched !== null) appCacheRef.current.set(targetAppId, fetched);
        else appCacheRef.current.delete(targetAppId);
        setOpened({ id: targetAppId, app: fetched });
        setShownPath(path);
        setNavLoading(false);
      },
      () => {
        // 뒤에서 다시 읽지 못한 것이면 서 있는 앱을 그대로 둔다.
        if (!live || cached) return;
        setOpened({ id: targetAppId, app: 'failed' });
        setShownPath(path);
        setNavFailed(true);
        setNavLoading(false);
        showAlert(t('apps.list.loadFailed'), 'error');
      },
    );
    return () => { live = false; };
  }, [path, targetAppId, appAsked]);
  useAskAgain(opened !== null && opened.id === appId && opened.app === 'failed' ? opened : null, () => setAppAsked((n) => n + 1));

  const prefs = usePersonalPrefs();
  // 첫 화면인 앱이 열리는지는 그 앱 하나로 안다 — 목록 전체를 읽지 않는다(QAP-C5 row 2·3).
  useEffect(() => {
    if (landing === 'pending' && path !== '/') setLanding('done');
    if (landing !== 'pending' || path !== '/' || starred === undefined) return;
    if (starred === null) { setLanding('done'); return; }
    // 어떤 모양으로 열지 읽은 뒤에 연다 — 사이드바와 함께 그렸다가 거두지 않는다.
    if (!prefs.read) return;
    let live = true;
    fetchApp(starred).then((found) => found, () => undefined).then((found) => {
      if (!live) return;
      // 볼 수 없는 앱이 된 것이 아니라 알아보지 못한 것이다 — 못 연다고 말하지 않고 대화 화면으로 간다.
      if (found === undefined) { setLanding('done'); return; }
      const next = landingOf(starred, found);
      if (next.kind === 'open') navigate(withAppView(appPath(next.appId), prefs.startAppView), true);
      setLanding(next.kind === 'guide' ? 'guide' : 'done');
    });
    return () => { live = false; };
  }, [landing, path, starred, prefs.read, prefs.startAppView]);
  // 안내는 루트에 서 있는 동안만이다 — 레일의 새 채팅은 같은 루트라 주소가 바뀌지 않으므로 그 누름으로도 걷는다.
  useEffect(() => {
    if (landing !== 'guide') return;
    if (path !== '/') { setLanding('done'); return; }
    const leave = (e: MouseEvent) => {
      if ((e.target as Element | null)?.closest?.('a[href="/"]')) setLanding('done');
    };
    document.addEventListener('click', leave);
    return () => document.removeEventListener('click', leave);
  }, [landing, path]);

  // `/` 는 켬이면 기본 채팅, 끔이면 새 대화다. 어느 쪽인지 알기 전에는 그리지 않는다 — 새 대화가 떴다 사라지면 그 사이 친 글이 갈 곳을 잃는다.
  const home = useHome();
  const toHome = path === '/' && home.kind !== 'new';
  useEffect(() => {
    if (landing === 'done' && path === '/' && home.kind === 'chat') navigate(`${sessionPath(home.id)}${window.location.search}`, true);
  }, [landing, path, home]);

  const starredHere = appId !== null && starred === appId;
  const changeStar = (star: boolean, id: string) => (star ? starApp(id) : unstarApp()).then(
    () => {
      setStarred(star ? id : null);
      refreshRail();
      return true;
    },
    () => {
      showAlert(t('app.first.failed'), 'error');
      return false;
    },
  );

  const found = appId !== null && opened?.id === appId ? opened.app : undefined;
  const app = found === 'failed' ? undefined : found ?? undefined;
  const appNotVisible = appId !== null && found === null;
  const appFailed = appId !== null && found === 'failed';
  const explore = isExplorePath(shownPath);
  const messages = isMessagesPath(shownPath);
  const settings = shownPath === '/settings';
  const auditLog = shownPath === AUDIT_LOG_PATH;
  const servers = shownPath === SERVERS_PATH;
  const auditLogAbsent = auditLog && auditAccess === 'absent';
  const desktopPath = shownPath === DESKTOP_PATH;
  const answerPath = shownPath.replace(/\/$/, '') === ANSWER_PATH;
  const issueId = /^\/admin\/inbox\/(\d+)\/?$/.exec(shownPath)?.[1];
  const secretCardPath = shownPath === SECRET_CARD_PATH;
  const title = settings
    ? t('settings.title')
    : messages ? t('shell.messages')
    : app?.name ?? (servers ? t('servers.title') : auditLog && !auditLogAbsent ? t('audit.title') : secretCardPath ? t('secretCard.title') : answerPath || issueId !== undefined ? t('inbox.title') : desktopPath ? t('desktop.title') : explore ? t('shell.explore') : sessionId !== undefined ? t('shell.sessions') : '');

  // An app tells of itself (AppScreen).
  useTellScreen(() => (app ? null : { view: typeof sessionId === 'string' ? { kind: 'conversation', id: sessionId } : { kind: 'other', name: title || t('work.new') } }));

  const settingsVisible = settings || (adminActions?.some((a) => AGENT_SETTING_ACTIONS.includes(a)) ?? false);
  const auditLogVisible = auditAccess === 'readable';
  const noMessages = me?.featuresOff?.includes('MESSAGES') ?? false;
  const noMarket = me?.featuresOff?.includes('MARKET') ?? false;
  useEffect(() => { tellOffered({ settings: settingsVisible, servers: serversVisible, auditLog: auditLogVisible, noMessages, noMarket }); }, [settingsVisible, serversVisible, auditLogVisible, noMessages, noMarket]);

  return (
    <Shell path={path} title={title} apps={rail.items} appsUnread={railUnread !== null && !railWhole} recentApps={rail.recentApps} onOrderApps={orderApps} onRecentApps={chooseRecentApps}
      auditLogVisible={auditLogVisible} serversVisible={serversVisible || servers}
      userId={me?.id}
      settingsVisible={settingsVisible} messagesVisible={!noMessages}>
      <TopLoadingBar active={topLoading.active} failed={topLoading.failed} />
      {sessionId === null && (landing === 'pending' || (landing === 'done' && toHome)) && <Loading center />}
      {sessionId === null && landing === 'guide' && (
        <AppGuide busy={guideBusy} onStartConversation={() => setLanding('done')}
          onUnstar={() => { setGuideBusy(true); void changeStar(false, '').then((ok) => { setGuideBusy(false); if (ok) setLanding('done'); }); }} />
      )}
      {sessionId === null && landing === 'done' && !toHome && <NewConversation universes={me ? { ids: me.universeIds ?? [], fallback: me.defaultUniverseId } : undefined} />}
      {typeof sessionId === 'string' && <SessionScreen key={sessionId} id={sessionId} me={me?.id} universeIds={me ? me.universeIds ?? [] : null} />}
      {/* 제품이 싣는 앱은 그 사람의 역할로 메뉴를 고른다 — 역할을 읽은 뒤(못 읽었어도) 연다. 그러지 않으면 처음 그린 메뉴가 바뀐다. */}
      {app && (app.shipped !== true || meRead) && <AppScreen key={app.bundleHash} app={app} appsOrigin={appsOrigin} roles={me?.roles}
        onOpened={refreshRail} starred={starredHere} askable={app.shipped !== true}
        onToggleStar={() => { void changeStar(!starredHere, app.id); }}
        onDeleted={() => { appCacheRef.current.delete(app.id); setOpened(null); refreshRail(); navigate('/'); }} />}
      {appNotVisible && (
        <EmptyState>
          <p>{t('app.error.notVisible')}</p>
          <a href="/">{t(home.kind === 'new' ? 'work.new' : 'app.error.toDefaultChat')}</a>
        </EmptyState>
      )}
      {appFailed && <EmptyState><LoadFailed detail={t('apps.list.loadFailed')} /></EmptyState>}
      {explore && <ExploreScreen path={shownPath} me={me?.id} noMarket={noMarket} onStar={changeStar} onChanged={refreshRail} />}
      {messages && (noMessages ? <EmptyState><p>{t('shell.featureOff')}</p></EmptyState> : <MessagesScreen path={shownPath} me={me?.id} />)}
      {settings && <SettingsScreen actions={adminActions} />}
      {servers && <ServersScreen userId={me?.id} />}
      {desktopPath && <DesktopApp />}
      {auditLog && auditAccess !== null && !auditLogAbsent && <AuditLog />}
      {auditLogAbsent && <EmptyState><p>{t('audit.absent')}</p></EmptyState>}
      {answerPath && <AnswerQueue />}
      {issueId !== undefined && <IssueScreen key={issueId} id={Number(issueId)} />}
      {secretCardPath && <SecretCardScreen />}
      <FoundBar />
      <PressBar />
      <CopyPress />
      <Voice />
    </Shell>
  );
}
