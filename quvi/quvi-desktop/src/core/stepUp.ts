// The issuer's own pages, opened in the system browser and answered through the app scheme (ADR d0aw9x, ADR yd4q8m;
// control-plane adr/f8jg7e):
//
// The Tier-1 step-up — before the issuer signs a certificate for a Tier-1 host (or one whose reach row states no tier of 2
// or more, read as Tier-1 — control-plane states a tier on every internal row, so that should not happen):
//   1. `POST <issuer>/step-up {public_key, principal, host}` → `{nonce, auth_url}` — a single-use nonce the issuer binds to
//      this connection's one-off public key, the principal and the host;
//   2. the app opens `auth_url` in the system browser, as given, only when it is the issuer's own `https://` page. That
//      page logs the person in with Google for the issuer's client and then asks a WebAuthn assertion with user
//      verification (the PC's PIN or biometric) whose challenge is the nonce;
//   3. only after the assertion does the issuer hand the browser on to `quring://step-up?nonce=…&id_token=…` (the app scheme
//      the login handoff already uses), and the app takes it only for a nonce it is waiting for, once;
//   4. `POST <issuer>/sign {public_key, principal, host, id_token}` — the issuer checks the token, the nonce and the
//      assertion it recorded for it, then signs a certificate valid for 5 minutes. The app uses it for this one connection
//      and keeps nothing.
//
// Below Tier-1 the person's Google ID token comes from the issuer's login page instead (core/idToken.ts): the app opens
// `<issuer>/login?nonce=<its own nonce>` and takes `quring://issuer-login?nonce=…&id_token=…` the same way.
// quring is not on either path: it never sees the nonce, the ID token or the certificate.
import { timingSafeEqual } from "node:crypto";
import { SCHEME } from "./handoff";
import { IssueFailed } from "./issueFailed";
import { say } from "./i18n";

/** `quring://step-up?…` — the step-up's answer through the app scheme. */
export const STEP_UP_HOST = "step-up";
/** `quring://issuer-login?…` — the below-Tier-1 login's answer (core/idToken.ts). */
export const ISSUER_LOGIN_HOST = "issuer-login";

/** What the issuer answered to `/step-up`. */
export interface StepUpStart {
  nonce: string;
  authUrl: string;
}

/** The connection a step-up is for, as the person is told. */
export interface StepUpFor {
  host: string;
  principal: string;
}

/**
 * Runs one step-up and answers the ID token it brought back. `begin` asks the issuer for the nonce: called when the person
 * opens the page and not before, since the nonce is good for five minutes from then to the signing.
 */
export type StepUpLogin = (begin: () => Promise<StepUpStart>, what: StepUpFor) => Promise<string>;

/** The person closed the waiting window, or the answer did not come back. */
export class StepUpCancelled extends IssueFailed {
  constructor(message = say("stepUp.notApproved")) {
    super(message);
  }
}

/**
 * The address the system browser opens for a page the issuer named: only an `https://` address on the issuer's own origin,
 * without credentials, and as given — the issuer owns the Google leg and the WebAuthn page. Throws `IssueFailed` otherwise.
 */
export function issuerPageUrl(raw: string, issuerUrl: string): string {
  let u: URL;
  let issuer: URL;
  try {
    u = new URL(raw);
    issuer = new URL(issuerUrl);
  } catch {
    throw new IssueFailed(say("stepUp.badUrl"));
  }
  if (u.protocol !== "https:" || u.origin !== issuer.origin || u.username !== "" || u.password !== "") {
    throw new IssueFailed(say("stepUp.otherOrigin", { origin: u.origin }));
  }
  return u.href;
}

/** One answer through the app scheme. */
export interface StepUpCallback {
  nonce: string;
  idToken: string;
}

/** `quring://<host>?nonce=…&id_token=…`, or null when the address is anything else (Windows may add a slash). */
export function parseCallbackUrl(raw: string, host: string): StepUpCallback | null {
  let u: URL;
  try {
    u = new URL(raw);
  } catch {
    return null;
  }
  if (u.protocol !== SCHEME + ":" || u.hostname !== host) return null;
  if (u.pathname !== "" && u.pathname !== "/") return null;
  const nonce = u.searchParams.get("nonce");
  const idToken = u.searchParams.get("id_token");
  if (!nonce || !idToken) return null;
  return { nonce, idToken };
}

/** `quring://step-up?nonce=…&id_token=…`, or null. */
export function parseStepUpUrl(raw: string): StepUpCallback | null {
  return parseCallbackUrl(raw, STEP_UP_HOST);
}

