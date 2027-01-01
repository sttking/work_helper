import { useSyncExternalStore } from 'react';
import { desktopShell } from '../desktop/api';
import { HEAD_PX } from './smallView';

// The browser's small window (Document Picture-in-Picture): a second window of this page that stands above every other program. A tab has
// one at a time, and it goes when the page is closed or loaded anew. The desktop app draws a window of its own (SHL-C24).

export interface SmallWindow {
  view: Window;
  /** Nobody pressed for it: it goes again when the person comes back to the tab. */
  byItself: boolean;
}

const WIDTH = 380;
/** The browser asks over a window that opened by itself whether it may. Lower than this, its buttons are cut off. */
const ASKS_PX = 300;
const NOT_BY_ITSELF = 'quring.voice.smallWindowOff';
/** What a page says of itself and its look on `<html>`. */
const LOOKS = ['lang', 'data-theme', 'data-palette'];
/** The window is drawn without its style rather than not at all. */
const STYLED_MS = 1_000;

const listeners = new Set<() => void>();
const changed = () => listeners.forEach((l) => l());
const subscribe = (listener: () => void) => {
  listeners.add(listener);
  return () => { listeners.delete(listener); };
};

let now: SmallWindow | null = null;
let opening = false;
let height = HEAD_PX;
/** A press reached a window that had opened by itself, so the browser asks no more. It tells a page nothing of its question. */
let isAnswered = false;

/** How high the window opens. Once it stands, a browser changes its size within a press made in it and at no other time. */
export const opensWith = (px: number): void => { height = px; };

export const useSmallWindow = (): SmallWindow | null => useSyncExternalStore(subscribe, () => now);

export const canOpenSmallWindow = (): boolean => window.documentPictureInPicture !== undefined && desktopShell() === null;

/** Takes the look of this page, and goes on taking it. */
async function dress(view: Window): Promise<void> {
  const [from, to] = [document.documentElement, view.document.documentElement];
  const look = () => LOOKS.forEach((name) => {
    const value = from.getAttribute(name);
    if (value === null) to.removeAttribute(name);
    else to.setAttribute(name, value);
  });
  look();
  const watching = new MutationObserver(look);
  watching.observe(from, { attributeFilter: LOOKS });
  view.addEventListener('pagehide', () => watching.disconnect());
  const loading = [...document.querySelectorAll('link[rel="stylesheet"], style')].map((sheet) => {
    const copy = view.document.importNode(sheet, true);
    const loaded = copy.nodeName === 'LINK' ? new Promise<unknown>((resolve) => { copy.addEventListener('load', resolve); copy.addEventListener('error', resolve); }) : null;
    view.document.head.append(copy);
    return loaded;
  });
  await Promise.race([Promise.all(loading), new Promise((resolve) => { setTimeout(resolve, STYLED_MS); })]);
}

/** Only within a press, or when the browser itself asks for it. False when the browser refused. */
export async function openSmallWindow(byItself = false): Promise<boolean> {
  if (now || opening) return true;
  opening = true;
  try {
    const view = await window.documentPictureInPicture!.requestWindow({ width: WIDTH, height: byItself && !isAnswered ? Math.max(height, ASKS_PX) : height });
    if (byItself) view.addEventListener('pointerdown', () => { isAnswered = true; }, { once: true, capture: true });
    let isGone = false;
    view.addEventListener('pagehide', () => {
      isGone = true;
      if (now?.view !== view) return;
      now = null;
      changed();
    });
    await dress(view);
    if (isGone) return true;
    now = { view, byItself };
    changed();
    return true;
  } catch {
    return false;
  } finally {
    opening = false;
  }
}

export const closeSmallWindow = (): void => now?.view.close();

// Chrome closes one it had opened by itself; this holds for a browser that does not.
document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible' && now?.byItself) closeSmallWindow(); });

type OnEnter = ((details: { enterPictureInPictureReason?: string }) => void) | null;

/** False in a browser that never asks a page to open its small window. */
function onEnter(handler: OnEnter): boolean {
  try {
    navigator.mediaSession.setActionHandler('enterpictureinpicture' as MediaSessionAction, handler as MediaSessionActionHandler | null);
    return true;
  } catch {
    return false;
  }
}

let asks: boolean | undefined;
/** Whether the browser can open the window when the person goes to another tab. Chrome does so only while the page holds the microphone. */
export const canOpenByItself = (): boolean => canOpenSmallWindow() && (asks ??= onEnter(null));

/** Until the returned is called, the browser opens the window as the person goes to another tab. */
export function openByItself(): () => void {
  onEnter(({ enterPictureInPictureReason: why }) => void openSmallWindow(why !== 'useraction'));
  return () => void onEnter(null);
}

let wanted: boolean | null = null;
const wantsByItself = (): boolean => {
  try {
    return wanted ??= localStorage.getItem(NOT_BY_ITSELF) === null;
  } catch {
    return true;
  }
};

/** Kept in this browser alone: another one may have no such window. */
export const useOpensByItself = (): boolean => useSyncExternalStore(subscribe, wantsByItself);

export function setOpensByItself(on: boolean): void {
  wanted = on;
  try {
    if (on) localStorage.removeItem(NOT_BY_ITSELF);
    else localStorage.setItem(NOT_BY_ITSELF, '1');
  } catch { /* It holds until the page is closed. */ }
  changed();
}
