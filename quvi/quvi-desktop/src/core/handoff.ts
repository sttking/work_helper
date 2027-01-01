// The login handoff (q-play #1555): the app opens `/native/login?client=desktop&state=<state>` in the system browser,
// the server answers `quring://auth?code=<code>&state=<state>`, and the app redeems the code only when the state is one
// it issued itself and has not used (login CSRF: a link someone else made must not log this app into their account).
// PKCE S256 (RFC 7636) binds the code to this app: another program that registered `quring://` and caught the code
// cannot redeem it without the verifier, which never leaves this process.
import { createHash, randomBytes, timingSafeEqual } from "node:crypto";
import type { SignInWay } from "./signIn";

export const SCHEME = "quring";

/** A fresh state: 32 random bytes, url-safe base64 (43 characters — the contract allows 16–128). */
export function newState(): string {
  return randomBytes(32).toString("base64url");
}

/** A PKCE verifier: 32 random bytes, url-safe base64 (43 characters, the RFC 7636 minimum is 43, maximum 128). */
export function newVerifier(): string {
  return randomBytes(32).toString("base64url");
}

/** The S256 challenge of a verifier: base64url(sha256(verifier)), without padding. */
export function challengeOf(verifier: string): string {
  return createHash("sha256").update(verifier, "ascii").digest("base64url");
}

export interface AuthCallback {
  code: string;
  state: string;
}

/**
 * The `quring://auth?code=…&state=…` address the browser hands back, or null when it is anything else. Windows may
 * append a slash after the host (`quring://auth/?…`); both are accepted.
 */
export function parseAuthUrl(raw: string): AuthCallback | null {
  let u: URL;
  try {
    u = new URL(raw);
  } catch {
    return null;
  }
  if (u.protocol !== SCHEME + ":" || u.hostname !== "auth") return null;
  if (u.pathname !== "" && u.pathname !== "/") return null;
  const code = u.searchParams.get("code");
  const state = u.searchParams.get("state");
  if (!code || !state) return null;
  return { code, state };
}

/** The first `quring://` address in a command line (Windows and Linux hand it to a second instance as an argument). */
export function findSchemeArg(argv: readonly string[]): string | null {
  return argv.find((a) => a.toLowerCase().startsWith(SCHEME + "://")) ?? null;
}

export interface Attempt {
  state: string;
  /** Sent to `/native/login`. */
  challenge: string;
}

/**
 * Where the system browser starts a login: `/native/login?client=desktop&state=…&challenge=…` on the server, which a browser signed
 * in already passes at once. `idp`: one that is not goes straight to the identity provider (`via`; a server that does not know it
 * shows its sign-in page). `signup`: the signup page, which comes back to the same address.
 */
export function loginUrl(serverOrigin: string, a: Attempt, way: SignInWay = "browser"): string {
  const url = new URL("/native/login", serverOrigin);
  url.searchParams.set("client", "desktop");
  url.searchParams.set("state", a.state);
  url.searchParams.set("challenge", a.challenge);
  if (way === "idp") url.searchParams.set("via", "idp");
  if (way !== "signup") return url.href;
  const signup = new URL("/signup", serverOrigin);
  signup.searchParams.set("returnTo", url.pathname + url.search);
  return signup.href;
}

/**
 * The login attempts this run has started and not yet finished: state → PKCE verifier, in memory only. Each state is
 * good once; a successful login retires all of them. A retired state is remembered (never its verifier) so that the
 * browser handing it back again — the page's own button after its automatic hand-off, a second tab — is told apart from
 * a login this app never started.
 */
export class HandoffStates {
  private readonly open = new Map<string, string>();
  private readonly retired = new Set<string>();

  issue(): Attempt {
    const state = newState();
    const verifier = newVerifier();
    this.open.set(state, verifier);
    return { state, challenge: challengeOf(verifier) };
  }

  /** The verifier when `state` is one of ours and unused (it is used up), otherwise null. */
  consume(state: string): string | null {
    const given = Buffer.from(state);
    for (const [s, verifier] of this.open) {
      const mine = Buffer.from(s);
      if (mine.length === given.length && timingSafeEqual(mine, given)) {
        this.open.delete(s);
        this.retired.add(s);
        return verifier;
      }
    }
    return null;
  }

  clear(): void {
    for (const s of this.open.keys()) this.retired.add(s);
    this.open.clear();
  }

  /** Whether `state` is one this run issued and has since used or retired — a repeat, not a foreign login. */
  wasRetired(state: string): boolean {
    return this.retired.has(state);
  }

  get pending(): number {
    return this.open.size;
  }
}
