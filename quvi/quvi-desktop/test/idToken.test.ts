import { describe, expect, it } from "vitest";
import { EXPIRY_MARGIN_SEC, IdTokens, idTokenExpiry, issuerLoginUrl, newLoginNonce } from "../src/core/idToken";
import { certify, HttpIssuer, IssueFailed } from "../src/core/issuer";
import { parseCertificate } from "../src/core/sshCert";
import { generateOneOffKey } from "../src/core/sshKey";
import { ISSUER_LOGIN_HOST, parseCallbackUrl, PendingStepUps } from "../src/core/stepUp";
import { fakeIssuer, idToken, PERSON, TOKEN_SEC, type FakeIssuer } from "./support/fakeIssuer";

// Purpose (ADR yd4q8m; control-plane adr/f8jg7e Decision 4): below Tier-1 an unexpired Google ID token for the issuer's own
// client is enough. The app gets it from the issuer's login page (provisional shape) and keeps it in memory only, offering
// it for every connection until its `exp`; each connection still makes its own one-off key and gets its own certificate.

/** The app's side of the issuer login, as main/hosts/stepUp.ts wires it, with the fake issuer's page as the browser. */
function app(issuer: FakeIssuer, browser: (opened: string) => string | null = (u) => issuer.page(u)) {
  const pending = new PendingStepUps();
  const opened: string[] = [];
  const tokens = new IdTokens(async (issuerUrl) => {
    const nonce = newLoginNonce();
    const url = issuerLoginUrl(issuerUrl, nonce);
    opened.push(url);
    const w = pending.wait(nonce);
    setTimeout(() => {
      const back = browser(url);
      if (back === null) return w.cancel();
      pending.deliver(parseCallbackUrl(back, ISSUER_LOGIN_HOST)!);
    });
    return w.promise;
  }, () => issuer.now * 1000);
  return { opened, tokens, http: new HttpIssuer(issuer.base, tokens.for(issuer.base, PERSON), (u, i) => issuer.fetch(u, i)) };
}

describe("the below-Tier-1 ID token", () => {
  it("★ one login on the issuer's page, then the same token for each connection until it expires — a new key and certificate each time", async () => {
    const issuer = fakeIssuer();
    const a = app(issuer);
    const k1 = generateOneOffKey();
    const k2 = generateOneOffKey();
    const c1 = parseCertificate(await certify(a.http, k1, "user1", "quring", PERSON));
    const c2 = parseCertificate(await certify(a.http, k2, "user1", "kite", PERSON));
    expect(a.opened).toHaveLength(1);
    expect(new URL(a.opened[0]!).origin + new URL(a.opened[0]!).pathname).toBe(`${issuer.base}/login`);
    const [s1, s2] = issuer.requests;
    expect(s1!.headers["Authorization"]).toMatch(/^Bearer /);
    expect(s2!.headers["Authorization"]).toBe(s1!.headers["Authorization"]);
    expect(s1!.body).not.toHaveProperty("id_token");
    expect(c1.key.equals(k1.raw) && c2.key.equals(k2.raw)).toBe(true);
    expect([c1.keyId, c2.keyId]).toEqual([PERSON, PERSON]);

    // Close to its `exp` it is no longer offered: the next connection logs in again.
    issuer.now += TOKEN_SEC - EXPIRY_MARGIN_SEC;
    await certify(a.http, generateOneOffKey(), "user1", "quring", PERSON, undefined, () => issuer.now * 1000);
    expect(a.opened).toHaveLength(2);
  });

  it("connections asked at once share one login", async () => {
    const issuer = fakeIssuer();
    const a = app(issuer);
    await Promise.all([1, 2, 3].map(() => certify(a.http, generateOneOffKey(), "user1", "quring", PERSON)));
    expect(a.opened).toHaveLength(1);
  });

  it("refuses a login at the issuer as another account than the one signed in to quring, and keeps nothing of it", async () => {
    const issuer = fakeIssuer();
    const a = app(issuer, (u) => issuer.page(u, { email: "other@example.com" }));
    await expect(certify(a.http, generateOneOffKey(), "user1", "quring", PERSON)).rejects.toThrow(/QUVI에 로그인한 계정\(someone@example.com\)과 달라요/);
    await expect(certify(a.http, generateOneOffKey(), "user1", "quring", PERSON)).rejects.toBeInstanceOf(IssueFailed);
    expect(a.opened).toHaveLength(2);
    expect(issuer.requests).toEqual([]);
  });

  it("a token the issuer refuses (401) is dropped; another person or issuer gets a login of its own", async () => {
    let n = 0;
    const tokens = new IdTokens(async () => idToken({ email: PERSON, exp: Math.floor(Date.now() / 1000) + 3600, n: ++n }));
    const mine = tokens.for("https://issuer.test", PERSON);
    const first = await mine.token();
    expect(await mine.token()).toBe(first);
    mine.refused(first);
    const second = await mine.token();
    expect(second).not.toBe(first);
    await expect(tokens.for("https://issuer.test", "other@example.com").token()).rejects.toThrow(/달라요/);
    expect(n).toBe(3);
    // The other person's attempt replaced nothing worth keeping: mine logs in again rather than mixing the two.
    expect(await mine.token()).not.toBe(second);
  });

  it("a token without exp serves the one connection it was got for", async () => {
    let n = 0;
    const tokens = new IdTokens(async () => idToken({ email: PERSON, n: ++n }));
    const mine = tokens.for("https://issuer.test", PERSON);
    await mine.token();
    await mine.token();
    expect(n).toBe(2);
    expect(idTokenExpiry(idToken({ exp: 5 }))).toBe(5);
    expect(idTokenExpiry(idToken({}))).toBeNull();
  });

  it("the login page is the issuer's /login with the app's own nonce", () => {
    const nonce = newLoginNonce();
    expect(nonce).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(issuerLoginUrl("https://issuer.example.com/ssh", nonce)).toBe(`https://issuer.example.com/ssh/login?nonce=${nonce}&app=quring`);
  });
});
