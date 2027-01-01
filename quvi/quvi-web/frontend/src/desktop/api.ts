import { useEffect, useState } from 'react';
import { authFetch } from '../auth/token';
import { productId } from '../branding';
import { saveRead } from '../host/saveBlob';
import type { DictateBridge } from './dictateElsewhere';

/** The screen's address. The installed app opens it by this name when it cannot update itself. */
export const DESKTOP_PATH = '/native';

/** One installer file of a release. */
export interface AppFile {
  file: string;
  size: number;
}

/**
 * What `GET /native/versions` answers — the highest released version and its files; null where none is released. `releasePage`
 * is the page a deployment names instead of a release source: set only when there is no source, so the apps are then null.
 */
export interface AppVersions {
  desktop: { version: string; windows: AppFile | null; mac: AppFile | null } | null;
  /** The phone app; absent from an agent from before it. */
  phone?: { version: string; android: AppFile } | null;
  releasePage?: string | null;
}

/** The release page to send people to, or null — only an https address, since the screen opens it as a link. */
export function releasePageOf(v: AppVersions): string | null {
  const page = v.releasePage;
  return typeof page === 'string' && page.startsWith('https://') ? page : null;
}

/** Whether the deployment offers an app at all: a released version, or a release page to get it from. */
export function appOffered(v: AppVersions): boolean {
  return v.desktop != null || v.phone != null || releasePageOf(v) !== null;
}

/**
 * Whether the desktop app `here` has to be replaced by hand with the released one: a newer version is out and the app has not
 * received it. macOS apps that cannot replace themselves send the person to this screen for it; the page cannot tell them from
 * an app that is still receiving the version, so that one is offered the installer too until it has it.
 */
export function updateByHand(v: AppVersions, here: string, received: boolean): boolean {
  if (received || v.desktop == null || (v.desktop.windows === null && v.desktop.mac === null)) return false;
  const numbers = (version: string) => version.split(/[-+]/)[0].split('.').map(Number);
  const released = numbers(v.desktop.version);
  const running = numbers(here);
  const at = released.findIndex((n, i) => n !== running[i]);
  return at < 0 ? here.includes('-') : released[at] > running[at];
}

/** What the desktop app's preload puts on `window.quringNative`; only what this screen reads. */
interface Bridge {
  version: string;
  /** The app's own notification; pressing it brings the main window forward on `url`, hidden or not. */
  notify?(n: { title: string; body: string; url: string; tag?: string }): void;
  /** Only on the app's main window. */
  workspace?: unknown;
  /** The app's own update — absent in an app from before it, which asks in a window of its own. */
  update?: {
    /** The app restarts into it by itself while the person is away — not on macOS. */
    byItself: boolean;
    /** Calls back at once and on every change: the version waiting to go in, or null, and what keeps it out now in the person's words. */
    onWaiting(cb: (version: string | null, holds?: readonly string[]) => void): void;
    /** The update the running version came in by — null after a first install, absent in an app from before it. */
    updated?: AppUpdated | null;
    /** The app asks first when something open would end with it. */
    restart(): void;
    unsent(ask: () => boolean): void;
    /** Carries the text of the conversations' inputs over a restart: asked for just before it, given back once after it. */
    drafts?: { give(ask: () => Record<string, string>): void; take(): Record<string, string> };
  };
  /** Speaking into another program's window — only on Windows, on the app's main window. */
  dictate?: DictateBridge;
}

export interface AppUpdated {
  version: string;
  /** When it first ran on this PC, in ms. */
  at: number;
  /** What changed for the person, in the app's words. */
  changes: readonly string[];
}

/** The version of the phone app this page runs in, or null — the app adds its name to the web view's user agent. */
export function phoneAppVersion(): string | null {
  return /\bquring-mobile\/(\d+\.\d+\.\d+)\b/.exec(navigator.userAgent)?.[1] ?? null;
}

/** The new version the desktop app has received and waits to restart into, or null — always null in a browser. */
export function useAppUpdate(): { version: string; holds: readonly string[]; byItself: boolean; restart: () => void } | null {
  const [{ version, holds }, setWaiting] = useState<{ version: string | null; holds: readonly string[] }>({ version: null, holds: [] });
  useEffect(() => {
    let alive = true;
    desktopShell()?.update?.onWaiting((v, h) => { if (alive) setWaiting({ version: v, holds: h ?? [] }); });
    return () => { alive = false; };
  }, []);
  return version === null ? null : { version, holds, byItself: desktopShell()?.update?.byItself === true, restart: () => desktopShell()?.update?.restart() };
}

/**
 * The desktop app's own 원격 서버 picker (quvi-desktop `remoteDirs.pick`): it lists the servers the person may attach, browses
 * one's directories through the app and adds the choice to the conversation itself. Absent in a browser and in an app from before it.
 */
export function remotePicker(): { pick(sessionId: string): void } | null {
  const bridge = (window as { quringNative?: { remoteDirs?: { pick?: unknown } } }).quringNative;
  const pick = bridge?.remoteDirs?.pick;
  return typeof pick === 'function' ? { pick: (id: string) => pick.call(bridge!.remoteDirs, id) } : null;
}

/** The desktop app this page runs in, if any — in a plain browser there is none. */
export function desktopShell(): Bridge | null {
  return (window as { quringNative?: Bridge }).quringNative ?? null;
}

export async function versions(): Promise<AppVersions> {
  const res = await authFetch('/native/versions');
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return (await res.json()) as AppVersions;
}

/**
 * Saves one platform's installer. The access token has to ride the request's header, and a link cannot carry it, so the file is
 * fetched and saved from here — under the deployment's name: a release's own file name starts with the first one.
 */
export async function downloadInstaller(platform: 'windows' | 'mac' | 'android', name: string): Promise<void> {
  await saveRead(name.replace(/^quring(?=-)/, productId()), async () => {
    const res = await authFetch(`/native/download/${platform}`);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res.blob();
  });
}

/** The one-time code the app trades for its own session, asked for the app's PKCE challenge. */
export async function handoverCode(challenge: string): Promise<string> {
  const res = await authFetch('/api/native/login-code', {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ challenge }),
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  const body = (await res.json()) as { code?: unknown };
  if (typeof body.code !== 'string' || body.code === '') throw new Error('no code');
  return body.code;
}