/**
 * A JWT's claims, read without checking its signature — the issuer checks the token; the app only refuses to carry a token
 * that is not even for its own nonce or person, and reads when it expires. Null when it cannot be read.
 */
export function idTokenClaims(token: string): Record<string, unknown> | null {
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  try {
    const claims = JSON.parse(Buffer.from(parts[1]!, "base64url").toString("utf8")) as unknown;
    return claims && typeof claims === "object" && !Array.isArray(claims) ? (claims as Record<string, unknown>) : null;
  } catch {
    return null;
  }
}

/** The `nonce` claim of a JWT, or null. */
export function idTokenNonce(token: string): string | null {
  const n = idTokenClaims(token)?.["nonce"];
  return typeof n === "string" ? n : null;
}

function same(a: string, b: string): boolean {
  const x = Buffer.from(a);
  const y = Buffer.from(b);
  return x.length === y.length && timingSafeEqual(x, y);
}

/** The answers this run is waiting for: nonce → the waiting connection, in memory only. Each nonce is taken once. */
export class PendingStepUps {
  private readonly open = new Map<string, { resolve(idToken: string): void; reject(e: Error): void }>();

  /** Waits for the answer to `nonce`. `cancel` gives up (the window closed); after an answer it does nothing. */
  wait(nonce: string, cancelled: () => Error = () => new StepUpCancelled()): { promise: Promise<string>; cancel(): void } {
    let entry!: { resolve(idToken: string): void; reject(e: Error): void };
    const promise = new Promise<string>((resolve, reject) => {
      entry = { resolve, reject };
    });
    this.open.set(nonce, entry);
    return {
      promise,
      cancel: () => {
        if (this.open.get(nonce) !== entry) return;
        this.open.delete(nonce);
        entry.reject(cancelled());
      },
    };
  }

  /**
   * An answer through the app scheme: settles the wait for its nonce — with the token when the token's own nonce is that
   * nonce, otherwise with a refusal. False when nothing of this run waits for it (it is ignored).
   */
  deliver(cb: StepUpCallback): boolean {
    for (const [nonce, entry] of this.open) {
      if (!same(nonce, cb.nonce)) continue;
      this.open.delete(nonce);
      const claimed = idTokenNonce(cb.idToken);
      if (claimed === null || !same(claimed, nonce)) entry.reject(new IssueFailed(say("stepUp.otherLogin")));
      else entry.resolve(cb.idToken);
      return true;
    }
    return false;
  }

  get pending(): number {
    return this.open.size;
  }
}

/**
 * One wait for the issuer's page, which opens in the browser at the person's press only — each `press` of the same button.
 *
 * Trap: every press asks for a new nonce. The app cannot tell a page that was closed from one the issuer has ended (used,
 * refused, or lost when the issuer started again), and the address of an ended one opens on a dead end.
 */
export class IssuerPage {
  readonly answer: Promise<string>;
  private settle!: { resolve(idToken: string): void; reject(e: Error): void };
  private readonly waits: { cancel(): void }[] = [];
  /** Why the last press opened nothing. */
  private problem: Error | null = null;
  private beginning = false;
  private over = false;

  constructor(
    private readonly pending: PendingStepUps,
    private readonly begin: () => Promise<StepUpStart>,
    private readonly open: (url: string) => void,
    private readonly cancelled: () => Error,
  ) {
    this.answer = new Promise((resolve, reject) => (this.settle = { resolve, reject }));
    const end = () => {
      this.over = true;
      for (const w of this.waits) w.cancel();
    };
    this.answer.then(end, end);
  }

  /** Answers why nothing opened, for the person to press again; null otherwise. */
  async press(): Promise<string | null> {
    if (this.over || this.beginning) return null;
    this.beginning = true;
    try {
      const start = await this.begin();
      if (this.over) return null;
      // A page opened before stays waited for: the person may still finish that one.
      const w = this.pending.wait(start.nonce, this.cancelled);
      this.waits.push(w);
      w.promise.then(this.settle.resolve, this.settle.reject);
      this.problem = null;
      this.open(start.authUrl);
      return null;
    } catch (e) {
      this.problem = e instanceof Error ? e : new Error(String(e));
      return this.problem.message;
    } finally {
      this.beginning = false;
    }
  }

  /** The person gave up — for the reason the last press opened nothing, if it did not; after the answer it does nothing. */
  cancel(): void {
    this.settle.reject(this.problem ?? this.cancelled());
  }
}
