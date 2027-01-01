// Where an address goes: the app shows the server's own pages and nothing else.

export type Destination =
  | { to: "app" }
  /** The server's sign-in page: the app signs in through the system browser. `chosen` — the person signed out. */
  | { to: "signIn"; returnTo: string; chosen: boolean }
  | { to: "browser" }
  | { to: "nowhere" };

const HANDED_OVER = new Set(["https:", "http:", "mailto:", "tel:"]);

/** A path on the server to come back to; anything that could lead off it is the first screen. */
export function safeReturn(raw: string | null): string {
  if (raw === null || !raw.startsWith("/") || /^\/[/\\]/.test(raw) || /[\u0000-\u001f\\]/.test(raw)) return "/";
  return raw === "/login" || raw.startsWith("/login?") ? "/" : raw;
}

export function destinationOf(url: string, server: string): Destination {
  if (url === "about:blank") return { to: "app" };
  let u: URL;
  try {
    u = new URL(url);
  } catch {
    return { to: "nowhere" };
  }
  if (u.origin === server && (u.protocol === "https:" || u.protocol === "http:")) {
    if (u.pathname === "/login" || u.pathname === "/login/") {
      return { to: "signIn", returnTo: safeReturn(u.searchParams.get("returnTo")), chosen: u.searchParams.get("logout") === "1" };
    }
    // The consent of a registered MCP server must finish in the browser it started in: its first step sets a cookie there.
    if (u.pathname === "/api/mcp-oauth/authorize") return { to: "browser" };
    // Where the apps are downloaded: the browser puts the file in Downloads and may install it, which the app may not.
    if (u.pathname === "/native") return { to: "browser" };
    return { to: "app" };
  }
  return { to: HANDED_OVER.has(u.protocol) ? "browser" : "nowhere" };
}
