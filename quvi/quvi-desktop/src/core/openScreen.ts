// `quring://open?path=<screen>&server=<origin>`: the web's [앱에서 열기]. Anybody can make such an address, so it opens a screen of
// this app's own server and carries nothing else: no question for the input, no sign-in, nothing that is done.
import { SCHEME } from "./handoff";
import { httpOrigin } from "./origin";

const MAX_PATH = 4096;

/**
 * The console's screens. ⚠ A list of what may open, not of what may not: the server has other paths that do something when they are
 * read. A screen missing here is refused in words.
 */
const SCREEN =
  /^\/(?:$|new$|settings$|servers$|native$|apps(?:\/market)?\/?$|messages(?:\/[^/]+)?\/?$|(?:session|app)\/[^/]+\/?$|audit-log\/?$|admin\/inbox\/(?:answer|\d+)\/?$)/;

export type OpenScreen =
  | { kind: "open"; path: string }
  /** The page was on another server than this app's. */
  | { kind: "otherServer"; server: string }
  | { kind: "refused" };

/** Null when the address is not an `open` one at all. */
export function parseOpenUrl(raw: string, serverOrigin: string): OpenScreen | null {
  let u: URL;
  try {
    u = new URL(raw);
  } catch {
    return null;
  }
  if (u.protocol !== SCHEME + ":" || u.hostname !== "open") return null;
  if (u.pathname !== "" && u.pathname !== "/") return { kind: "refused" };
  const server = httpOrigin(u.searchParams.get("server") ?? "");
  const path = screenPath(u.searchParams.get("path") ?? "", serverOrigin);
  if (server === null || path === null) return { kind: "refused" };
  return server === serverOrigin ? { kind: "open", path } : { kind: "otherServer", server };
}

function screenPath(given: string, serverOrigin: string): string | null {
  // A URL parser drops tabs and line breaks and reads `\` as `/`, so what is checked would not be what was given.
  if (given.length > MAX_PATH || !/^\/(?!\/)[^\\\u0000-\u0020\u007f]*$/.test(given)) return null;
  let u: URL;
  try {
    u = new URL(serverOrigin + given);
  } catch {
    return null;
  }
  // Tested as the parser left it: `/session/../api` is `/api`.
  if (u.origin !== serverOrigin || !SCREEN.test(u.pathname)) return null;
  // `q` puts a sentence into the message box: words someone else chose, one Enter away from being sent.
  u.searchParams.delete("q");
  // Only an App keeps its place in the fragment.
  return u.pathname + u.search + (u.pathname.startsWith("/app/") ? u.hash : "");
}

/**
 * The screen to open once the person has signed in, given the login page the window reached (`loginUrl`) and the screen asked for
 * last. Null when that sign-in is not on the way to it: the person signed out, or was somewhere else.
 */
export function screenAfterSignIn(loginUrl: string, asked: string | null): string | null {
  if (asked === null) return null;
  const q = new URL(loginUrl).searchParams;
  return !q.has("logout") && q.get("returnTo") === asked.split("#")[0] ? asked : null;
}
