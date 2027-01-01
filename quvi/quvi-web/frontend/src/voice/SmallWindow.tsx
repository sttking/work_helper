import { useEffect, useLayoutEffect, useRef, useState, useSyncExternalStore } from 'react';
import { createPortal } from 'react-dom';
import { Icon } from '../components/Icon';
import { onAlert } from '../components/Toast';
import { t } from '../i18n';
import { sessionPath } from '../session/SessionList';
import type { SessionSummary } from '../session/types';
import { doingText, workStateOf } from '../session/WorkLine';
import { navigate } from '../shell/router';
import { formatTimestamp } from '../time';
import { keysOf, nativeVoice, NO_KEY, type NativeShown, type NativeVoice } from './key';
import { useMyWork, type MyWork } from './myWork';
import type { OrbState } from './orb';
import { canOpenSmallWindow, opensWith, useSmallWindow } from './pip';
import type { Press } from './press';
import { heightOf, MOST_RUNNING, smallView, type SmallDoes, type SmallShown, type SmallView } from './smallView';
import type { Captions, Hearing } from './talk';
import { Orb } from './VoicePanel';
import './small-window.css';

const ALERT_MS = 6_000;

export interface SmallWindowProps {
  /** What the logo shows; null while the voice is off. */
  orb: OrbState | null;
  words: string;
  captions: Captions;
  hearing: Hearing;
  level: () => number;
  /** What a tap of the logo does now. */
  label: string;
  isMicClosed: boolean;
  /** The logo's own press: a tap, or held to speak. */
  press: Press;
  /** The key that calls the voice, or `off`. */
  voiceKey: string;
  onTap: () => void;
  onEnd: () => void;
  /** What the desktop app's window is told beside the view; null while it is to show nothing. */
  inApp: Omit<NativeShown, 'view'> | null;
}

/** What the voice does and what the person's agents do, above every other program: in the browser's small window, or in the desktop app's. */
export function SmallWindow(props: SmallWindowProps) {
  const small = useSmallWindow();
  const native = nativeVoice();
  const isInApp = native !== undefined && props.inApp !== null;
  const isAway = useIsAway();
  // Read before it opens too: only then is it known how high it is to be.
  const work = useMyWork(small !== null || isInApp || (props.orb !== null && canOpenSmallWindow()), small !== null || (isInApp && isAway));
  const lines = linesOf(work);
  const height = heightOf(lines);
  useEffect(() => opensWith(height), [height]);
  if (native) return <InApp native={native} work={work} lines={lines} {...props} />;
  return small && <Shown view={small.view} work={work} lines={lines} {...props} />;
}

const onFocusMoves = (moved: () => void) => {
  window.addEventListener('focus', moved);
  window.addEventListener('blur', moved);
  return () => {
    window.removeEventListener('focus', moved);
    window.removeEventListener('blur', moved);
  };
};
/** The person is in another window. */
const useIsAway = (): boolean => useSyncExternalStore(onFocusMoves, () => !document.hasFocus());

/** Takes the person to the tab, and there to `path`. Within a press only: a browser lets no window come forward by itself. */
function goBack(path?: string) {
  window.focus();
  if (path) navigate(path);
}

const titleOf = (row: SessionSummary) => (row.defaultChat ? t('shell.defaultChat') : row.title?.trim() || row.task?.trim() || t('session.untitled'));
const NOT_DONE = { failed: 'work.failed', interrupted: 'work.stopped' } as const;

type Lines = Pick<SmallShown, 'waits' | 'running' | 'runningFew' | 'more' | 'ended'>;

/** What waits for the person first, then what runs, then the one that ended last. */
function linesOf(work: MyWork | null): Lines {
  const { waits = null, running = [], ended: [last] = [] } = work ?? {};
  const over = running.length - MOST_RUNNING;
  const state = last && workStateOf(last);
  const when = last ? formatTimestamp(last.endedAt ?? last.updatedAt) : '';
  return {
    waits: waits && { text: waits.first.text, note: t(`voice.window.${waits.kind}`, { count: waits.count }), few: t(`voice.window.${waits.kind}.few`, { count: waits.count }) },
    running: running.slice(0, MOST_RUNNING).map((row) => ({ id: row.id, title: titleOf(row), doing: doingText(row.doing), since: row.startedAt })),
    runningFew: t('voice.window.running.few', { count: running.length }),
    more: over > 0 ? t('voice.window.more', { count: over }) : '',
    ended: last ? { id: last.id, title: titleOf(last), when: state === 'failed' || state === 'interrupted' ? `${t(NOT_DONE[state])} · ${when}` : when, isFailed: state === 'failed' } : null,
  };
}

type Drawn = SmallWindowProps & { work: MyWork | null; lines: Lines };

function viewOf({ lines, orb, words, captions, hearing: { unsure, held }, label, isMicClosed }: Drawn, alert: string | null): SmallShown {
  const isOn = orb !== null;
  return {
    ...lines, words, isOn, logo: label, mic: { label, isClosed: isMicClosed }, end: isOn ? t('voice.stop') : null,
    alert: alert ?? '', person: unsure || captions.person, model: captions.model, isUnsure: unsure !== '' && !held, isPersonLast: unsure !== '',
  };
}

