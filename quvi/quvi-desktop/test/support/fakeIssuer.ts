// A fake certificate issuer, with its own pages, for the tests — what control-plane's issuer is expected to do (ADR yd4q8m;
// control-plane adr/mj902e, adr/f8jg7e; the seam is docs/cp_share/deployment.md):
//   - `/step-up` makes a single-use nonce bound to the public key, principal and host, and answers its own step-up page;
//     that page (the browser, here `page`) logs in with Google and asks a WebAuthn assertion with user verification, and
//     only after it hands back `quring://step-up`; `/sign` with that `id_token` checks the nonce is this key's, unspent and
//     asserted, then signs for 5 minutes;
//   - below Tier-1, its login page hands back `quring://issuer-login` with an ID token for the app's own nonce, and `/sign`
//     with that token as the bearer checks only that it is for the issuer's client and unexpired.
// Every certificate names the person: principal and key ID are the token's `email`. The ID tokens here are unsigned — the
// app never checks a signature anyway.
import { randomBytes } from "node:crypto";
import { makeCa, type Ca } from "./ca";

export const CERT_SEC = 5 * 60;
export const PERSON = "someone@example.com";
export const CLIENT = "issuer-client";
/** Google's ID token lifetime, about an hour. */
export const TOKEN_SEC = 60 * 60;

type FetchInit = { method: string; headers: Record<string, string>; body: string };
type FetchAnswer = { ok: boolean; status: number; text(): Promise<string> };

function rawOf(publicKeyLine: string): Buffer {
  const blob = Buffer.from(publicKeyLine.split(" ")[1] ?? "", "base64");
  return blob.subarray(blob.length - 32);
}

/** An unsigned JWT with these claims — the shape of Google's ID token, nothing more. */
export function idToken(claims: Record<string, unknown>): string {
  const part = (o: unknown) => Buffer.from(JSON.stringify(o)).toString("base64url");
  return `${part({ alg: "none" })}.${part(claims)}.sig`;
}

function claimsOf(token: string): Record<string, unknown> {
  return JSON.parse(Buffer.from(token.split(".")[1] ?? "", "base64url").toString()) as Record<string, unknown>;
}

export interface FakeIssuer {
  base: string;
  ca: Ca;
  fetch(url: string, init: FetchInit): Promise<FetchAnswer>;
  /** Every request, as sent. */
  requests: { path: string; headers: Record<string, string>; body: Record<string, unknown> }[];
  /**
   * The browser on one of the issuer's pages: the address the app opened → where the issuer hands the browser on, or null
   * when it never does (the WebAuthn approval did not pass, so the person is left to close the window).
   */
  page(opened: string, opts?: { email?: string; webauthn?: boolean; tokenSec?: number }): string | null;
  /** Moves the issuer's clock (seconds). */
  now: number;
}

export function fakeIssuer(base = "https://issuer.test"): FakeIssuer {
  const ca = makeCa();
  const nonces = new Map<string, { public_key: string; principal: string; host: string; asserted: boolean; spent: boolean }>();
  const json = (status: number, body: unknown): FetchAnswer => ({ ok: status < 300, status, text: async () => JSON.stringify(body) });
  const token = (email: string, nonce: string, sec: number) =>
    idToken({ iss: "https://accounts.google.com", aud: CLIENT, email, nonce, iat: f.now, exp: f.now + sec });
  const certFor = (body: Record<string, unknown>, email: string) =>
    ca.issue(rawOf(String(body["public_key"])), [email], { after: f.now - 1, before: f.now + CERT_SEC, keyId: email });
  const f: FakeIssuer = {
    base,
    ca,
    requests: [],
    now: Math.floor(Date.now() / 1000),
    async fetch(url, init) {
      const path = url.slice(base.length);
      const body = JSON.parse(init.body) as Record<string, unknown>;
      f.requests.push({ path, headers: init.headers, body });
      if (path === "/step-up") {
        const nonce = randomBytes(24).toString("base64url");
        nonces.set(nonce, { public_key: String(body["public_key"]), principal: String(body["principal"]), host: String(body["host"]), asserted: false, spent: false });
        return json(200, { nonce, auth_url: `${base}/step-up/page?n=${nonce}` });
      }
      if (path === "/sign") {
        const stepped = body["id_token"];
        if (typeof stepped === "string") {
          const claims = claimsOf(stepped);
          const n = nonces.get(String(claims["nonce"]));
          if (!n || n.spent) return json(403, { error: "nonce unknown or spent" });
          if (n.public_key !== body["public_key"] || n.principal !== body["principal"] || n.host !== body["host"]) return json(403, { error: "nonce for another key" });
          n.spent = true;
          if (!n.asserted) return json(403, { error: "no WebAuthn assertion for this nonce" });
          return json(200, { certificate: certFor(body, String(claims["email"])) });
        }
        const bearer = /^Bearer (.+)$/.exec(init.headers["Authorization"] ?? "")?.[1];
        if (!bearer) return json(401, { error: "no identity" });
        const claims = claimsOf(bearer);
        if (claims["aud"] !== CLIENT || !(Number(claims["exp"]) > f.now)) return json(401, { error: "token refused" });
        return json(200, { certificate: certFor(body, String(claims["email"])) });
      }
      return json(404, {});
    },
    page(opened, opts = {}) {
      const u = new URL(opened);
      if (u.origin !== base) throw new Error(`not the issuer's page: ${u.origin}`);
      const email = opts.email ?? PERSON;
      if (u.pathname === "/step-up/page") {
        const nonce = u.searchParams.get("n")!;
        const n = nonces.get(nonce);
        if (!n) throw new Error("unknown step-up");
        if (opts.webauthn === false) return null; // the assertion did not pass: no redirect
        n.asserted = true;
        return `quring://step-up?nonce=${encodeURIComponent(nonce)}&id_token=${encodeURIComponent(token(email, nonce, opts.tokenSec ?? TOKEN_SEC))}`;
      }
      if (u.pathname === "/login") {
        const nonce = u.searchParams.get("nonce")!;
        return `quring://issuer-login?nonce=${encodeURIComponent(nonce)}&id_token=${encodeURIComponent(token(email, nonce, opts.tokenSec ?? TOKEN_SEC))}`;
      }
      throw new Error(`no such page: ${u.pathname}`);
    },
  };
  return f;
}
