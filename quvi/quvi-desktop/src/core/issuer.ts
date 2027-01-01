// The SSH certificate issuer, as the app sees it (ADR d0aw9x, ADR yd4q8m; control-plane adr/mj902e, adr/f8jg7e): quring
// only says where it is and who is signed in (`GET /native/ssh-issuer`); the app asks it directly, with the person's own
// Google ID token, for a 5-minute certificate for each connection's one-off key:
//   - below Tier-1: `POST <url>/sign {public_key, principal, host}` with `Authorization: Bearer <id_token>` — an unexpired
//     ID token for the issuer's client, kept in memory and reused until its `exp` (core/idToken.ts);
//   - Tier-1: first `POST <url>/step-up` and the issuer's own step-up page (core/stepUp.ts), then `/sign` with that step-up's
//     `id_token` in the body and no bearer — every connection.
// The certificate names the person (key ID = the person's address the server reports); the app uses it only when it
// certifies this connection's key, is valid now and its key ID is the signed-in person (`certificateProblem`).
import type { CertSignRequest, CertSignResponse, StepUpRequest } from "@contracts/ssh";
import { SCHEME } from "./handoff";
import { IssueFailed } from "./issueFailed";
import { certificateProblem, parseCertificate } from "./sshCert";
import type { OneOffKey } from "./sshKey";
import { issuerPageUrl, type StepUpLogin, type StepUpStart } from "./stepUp";
import { say } from "./i18n";

export { IssueFailed };

export interface CertIssuer {
  /**
   * A certificate line for `publicKey`, logging in as `principal`, on control-plane's host `host`. With `idToken` (Tier-1)
   * the step-up's ID token is the identity; without it, the person's below-Tier-1 ID token as a bearer.
   */
  issue(publicKey: string, principal: string, host: string, idToken?: string): Promise<string>;
  /** A Tier-1 connection's first call: a nonce bound to this key, principal and host, and the issuer's page to open. */
  stepUp(publicKey: string, principal: string, host: string): Promise<StepUpStart>;
}

/** The person's Google ID token for the issuer's own client, below Tier-1 (core/idToken.ts). */
export interface IdentitySource {
  /** An unexpired ID token for the signed-in person — from memory, or a new login on the issuer's page. */
  token(): Promise<string>;
  /** The issuer refused `token` as an identity (HTTP 401): it is not offered again. */
  refused(token: string): void;
}

/** The deployment has no SSH certificate issuer: nothing that needs a certificate is connected. */
export const noIssuer = () => say("issuer.none");

/**
 * `GET /native/ssh-issuer`'s body: the issuer's plain https URL and the signed-in person's address. `url: null` is a
 * deployment without an issuer ({@link noIssuer}); anything else malformed is a quring that does not tell the app an
 * issuer (an older server). The connection is not tried either way.
 */
export function parseIssuerAnswer(body: unknown): { url: string; email: string } {
  const o = (body && typeof body === "object" ? body : {}) as Record<string, unknown>;
  if (o["url"] === null) throw new IssueFailed(noIssuer());
  const url = typeof o["url"] === "string" ? o["url"].trim() : "";
  const email = typeof o["email"] === "string" ? o["email"].trim() : "";
  const refused = new IssueFailed(say("issuer.unknown"));
  if (url === "" || !/^[^\s@]+@[^\s@]+$/.test(email)) throw refused;
  let u: URL;
  try {
    u = new URL(url);
  } catch {
    throw refused;
  }
  if (u.protocol !== "https:" || u.username !== "" || u.password !== "" || u.search !== "" || u.hash !== "") throw refused;
  return { url: u.href.replace(/\/+$/, ""), email };
}

/** `fetch` as the issuer calls use it (a test passes a fake). */
export type IssuerFetch = (url: string, init: { method: string; headers: Record<string, string>; body: string }) => Promise<{ ok: boolean; status: number; text(): Promise<string> }>;

/** A nonce as the app accepts it: 16–256 URL-safe characters. */
const NONCE = /^[A-Za-z0-9_-]{16,256}$/;

/** `/step-up`'s body: `{nonce, auth_url}`, `auth_url` on the issuer's own https origin. Throws `IssueFailed` on anything else. */
export function parseStepUpAnswer(body: unknown, issuerUrl: string): StepUpStart {
  const o = (body && typeof body === "object" ? body : {}) as Record<string, unknown>;
  const nonce = o["nonce"];
  const authUrl = o["auth_url"];
  if (typeof nonce !== "string" || !NONCE.test(nonce) || typeof authUrl !== "string") {
    throw new IssueFailed(say("issuer.badApproval"));
  }
  return { nonce, authUrl: issuerPageUrl(authUrl, issuerUrl) };
}

