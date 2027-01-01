// The sign-in handed over by the system browser: the app opens `/native/login?client=desktop&state=…&challenge=…`, the browser
// comes back on `quring://auth?code=…&state=…`, and the code is traded with the PKCE verifier at `POST /native/session`.
// `client=desktop` is the server's name for an installed app; its page refuses any other.

export const SCHEME = "quring";
export const AUTH_CALLBACK = `${SCHEME}://auth`;

export interface Attempt {
  state: string;
  verifier: string;
  server: string;
  startedAt: number;
}

/**
 * Kept on the phone, unlike the desktop app's: the system may end the app while the browser is in front, and the answer then
 * starts it anew. `retired` are states already used — a launch from the recent apps may deliver the same link again.
 */
export interface Attempts {
  open: Attempt[];
  retired: string[];
}

export const NO_ATTEMPTS: Attempts = { open: [], retired: [] };

const LIFE_MS = 15 * 60_000;
const OPEN_MAX = 5;
const RETIRED_MAX = 20;

export function base64Url(base64: string): string {
  return base64.replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

export function loginUrl(server: string, state: string, challenge: string): string {
  return `${server}/native/login?client=desktop&state=${encodeURIComponent(state)}&challenge=${encodeURIComponent(challenge)}`;
}

export function parseCallback(raw: string): { code: string; state: string } | null {
  const m = /^quring:\/\/auth\/?\?([^#]*)/i.exec(raw);
  if (m === null) return null;
  const q = new URLSearchParams(m[1]);
  const code = q.get("code");
  const state = q.get("state");
  return code && state ? { code, state } : null;
}

export function begun(a: Attempts, attempt: Attempt): Attempts {
  const live = a.open.filter((o) => attempt.startedAt - o.startedAt < LIFE_MS);
  return { open: [...live, attempt].slice(-OPEN_MAX), retired: a.retired };
}

export type Taken =
  | { kind: "ours"; attempt: Attempt; left: Attempts }
  /** Used before, by this app: nothing to do, and nothing to warn of. */
  | { kind: "repeat" }
  /** Not started by this app — someone else's link must not sign this phone into their account. */
  | { kind: "foreign" };

export function take(a: Attempts, state: string, server: string, now: number): Taken {
  if (a.retired.includes(state)) return { kind: "repeat" };
  const attempt = a.open.find((o) => o.state === state);
  if (attempt === undefined || attempt.server !== server || now - attempt.startedAt >= LIFE_MS) return { kind: "foreign" };
  return { kind: "ours", attempt, left: { open: a.open.filter((o) => o !== attempt), retired: [...a.retired, state].slice(-RETIRED_MAX) } };
}

/** Signed in: every other attempt is over, and its late answer is a repeat. */
export function finished(a: Attempts): Attempts {
  return { open: [], retired: [...a.retired, ...a.open.map((o) => o.state)].slice(-RETIRED_MAX) };
}

export function readAttempts(raw: string | null): Attempts {
  if (raw === null) return NO_ATTEMPTS;
  try {
    const v = JSON.parse(raw) as Partial<Attempts>;
    const open = (Array.isArray(v.open) ? v.open : []).filter((o) =>
      typeof o?.state === "string" && typeof o.verifier === "string" && typeof o.server === "string" && typeof o.startedAt === "number");
    return { open, retired: (Array.isArray(v.retired) ? v.retired : []).filter((s) => typeof s === "string") };
  } catch {
    return NO_ATTEMPTS;
  }
}
