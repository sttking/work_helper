// Which addresses belong to the quring server. The app shows nothing else in its window and opens nothing else from a
// notification; every other http(s) address goes to the system browser.

/** The origin of `url`, or null when it is not an http(s) address. */
export function httpOrigin(url: string): string | null {
  let u: URL;
  try {
    u = new URL(url);
  } catch {
    return null;
  }
  return u.protocol === "https:" || u.protocol === "http:" ? u.origin : null;
}

/** Whether `url` is on the server's own origin. */
export function isSameOrigin(url: string, serverOrigin: string): boolean {
  return httpOrigin(url) === serverOrigin;
}

/**
 * `url` (absolute, or a path on the server) as an absolute address on the server's origin, or null when it points
 * anywhere else. A notification's url and a window.open target go through here.
 */
export function resolveSameOrigin(url: string, serverOrigin: string): string | null {
  let u: URL;
  try {
    u = new URL(url, serverOrigin + "/");
  } catch {
    return null;
  }
  return u.origin === serverOrigin ? u.href : null;
}

/** Whether a navigation is the server's login page — the app shows its own sign-in screen instead. */
export function isLoginPage(url: string, serverOrigin: string): boolean {
  let u: URL;
  try {
    u = new URL(url);
  } catch {
    return false;
  }
  return u.origin === serverOrigin && (u.pathname === "/login" || u.pathname === "/login/");
}

/**
 * Whether a navigation starts a registered MCP server's consent on the server. The consent leaves the server's origin and
 * must come back to the browser it started in (quvi PID-I37: the start sets a cookie the callback checks), so the app opens
 * it in the system browser from its first step — never in its window, whose next step would go to the system browser alone.
 */
export function isMcpConsentStart(url: string, serverOrigin: string): boolean {
  let u: URL;
  try {
    u = new URL(url);
  } catch {
    return false;
  }
  return u.origin === serverOrigin && u.pathname === "/api/mcp-oauth/authorize";
}
