// The quring server this app opens: one origin, kept on the phone, the build's own until the person writes another.

/** What a build without QUVI_SERVER_URL carries. Never opened: the app asks for the address instead. */
export const PLACEHOLDER_SERVER = "https://quring.example";

const LOOPBACK = new Set(["localhost", "127.0.0.1"]);

/**
 * The origin of what the person typed (`quring.example`, `https://quring.example/new`), or null when it is not one the app
 * opens. Plain http is refused — the sign-in session would cross the network readable — but for this phone itself.
 */
export function serverOrigin(typed: string): string | null {
  const text = typed.trim();
  if (text === "" || /\s/.test(text)) return null;
  let u: URL;
  try {
    u = new URL(/^[a-z][a-z0-9+.-]*:\/\//i.test(text) ? text : `https://${text}`);
  } catch {
    return null;
  }
  if (u.username !== "" || u.password !== "" || u.hostname === "") return null;
  if (u.protocol === "https:") return u.origin;
  return u.protocol === "http:" && LOOPBACK.has(u.hostname) ? u.origin : null;
}
