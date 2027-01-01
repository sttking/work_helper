import { useSyncExternalStore } from 'react';
import { DESKTOP_PATH, desktopShell, phoneAppVersion, releasePageOf, type AppVersions } from './api';
import { isScreenPath } from '../shell/router';
import { SECRET_CARD_PATH } from '../secretcard/path';

/** 다음부터 앱에서 열기 — a choice of this browser, not of the account: the app is on this PC. */
const CHOICE_KEY = 'quvi.openInApp';

function platform(): 'windows' | 'mac' | null {
  const ua = navigator.userAgent;
  if (/Windows NT/.test(ua)) return 'windows';
  // An iPad calls itself a Mac; no Mac has a touch screen.
  return /Macintosh/.test(ua) && !(navigator.maxTouchPoints > 1) ? 'mac' : null;
}

/** Whether this is a browser on a PC the deployment has an app for. */
export function canOpenInApp(v: AppVersions): boolean {
  const p = platform();
  if (p === null || desktopShell() !== null || phoneAppVersion() !== null) return false;
  return v.desktop?.[p] != null || releasePageOf(v) !== null;
}

/** The address that opens the screen now shown in the app, or null where the screen is not one the app opens. */
export function appAddress(): string | null {
  const { pathname, search, hash, origin } = window.location;
  if (!isScreenPath(pathname) || pathname === SECRET_CARD_PATH) return null;
  // The server too: an app connected to another one says so instead of opening the same path there.
  return `quring://open?${new URLSearchParams({ path: pathname + search + hash, server: origin })}`;
}

/** The browser tells nothing of whether an app took it. */
export function openApp(): void {
  const address = appAddress();
  if (address !== null) window.location.assign(address);
}

const listeners = new Set<() => void>();
let unkept: boolean | null = null;

export function opensInApp(): boolean {
  if (unkept !== null) return unkept;
  try {
    return window.localStorage.getItem(CHOICE_KEY) === '1';
  } catch {
    return false;
  }
}

export function setOpensInApp(on: boolean): void {
  unkept = null;
  try {
    if (on) window.localStorage.setItem(CHOICE_KEY, '1');
    else window.localStorage.removeItem(CHOICE_KEY);
  } catch {
    // A browser that keeps nothing: for this document only.
    unkept = on;
  }
  listeners.forEach((l) => l());
}

export function useOpensInApp(): boolean {
  return useSyncExternalStore((l) => {
    listeners.add(l);
    return () => listeners.delete(l);
  }, opensInApp);
}

let arrived = false;

/**
 * Whether the person has just come to this page from outside, with the choice on. True once per document at most. A reload, a step
 * back and a page this site opened itself stay here: they are already using the browser.
 */
export function arrivesForApp(): boolean {
  if (arrived) return false;
  arrived = true;
  const entry = performance.getEntriesByType?.('navigation')[0] as PerformanceNavigationTiming | undefined;
  return opensInApp() && window.location.pathname !== DESKTOP_PATH && entry?.type === 'navigate' && !fromHere(document.referrer);
}

function fromHere(referrer: string): boolean {
  if (referrer === '') return false;
  const from = new URL(referrer);
  // The sign-in stood between the link and this page.
  return from.origin === window.location.origin && from.pathname !== '/login';
}

/** Only for tests: the next call of {@link arrivesForApp} is a new document's. */
export function arriveAnew(): void {
  arrived = false;
}
