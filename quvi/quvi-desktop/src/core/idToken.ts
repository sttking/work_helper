// The person's Google ID token for the issuer, below Tier-1 (ADR yd4q8m; control-plane adr/f8jg7e Decision 4): an
// unexpired ID token for the issuer's own OAuth client is enough, so the app keeps the one it got **in memory only** — never
// on disk — and offers it for every connection until its own `exp`. Each connection still makes a new one-off key and gets
// its own 5-minute certificate. A Tier-1 connection never uses it: it takes the step-up every time (core/stepUp.ts).
//
// How the app gets it (**provisional** — control-plane adr/mj902e leaves the shape open, `docs/cp_share/deployment.md`):
// the app opens `<issuer>/login?nonce=<its own random nonce>` in the system browser; the issuer's page logs the person in
// with Google with that nonce and hands the browser on to `quring://issuer-login?nonce=…&id_token=…`. The app takes it only
// for a nonce it waits for, once, only when the token's `nonce` claim is that nonce, and only when its `email` claim is the
// person signed in to quring.
import { randomBytes } from "node:crypto";
import { SCHEME } from "./handoff";
import { ISSUER_LOGIN_PATH } from "@contracts/ssh";
import { IssueFailed } from "./issueFailed";
import type { IdentitySource } from "./issuer";
import { idTokenClaims } from "./stepUp";
import { say } from "./i18n";

/**
 * How long before its `exp` a kept token stops being offered — so that it does not expire between the app sending it and
 * the issuer checking it. A margin for the round trip, not a policy (the token's lifetime is Google's).
 */
export const EXPIRY_MARGIN_SEC = 60;

/** A fresh nonce for one login: 32 random bytes, url-safe base64. */
export function newLoginNonce(): string {
  return randomBytes(32).toString("base64url");
}

/** `<issuer>/login?nonce=…&app=…` — where the system browser starts a below-Tier-1 login; `app` is the scheme the issuer answers to. */
export function issuerLoginUrl(issuerUrl: string, nonce: string): string {
  const u = new URL(issuerUrl.replace(/\/+$/, "") + ISSUER_LOGIN_PATH);
  u.searchParams.set("nonce", nonce);
  u.searchParams.set("app", SCHEME);
  return u.href;
}

/** The token's `exp` (seconds since the epoch), or null when it has none. */
export function idTokenExpiry(token: string): number | null {
  const exp = idTokenClaims(token)?.["exp"];
  return typeof exp === "number" && Number.isFinite(exp) ? exp : null;
}

/** Why `token` is not the signed-in `person`'s — null when its `email` claim is that address. */
export function idTokenPersonProblem(token: string, person: string): string | null {
  const email = idTokenClaims(token)?.["email"];
  if (typeof email !== "string" || email.trim().toLowerCase() !== person.trim().toLowerCase()) {
    return say("idToken.otherPerson", { email: typeof email === "string" ? email : "?", person });
  }
  return null;
}

/** One login on the issuer's page: opens it and answers the ID token it brought back (main/hosts/stepUp.ts). */
export type IssuerLogin = (issuerUrl: string) => Promise<string>;

/**
 * The kept token — one, for one issuer and one person, in memory. Another issuer or person replaces it; a token past its
 * `exp` (less the margin), or one the issuer refused, is not offered again. Logins asked for at once share one browser.
 */
export class IdTokens {
  private kept: { key: string; token: string; exp: number } | null = null;
  private inFlight: { key: string; promise: Promise<string> } | null = null;

  constructor(
    private readonly login: IssuerLogin,
    private readonly now: () => number = Date.now,
  ) {}

  /** The identity for `issuerUrl` and the signed-in `person`. */
  for(issuerUrl: string, person: string): IdentitySource {
    const key = `${issuerUrl}\n${person.trim().toLowerCase()}`;
    return {
      token: () => this.token(key, issuerUrl, person),
      refused: (token) => {
        if (this.kept?.token === token) this.kept = null;
      },
    };
  }

  private async token(key: string, issuerUrl: string, person: string): Promise<string> {
    const nowSec = Math.floor(this.now() / 1000);
    if (this.kept !== null && this.kept.key === key && this.kept.exp - EXPIRY_MARGIN_SEC > nowSec) return this.kept.token;
    if (this.kept !== null && this.kept.key !== key) this.kept = null;
    if (this.inFlight?.key === key) return this.inFlight.promise;
    const promise = this.login(issuerUrl).then((token) => {
      const problem = idTokenPersonProblem(token, person);
      if (problem) throw new IssueFailed(problem);
      const exp = idTokenExpiry(token);
      // A token without `exp` is used for this connection only.
      if (exp !== null) this.kept = { key, token, exp };
      return token;
    });
    const flight = { key, promise };
    this.inFlight = flight;
    try {
      return await promise;
    } finally {
      if (this.inFlight === flight) this.inFlight = null;
    }
  }
}
