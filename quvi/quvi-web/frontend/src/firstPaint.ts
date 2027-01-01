import { desktopShell } from './desktop/api';
import { currentLang } from './i18n';
import type { SettingsResponse } from './settings/api';

/** Must match quring-web's `FirstPaintFilter.KEPT_COOKIE`. */
const COOKIE = 'quring_first_paint';
const YEAR_SECONDS = 31_536_000;

/**
 * Keeps the person's screen language and theme where a page request carries them. The sign-in session's cookie rides `/api` only and the
 * access token lives in this page's memory, so the server that bakes the first response cannot tell whose page it draws. The account
 * stays the source: this is a copy of what it last answered.
 *
 * An installed desktop app before 0.5.0 keeps none, and one kept before is removed: it sends this cookie in place of its sign-in on the
 * calls it makes itself, so the server takes it for signed out.
 *
 * @returns whether this page was painted in another language and only now left the next one the right one. Only the first answer says
 * so: where the cookie does not stay, or the server does not know the language, a page that opens itself again would never stop.
 */
export function keepFirstPaint(applied: SettingsResponse['applied'] | undefined): boolean {
  const shell = desktopShell();
  if (shell !== null && !sendsItsOwnSignIn(shell.version)) {
    document.cookie = `${COOKIE}=; Path=/; Max-Age=0`;
    return false;
  }
  if (!applied?.language || !applied.theme) return false;
  const before = keptLanguage();
  const secure = window.location.protocol === 'https:' ? '; Secure' : '';
  document.cookie = `${COOKIE}=${applied.language}.${applied.theme}; Path=/; Max-Age=${YEAR_SECONDS}; SameSite=Lax${secure}`;
  return applied.language !== currentLang() && before !== applied.language && keptLanguage() === applied.language;
}

const keptLanguage = () => new RegExp(`(?:^|; )${COOKIE}=([^.;]*)`).exec(document.cookie)?.[1];

function sendsItsOwnSignIn(version: unknown): boolean {
  const [, major, minor] = /^(\d+)\.(\d+)\./.exec(String(version)) ?? [];
  return Number(major) > 0 || Number(minor) >= 5;
}
