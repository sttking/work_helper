import { useContext, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { appFrameUrl, deleteApp, noteAppOpened, readBundleFile, type AppSummary, type ListedApp } from './apps';
import { appAddressInHash, showAppAddress } from './host/address';
import { AppHostSession, newNonce, personContext, type HostContext, type SessionState } from './host/session';
import { askToCall } from './host/askToCall';
import { callAppTool } from './host/tools';
import { saveAppFile, type AppFile } from './host/download';
import { openAppLink } from './host/link';
import { PageAnswers } from './host/pageAnswers';
import { askToSavePage, usePageFiles } from './host/pageFiles';
import { readPage } from './host/pageText';
import { confirmDialog } from './components/ConfirmDialog';
import { AppIcon } from './components/AppIcon';
import { showAlert } from './components/Toast';
import { currentLang, t } from './i18n';
import { useAppView } from './apps/appView';
import { appMenu } from './apps/appMenu';
import { cx } from './components/cx';
import { Waits } from './shell/waits';
import { stateText, useTellScreen } from './screen/situation';
import { useFindable } from './screen/find';
import { comes, useReloadable } from './screen/reload';
import { useFramePart } from './screen/frame';
import { useTheme } from './theme';
import { usePersonalPrefs } from './personal/prefs';
import { NO_KEY, pressedInApp } from './voice/key';
import { showPage } from './voice/stage';
import { StatusBadge, type StatusTone } from './components/StatusBadge';
import { Button } from './components/Button';
import { Menu } from './components/Menu';
import { Icon } from './components/Icon';
import './AppScreen.css';

const SANDBOX = 'allow-scripts';
// How long the controls of an app shown alone stay open by themselves: when it opens, and after a tap on their handle.
const CONTROLS_MS = 4000;

// 연결된 동안은 말할 것이 없어 감춘다 — 칩은 기다림과 끊김만 알린다.
const STATE_TONE: Record<SessionState, StatusTone> = { waiting: 'neutral', connected: 'success', closed: 'warning' };

// The console's own dialog names the file as it will land — the name the host made safe, never a description the app wrote.
function askToSave(app: AppSummary, file: AppFile): Promise<boolean> {
  return askToSavePage(t('app.file.confirmTitle', { app: app.name }), file);
}

function readContext(theme: HostContext['theme'], width: number, person: Pick<HostContext, 'roles'>, address: string | null): HostContext {
  return {
    theme,
    lang: document.documentElement.lang || navigator.language || 'en',
    tz: Intl.DateTimeFormat().resolvedOptions().timeZone,
    density: 'comfortable',
    width,
    ...person,
    ...(address === null ? {} : { address }),
  };
}

/**
 * Shows one app in a sandboxed iframe and speaks to it over the port it hands back. `roles`: the person's built-in roles as the
 * console read them, undefined when it could not — told only to an app the product ships.
 */
export function AppScreen({ app, appsOrigin, roles, starred = false, onToggleStar, onOpened, askable = false, onDeleted }: {
  app: AppSummary & Pick<ListedApp, 'editable' | 'visibility'>;
  appsOrigin: string;
  roles?: readonly string[];
  /** The open was recorded — the rail may now hold this app as a recent one. */
  onOpened?: () => void;
  /** The person's star is on this app. */
  starred?: boolean;
  /** Absent: the app is shown without a star button. */
  onToggleStar?: () => void;
  /** The menu offers to change the app in a conversation — an app the person may not change, by way of a copy. */
  askable?: boolean;
  /** The app was deleted from this screen. */
  onDeleted?: () => void;
}) {
  const theme = useTheme();
  const frame = useRef<HTMLIFrameElement>(null);
  const head = useRef<HTMLElement>(null);
  const { view, fullscreenOffered, show } = useAppView(frame, head);
  const alone = view !== 'normal';
  // A browser covers the monitor for the person's own press only.
  useFramePart('app_view', alone ? 'fill' : 'normal', show);
  const waits = useContext(Waits);
  // Counted up by a tap, so that a second tap keeps them open anew.
  const [controlsAsked, askControls] = useState(0);
  const [controlsOpen, setControlsOpen] = useState(false);
  // A mouse over them keeps them open. A finger does not: it has no leaving.
  const [pointed, setPointed] = useState(false);
  useEffect(() => {
    if (!alone) return;
    setControlsOpen(true);
    const timer = window.setTimeout(() => setControlsOpen(false), CONTROLS_MS);
    return () => window.clearTimeout(timer);
  }, [alone, controlsAsked]);
  useEffect(() => {
    if (!pointed) return;
    // The menu that opened this view goes away under the mouse, and nothing tells the head that it was left.
    const elsewhere = (e: PointerEvent) => { if (!head.current?.contains(e.target as Node)) setPointed(false); };
    document.addEventListener('pointerover', elsewhere);
    return () => document.removeEventListener('pointerover', elsewhere);
  }, [pointed]);
  const [height, setHeight] = useState(240);
  const heightRef = useRef(height);
  heightRef.current = alone ? 0 : height;
  // All of them, not the last: while the window is dragged a busy app answers any number of layouts late.
  const roomHeights = useRef(new Set<number>());
  const [state, setState] = useState<SessionState>('waiting');
  // A new nonce is a new document in a new session: the bundle changed, or the app asked to be loaded anew.
  const [reloads, setReloads] = useState(0);
  const nonce = useMemo(newNonce, [app.bundleHash, reloads]);
  const widthRef = useRef(0);
  const themeRef = useRef(theme);
  themeRef.current = theme;
  const chosenKey = usePersonalPrefs().voiceKey;
  const voiceKey = useRef('');
  voiceKey.current = chosenKey === NO_KEY ? '' : chosenKey;
  const session = useRef<AppHostSession | null>(null);
  const answers = useRef(new PageAnswers());
  const saveFile = (file: AppFile) => saveAppFile(app.id, file, (asked) => askToSave(app, asked)).catch((error: unknown) => {
    // The person pressed Save and nothing came — say so here; the app only hears an error.
    showAlert(t('app.file.failed'), 'error');
    throw error;
  });
  const files = usePageFiles(() => frame.current, { app: app.id, title: app.name, answers: () => answers.current.all(), save: saveFile,
    read: (url) => readBundleFile(app.bundleHash, url) },
    () => session.current?.tools ?? null);
  // Asked for by the voice while it is on.
  const onContext = useRef<(() => void) | null>(null);
  const loads = useRef(0);
  const connects = useRef(0);
  useFindable('app', frame, state === 'connected');
  useReloadable('app', {
    lost: () => false,
    load: () => {
      const before = connects.current;
      setReloads((n) => n + 1);
      return comes(() => connects.current > before);
    },
  });

  useTellScreen(() => ({ view: { kind: 'app', id: app.id, name: app.name, shown: view, state: stateText(session.current?.modelContext) } }));

  // A new document of the app offers its tools anew.
  useEffect(() => (state !== 'connected' ? undefined : showPage({
    id: app.id, name: app.name, tools: () => session.current?.tools ?? null, state: () => session.current?.modelContext ?? null, onState: onContext,
    read: () => readPage(frame.current),
    voice: { name: app.voice?.name, tone: app.voice?.tone },
  })), [state, nonce, app.id, app.name, app.voice?.name, app.voice?.tone]);

  // Any app opened makes it the person's most recent (QAP-C7).
  const opened = useRef(onOpened);
  opened.current = onOpened;
  useEffect(() => {
    void noteAppOpened(app.id).then(() => opened.current?.());
  }, [app.id]);

  // A layout effect: the app hands over its channel once, as soon as its frame loads, and on a slow machine that was before useEffect ran.
  useLayoutEffect(() => {
    // Where a refresh or a bookmark left the person in this app — read before the app reports any move of its own.
    const startAddress = appAddressInHash(window.location.hash);
    const created = new AppHostSession({
      nonce,
      frameWindow: () => frame.current?.contentWindow ?? null,
      context: () => ({ ...readContext(themeRef.current, widthRef.current, personContext(app, roles), startAddress), voiceKey: voiceKey.current }),
      // A page shorter than its frame reads the frame's height as its own. Taken as the app's, it would hold the frame that tall
      // when the window gets smaller.
      onResize: (told) => {
        // The app may tell it before the observer below was told of that layout.
        const tall = frame.current?.clientHeight ?? 0;
        if (tall > heightRef.current) roomHeights.current.add(tall);
        if (!roomHeights.current.has(told)) setHeight(told);
      },
      onAddress: (address) => showAppAddress(app.id, address),
      onReload: () => setReloads((n) => n + 1),
      onContext: () => onContext.current?.(),
      onVoiceKey: pressedInApp,
      onStateChange: (next) => {
        if (next === 'connected') connects.current += 1;
        setState(next);
      },
      keepContext: true,
      tools: app.tools,
      dataEndpoints: app.dataEndpoints,
      // The kernel's own dialog asks — the app never sees the confirmation or the person's token.
      callTool: async (server, name, args) => {
        const ask = askToCall({
          title: t('app.tool.confirmTitle', { app: app.name }),
          confirmLabel: t('confirm.approve'),
          cancelLabel: t('confirm.reject'),
        });
        let asked = false;
        const result = await callAppTool(app.id, server, name, args, (summary, asker, expiresIn) => {
          asked = true;
          return ask(summary, asker, expiresIn);
        });
        // What was asked about changed something: a file of the page must not answer that it was done again.
        if (!asked && session.current === created) answers.current.add(name, args, result);
        return result;
      },
      // The address is shown whole, as the browser will open it — the app never writes the words around it.
      openLink: (url) => openAppLink(url, (asked) => confirmDialog(asked, {
        title: t('app.link.confirmTitle', { app: app.name }),
        confirmLabel: t('app.link.open'),
        cancelLabel: t('part.cancel'),
      })),
      saveFile,
    });
    session.current = created;
    answers.current = new PageAnswers();
    loads.current = 0;
    const onMessage = (e: MessageEvent) => created.handleWindowMessage(e);
    window.addEventListener('message', onMessage);

    const observer = new ResizeObserver((entries) => {
      const width = Math.round(entries[0].contentRect.width);
      const tall = Math.round(entries[0].contentRect.height);
      if (tall > heightRef.current) roomHeights.current.add(tall);
      if (width !== widthRef.current) {
        widthRef.current = width;
        created.contextChanged({ width });
      }
    });
    if (frame.current) observer.observe(frame.current);

    return () => {
      window.removeEventListener('message', onMessage);
      observer.disconnect();
      created.teardown();
      session.current = null;
    };
  }, [nonce]); // eslint-disable-line react-hooks/exhaustive-deps -- one session per app document; the summary is keyed by its hash

  useEffect(() => {
    session.current?.contextChanged({ theme });
  }, [theme]);

  useEffect(() => {
    session.current?.contextChanged({ voiceKey: voiceKey.current });
  }, [chosenKey]);

  async function remove() {
    const sure = await confirmDialog(t('app.delete.confirm', { name: app.name }),
      { title: t('app.delete'), confirmLabel: t('app.delete'), cancelLabel: t('part.cancel'), danger: true });
    if (!sure) return;
    try {
      await deleteApp(app.id);
    } catch (e) {
      console.error('App delete failed:', e);
      showAlert(t('app.delete.failed'), 'error');
      return;
    }
    onDeleted?.();
  }

  return (
    <section className={cx('app-screen', alone && 'app-screen--alone')} data-view={view}>
      {/* One head in every view: the voice in it goes on while the view changes. */}
      <header ref={head} className={cx('app-head', alone && 'app-head--floating', alone && controlsOpen && 'is-open', alone && pointed && 'is-pointed')}
        onPointerEnter={(e) => setPointed(e.pointerType === 'mouse')} onPointerLeave={() => setPointed(false)}>
        <AppIcon icon={app.icon} name={app.name} />
        <h2 title={app.name}>{app.name}</h2>
        {!alone && onToggleStar && (
          <Button variant="ghost" size="sm" square onClick={onToggleStar} aria-pressed={starred} data-testid="app-star"
            aria-label={t(starred ? 'app.first.remove' : 'app.first.add')} data-tooltip={t(starred ? 'app.first.remove' : 'app.first.add')}>
            <Icon name="home" fill={starred ? 'currentColor' : 'none'} />
          </Button>
        )}
        {!alone && <Menu items={appMenu(app, askable, () => void remove())} alignStart />}
        <StatusBadge tone={STATE_TONE[state]} data-testid="app-state" data-state={state} hidden={state === 'connected'}>{state}</StatusBadge>
        {!alone && files.items.length > 0 && <Menu icon="download" label={t('app.ask.share')} items={files.items} alignStart />}
        {!alone && (
          <div className="app-head-view">
            <Menu icon="maximize" label={t('app.view')} items={[
              { label: t('app.view.fill'), desc: t('app.view.fill.desc'), onSelect: () => show('fill'), testId: 'app-view-fill' },
              ...(fullscreenOffered ? [{ label: t('app.view.fullscreen'), desc: t('app.view.fullscreen.desc'), onSelect: () => show('fullscreen'), testId: 'app-view-fullscreen' }] : []),
            ]} />
          </div>
        )}
        {alone && waits > 0 && (
          <Button variant="secondary" size="sm" className="app-head-waits" onClick={() => show('normal')} data-testid="app-view-waits">
            {t('personal.notify.toCheck', { n: waits })}
          </Button>
        )}
        {alone && fullscreenOffered && (
          <Button variant="ghost" size="sm" onClick={() => show(view === 'fullscreen' ? 'fill' : 'fullscreen')} data-testid="app-view-monitor">
            <Icon name={view === 'fullscreen' ? 'minimize' : 'maximize'} />{t(view === 'fullscreen' ? 'app.view.fill' : 'app.view.fullscreen')}
          </Button>
        )}
        {alone && (
          <Button variant="ghost" size="sm" onClick={() => show('normal')} data-testid="app-view-leave">
            <Icon name="close" />{t('app.view.leave')}
          </Button>
        )}
        {alone && (
          <button type="button" className="app-head-handle" aria-label={t('app.view.controls')} aria-expanded={controlsOpen || pointed}
            onClick={() => askControls((n) => n + 1)} data-testid="app-view-handle" />
        )}
      </header>
      <iframe
        // The nonce stands behind the #, and an address that differs only there loads nothing anew.
        key={nonce}
        ref={frame}
        title={app.name}
        sandbox={SANDBOX}
        referrerPolicy="no-referrer"
        src={appFrameUrl(appsOrigin, app.bundleHash, nonce, window.location.origin, currentLang())}
        // The first load is the document we asked for; any later one is the app navigating itself away.
        onLoad={() => {
          loads.current += 1;
          if (loads.current > 1) {
            session.current?.documentChanged();
            files.closed();
          } else if (app.shipped !== true) {
            files.opened();
          }
        }}
        className={cx('app-frame', !alone && 'card')}
        // Alone it takes the room there is, and what is longer scrolls inside it.
        style={alone ? undefined : { height }}
      />
    </section>
  );
}