const waitsAt = (work: MyWork | null) => (work?.waits ? sessionPath(work.waits.first.sessionId) : null);

/** The app draws it (quvi-desktop `renderer/voice.ts`), brings the main window forward for a pressed line and tells which one it was. */
function InApp({ native, ...props }: Drawn & { native: NativeVoice }) {
  const alert = useAlert();
  const { inApp, work } = props;
  const shown = JSON.stringify(inApp && { ...inApp, view: { ...viewOf(props, alert), open: t('voice.window.console') } });
  useEffect(() => native.show(JSON.parse(shown) as NativeShown | null), [shown]);
  const waits = useRef<string | null>(null);
  waits.current = waitsAt(work);
  const isGone = useRef(false);
  useEffect(() => {
    isGone.current = false;
    native.on((e) => {
      if (isGone.current) return;
      if (e.what === 'work') navigate(sessionPath(e.work));
      else if (e.what === 'waits' && waits.current) navigate(waits.current);
    });
    return () => { isGone.current = true; };
  }, []);
  return null;
}

function Shown({ view, ...props }: Drawn & { view: Window }) {
  const { work, orb, level, press, voiceKey, onTap, onEnd } = props;
  const alert = useAlert();
  const isOn = orb !== null;
  useKeys(view, voiceKey, press, isOn ? onEnd : null);

  const does = useRef<SmallDoes>(null as never);
  does.current = {
    press: (what) => (what === 'mic' ? onTap() : onEnd()),
    // A card is answered where it stands whole, never here (QRG-I4).
    go: (to) => {
      if (to !== 'waits') goBack(to ? sessionPath(to.work) : undefined);
      else {
        const path = waitsAt(work);
        if (path) goBack(path);
      }
    },
    grow: (px) => {
      try {
        view.resizeBy(0, px);
      } catch { /* The browser keeps the size: the head goes on saying how much there is. */ }
    },
  };
  const tap = useRef(onTap);
  tap.current = onTap;
  const [drawn, setDrawn] = useState<SmallView | null>(null);
  useLayoutEffect(() => {
    const now = smallView(view.document, { press: (what) => does.current.press(what), go: (to) => does.current.go(to), grow: (px) => does.current.grow(px) });
    const { logo } = now;
    logo.addEventListener('pointerdown', (e) => {
      if (e.button !== 0) return;
      logo.setPointerCapture?.(e.pointerId);
      press.down();
    });
    logo.addEventListener('pointerup', () => press.up());
    logo.addEventListener('pointercancel', () => press.cancel());
    logo.addEventListener('contextmenu', (e) => e.preventDefault());
    // A press from the keyboard or an assistive tool has no pointer.
    logo.addEventListener('click', (e) => { if (e.detail === 0) tap.current(); });
    view.document.body.append(now.root);
    setDrawn(now);
    return () => now.close();
  }, [view, press]);

  useLayoutEffect(() => drawn?.show(viewOf(props, alert)));
  return drawn && createPortal(orb ? <Orb state={orb} level={level} /> : <Icon name="audioLines" />, drawn.logo);
}

/** The last thing that went wrong, for a while: its toast stands in the tab, which the person does not see. */
function useAlert(): string | null {
  const [alert, setAlert] = useState<{ text: string } | null>(null);
  useEffect(() => onAlert((text, _type, urgent) => { if (urgent) setAlert({ text }); }), []);
  useEffect(() => {
    if (!alert) return undefined;
    const timer = setTimeout(() => setAlert(null), ALERT_MS);
    return () => clearTimeout(timer);
  }, [alert]);
  return alert && alert.text;
}

/** While the small window has the keyboard, the voice's key and Esc do there what they do in the tab. */
function useKeys(view: Window, voiceKey: string, press: Press, onEnd: (() => void) | null): void {
  const end = useRef(onEnd);
  end.current = onEnd;
  useEffect(() => {
    let down = '';
    const onDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !e.isComposing && end.current) {
        e.preventDefault();
        end.current();
        return;
      }
      if (voiceKey === NO_KEY || keysOf(e) !== voiceKey) return;
      e.preventDefault();
      if (e.repeat || down) return;
      down = e.code;
      press.down();
    };
    const onUp = (e: KeyboardEvent) => {
      if (e.code !== down) return;
      down = '';
      e.preventDefault();
      press.up();
    };
    // It may be let go where this window does not learn of it.
    const away = () => {
      if (!down) return;
      down = '';
      press.cancel();
    };
    view.addEventListener('keydown', onDown, true);
    view.addEventListener('keyup', onUp, true);
    view.addEventListener('blur', away);
    view.addEventListener('pagehide', away);
    return () => {
      view.removeEventListener('keydown', onDown, true);
      view.removeEventListener('keyup', onUp, true);
      view.removeEventListener('blur', away);
      view.removeEventListener('pagehide', away);
      away();
    };
  }, [view, voiceKey, press]);
}