/** The issuer over HTTP, in the seam's shape (`docs/cp_share/deployment.md`). */
export class HttpIssuer implements CertIssuer {
  constructor(
    private readonly url: string,
    private readonly identity: IdentitySource,
    private readonly fetchFn: IssuerFetch = (u, i) => fetch(u, i),
  ) {}

  async issue(publicKey: string, principal: string, host: string, idToken?: string): Promise<string> {
    // Tier-1: the step-up's ID token is the identity, in the body; no bearer is asked for.
    const bearer = idToken === undefined ? await this.identity.token() : null;
    const headers: Record<string, string> = bearer === null ? {} : { Authorization: `Bearer ${bearer}` };
    const body: CertSignRequest = { public_key: publicKey, principal, host, ...(idToken === undefined ? {} : { id_token: idToken }) };
    const v = await this.post<Partial<CertSignResponse>>("/sign", body, headers, say("issuer.noCertificate", { principal, host }), (status) => {
      if (status === 401 && bearer !== null) this.identity.refused(bearer);
    });
    if (typeof v.certificate !== "string") throw new IssueFailed(say("issuer.emptyAnswer"));
    return v.certificate;
  }

  async stepUp(publicKey: string, principal: string, host: string): Promise<StepUpStart> {
    const body: StepUpRequest = { public_key: publicKey, principal, host, app: SCHEME };
    return parseStepUpAnswer(await this.post<unknown>("/step-up", body, {}, say("issuer.noApproval", { principal, host })), this.url);
  }

  private post<T>(path: string, body: unknown, headers: Record<string, string>, refused: string, onRefused?: (status: number) => void): Promise<T> {
    return postToIssuer<T>(this.fetchFn, this.url, path, body, headers, refused, onRefused);
  }
}

/**
 * One JSON POST to the issuer (`/sign`, `/step-up`). A refusal says the status and the issuer's own `error`
 * line when it gave one; `onRefused` hears the status first (a 401 drops the bearer it was sent with).
 */
export async function postToIssuer<T>(
  fetchFn: IssuerFetch,
  url: string,
  path: string,
  body: unknown,
  headers: Record<string, string>,
  refused: string,
  onRefused: (status: number) => void = () => undefined,
): Promise<T> {
  let res;
  try {
    res = await fetchFn(`${url}${path}`, {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "application/json", ...headers },
      body: JSON.stringify(body),
    });
  } catch (e) {
    throw new IssueFailed(say("issuer.unreachable", { error: e instanceof Error ? e.message : String(e) }));
  }
  const text = await res.text();
  if (!res.ok) {
    onRefused(res.status);
    const reason = issuerReason(text);
    throw new IssueFailed(say("issuer.refused", { refused, status: res.status, reason: reason ? `: ${reason}` : "" }));
  }
  try {
    return JSON.parse(text) as T;
  } catch {
    throw new IssueFailed(say("issuer.unreadable"));
  }
}

/** The issuer's `{"error": "…"}` line, one line of at most 200 characters, or null. */
function issuerReason(text: string): string | null {
  try {
    const v = (JSON.parse(text) as Record<string, unknown> | null)?.["error"];
    return typeof v === "string" && v.trim() !== "" ? v.replace(/\s+/g, " ").trim().slice(0, 200) : null;
  } catch {
    return null;
  }
}

/**
 * A certificate for `key` as `principal` on `host`, checked before it is used: for this key, valid now, and its key ID is
 * `person` (the signed-in person's address — the certificate names the person, not the account). With `stepUp` (a Tier-1
 * host's own leg) the issuer's step-up page comes first and the certificate is asked with its ID token — every time:
 * nothing of it is kept for another connection.
 */
export async function certify(
  issuer: CertIssuer,
  key: OneOffKey,
  principal: string,
  host: string,
  person: string,
  stepUp?: StepUpLogin,
  now = Date.now,
): Promise<string> {
  let idToken: string | undefined;
  if (stepUp) {
    idToken = await stepUp(() => issuer.stepUp(key.publicKey, principal, host), { host, principal });
  }
  const line = await issuer.issue(key.publicKey, principal, host, idToken);
  let problem: string | null;
  try {
    problem = certificateProblem(parseCertificate(line), key.raw, person, now());
  } catch (e) {
    problem = e instanceof Error ? e.message : String(e);
  }
  if (problem) throw new IssueFailed(problem);
  return line.trim();
}
