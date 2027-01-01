import { useEffect, useSyncExternalStore } from 'react';
import { showAlert } from '../components/Toast';
import { t } from '../i18n';
import { composerOffers } from '../session/api';
import { transcribe } from './transcribe';
import { MicDenied, openMic, type Mic } from './dictationMic';
import { loudness, PieceCutter, RATE, wav } from './dictationPieces';
import { DictationWriter } from './dictationWriter';
import { desktopShell } from './api';
import { holdsUnsent } from './unsent';

// Speaking into another program's window, for the desktop app (quvi-desktop main/dictate.ts): the app has the key and puts the text
// in, this page has the microphone and has the sound written down. Sound and text live in memory only.

/** `NativeDictateEvent` of quvi-desktop/contracts/src/native.ts. */
export type DictateEvent = { what: 'start' | 'finish' | 'cancel' | 'here' } | { what: 'taken'; taken: boolean };

export interface DictateBridge {
  key(key: string): void;
  on(cb: (e: DictateEvent) => void): void;
  level(level: number): void;
  text(said: { text: string; why?: string }): void;
}

export const DEFAULT_KEY = 'Ctrl+Alt+D';
/** Of this PC: another one may have the key taken by another program. Empty is off. */
const KEPT = 'quring.dictateElsewhere.key';

export function dictateBridge(): DictateBridge | null {
  return desktopShell()?.dictate ?? null;
}

let taken = false;
const watchers = new Set<() => void>();
const changed = () => watchers.forEach((w) => w());
const watch = (w: () => void) => { watchers.add(w); return () => void watchers.delete(w); };

export function dictateKey(): string {
  try { return localStorage.getItem(KEPT) ?? DEFAULT_KEY; } catch { return DEFAULT_KEY; }
}

export function setDictateKey(key: string): void {
  try { localStorage.setItem(KEPT, key); } catch { /* until the page is left */ }
  taken = false;
  dictateBridge()?.key(key);
  changed();
}

export function useDictateKey(): { key: string; taken: boolean } {
  return { key: useSyncExternalStore(watch, dictateKey), taken: useSyncExternalStore(watch, () => taken) };
}

const MODIFIERS = [['ctrlKey', 'Ctrl'], ['altKey', 'Alt'], ['shiftKey', 'Shift'], ['metaKey', 'Meta']] as const;

/** The pressed keys as the app takes them, or null while they are none a person can keep: a letter alone would be taken from every program. */
export function keyOf(e: Pick<KeyboardEvent, 'code' | 'ctrlKey' | 'altKey' | 'shiftKey' | 'metaKey'>): string | null {
  const key = /^(?:Key([A-Z])|Digit([0-9])|(Space|F(?:[1-9]|1[0-2])))$/.exec(e.code);
  const name = key?.[1] ?? key?.[2] ?? key?.[3];
  if (name === undefined || (!e.ctrlKey && !e.altKey && !e.metaKey && !name.startsWith('F'))) return null;
  return [...MODIFIERS.filter(([on]) => e[on]).map(([, m]) => m), name].join('+');
}

let recording = false;
function setRecording(on: boolean): void {
  if (recording === on) return;
  recording = on;
  changed();
}

/** Whether the microphone is open for another program's window: what is said now is for that window alone. */
export const speaksElsewhere = (): boolean => recording;
export const onSpeaksElsewhere = watch;

interface Recording { writer: DictationWriter; cutter: PieceCutter; mic: Promise<Mic | null>; done: () => void }

/** One dictation at a time, as the app tells: it answers each `start` once, unless it was cancelled. */
export function listenFor(bridge: DictateBridge, maxSeconds: () => Promise<number>): void {
  let now: Recording | null = null;

  const cancel = () => {
    const r = now;
    now = null;
    setRecording(false);
    if (!r) return;
    r.done();
    r.writer.drop();
    void r.mic.then((mic) => mic?.drop());
  };

  const finish = async () => {
    const r = now;
    if (!r) return;
    const mic = await r.mic;
    if (!mic || now !== r) return;
    await mic.stop();
    if (now !== r) return;
    setRecording(false);
    r.cutter.end();
    const written = await r.writer.finish();
    if (now !== r) return;
    now = null;
    r.done();
    r.writer.drop();
    bridge.text({ text: written.text, ...(written.missing > 0 ? { why: written.why ?? t('desktop.dictate.notTranscribed') } : {}) });
  };

  const start = () => {
    cancel();
    setRecording(true);
    const writer = new DictationWriter(transcribe);
    const cutter = new PieceCutter((sound) => writer.add(wav(sound)));
    const refuse = (why: string) => {
      if (now?.writer !== writer) return;
      cancel();
      bridge.text({ text: '', why });
    };
    let heard = 0;
    let most = Infinity;
    const mic = openMic((sound) => {
      cutter.push(sound);
      heard += sound.length;
      bridge.level(Math.min(1, loudness(sound) * 4));
      if (heard >= most * RATE && now?.writer === writer) void finish();
    }, () => { if (now?.writer === writer) void finish(); }).catch((e: unknown) => {
      refuse(t(e instanceof MicDenied ? 'desktop.dictate.micDenied' : 'desktop.dictate.failed'));
      return null;
    });
    // The app does not restart into an update meanwhile.
    now = { writer, cutter, mic, done: holdsUnsent(() => true) };
    maxSeconds().then((seconds) => {
      if (seconds > 0) most = seconds;
      else refuse(t('desktop.dictate.unavailable'));
    }, () => undefined);
  };

  bridge.on((e) => {
    if (e.what === 'start') start();
    else if (e.what === 'finish') void finish();
    else if (e.what === 'cancel') cancel();
    else if (e.what === 'here') showAlert(t('desktop.dictate.here'), 'info');
    else if (e.what === 'taken') {
      taken = e.taken;
      changed();
      if (taken) showAlert(t('desktop.dictate.taken', { key: dictateKey() }), 'warning', undefined, { href: '/native' });
    }
  });
}

let listening = false;

/** Names the key to the app once the person is signed in. The app forgets it with the page. */
export function useDictateElsewhere(): void {
  useEffect(() => {
    const bridge = dictateBridge();
    if (!bridge || listening) return;
    listening = true;
    listenFor(bridge, async () => (await composerOffers()).dictationMaxSeconds);
    bridge.key(dictateKey());
  }, []);
}
