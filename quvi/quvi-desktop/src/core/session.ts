// How the sign-in session travels. No Electron here, so the main process and the tests share it.

/**
 * The sign-in session's cookie. It is set for `/api` only, so a browser — and this window's own cookie jar — never sends it to any
 * other path: a call outside `/api` (the update feed, the relay socket) carries it by hand ({@link cookieHeader}).
 */
export const SESSION_COOKIE = "quvi_login";
export const SESSION_COOKIE_PATH = "/api/";

/** The one call outside `/api` whose answer sets the cookie. */
export const SESSION_REDEEM_PATH = "/native/session";

/** The `Cookie` header that carries the sign-in session by hand. */
export function cookieHeader(value: string): string {
  return `${SESSION_COOKIE}=${value}`;
}
