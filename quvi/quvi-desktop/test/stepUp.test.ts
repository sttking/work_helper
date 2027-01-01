import type { AddressInfo } from "node:net";
import { afterEach, describe, expect, it } from "vitest";
import { Client, Server, type AuthContext, type Connection } from "ssh2";
import { certificateAuth, certificateKey } from "../src/core/certAuth";
import type { IdentitySource } from "../src/core/issuer";
import { certify, HttpIssuer, IssueFailed, parseStepUpAnswer } from "../src/core/issuer";
import { parseCertificate } from "../src/core/sshCert";
import { generateOneOffKey } from "../src/core/sshKey";
import { idTokenNonce, IssuerPage, issuerPageUrl, parseCallbackUrl, parseStepUpUrl, PendingStepUps, StepUpCancelled, type StepUpLogin } from "../src/core/stepUp";
import { sshdCheck, type Ca } from "./support/ca";
import { CERT_SEC, fakeIssuer, idToken, PERSON, type FakeIssuer } from "./support/fakeIssuer";
import { hostKey } from "./support/hostKey";

// Purpose (ADR yd4q8m; control-plane adr/f8jg7e): a Tier-1 connection's certificate is asked only after the issuer's own
// step-up page — a Google login and then a WebAuthn approval on the PC, its challenge the issuer's nonce bound to this
// connection's one-off key — answered through `quring://step-up`, then sent with the ID token to `/sign`. The app opens the
// issuer's page as given and nothing else. One step-up is one certificate: a second connection steps up again, a spent
// nonce is refused, and closing the window connects nothing.

/** Below Tier-1 never happens in these tests: any bearer asked for is a failure. */
const NO_BEARER: IdentitySource = { token: () => Promise.reject(new Error("a Tier-1 sign must not ask for a bearer")), refused: () => undefined };

/** The app's side of one step-up, as main/hosts/stepUp.ts wires it, with the fake issuer's page standing in for the browser. */
function app(issuer: FakeIssuer, browser: (opened: string) => string | null = (u) => issuer.page(u)) {
  const pending = new PendingStepUps();
  const opened: string[] = [];
  const login: StepUpLogin = async (begin) => {
    const start = await begin();
    const w = pending.wait(start.nonce);
    opened.push(start.authUrl);
    setTimeout(() => {
      const back = browser(start.authUrl);
      if (back === null) return w.cancel(); // the person closed the window
      pending.deliver(parseStepUpUrl(back)!);
    });
    return w.promise;
  };
  return { pending, opened, login, http: new HttpIssuer(issuer.base, NO_BEARER, (u, i) => issuer.fetch(u, i)) };
}

describe("the Tier-1 step-up round trip", () => {
  it("★ step-up → the issuer's own page (its sign-in, then WebAuthn), opened as given → quring://step-up → /sign with the ID token → a 5-minute certificate naming the person", async () => {
    const issuer = fakeIssuer();
    const a = app(issuer);
    const key = generateOneOffKey();
    const line = await certify(a.http, key, "user1", "control-plane", PERSON, a.login);

    const [stepUp, sign] = issuer.requests;
    expect(issuer.requests.map((r) => r.path)).toEqual(["/step-up", "/sign"]);
    expect(stepUp!.body).toEqual({ public_key: key.publicKey, principal: "user1", host: "control-plane", app: "quring" });
    // The issuer's page, exactly as it answered it: the app adds nothing (no prompt, no max_age — the issuer owns the Google leg).
    const opened = new URL(a.opened[0]!);
    expect(opened.origin).toBe(issuer.base);
    expect([...opened.searchParams.keys()]).toEqual(["n"]);
    const nonce = opened.searchParams.get("n")!;
    expect(sign!.body).toMatchObject({ public_key: key.publicKey, principal: "user1", host: "control-plane" });
    expect(idTokenNonce(String(sign!.body["id_token"]))).toBe(nonce);
    // The step-up's ID token is the identity: no bearer.
    expect(sign!.headers).not.toHaveProperty("Authorization");

    const cert = parseCertificate(line);
    expect(cert.principals).toEqual([PERSON]);
    expect(cert.keyId).toBe(PERSON);
    expect(Number(cert.validBefore - cert.validAfter)).toBeLessThanOrEqual(CERT_SEC + 1);
    expect(a.pending.pending).toBe(0);
  });

  it("★ steps up again for every Tier-1 connection — nothing of a step-up is kept", async () => {
    const issuer = fakeIssuer();
    const a = app(issuer);
    await certify(a.http, generateOneOffKey(), "user1", "control-plane", PERSON, a.login);
    await certify(a.http, generateOneOffKey(), "user1", "control-plane", PERSON, a.login);
    expect(a.opened).toHaveLength(2);
    expect(issuer.requests.map((r) => r.path)).toEqual(["/step-up", "/sign", "/step-up", "/sign"]);
  });

  it("a spent nonce, a token caught for another key, or a nonce never approved with WebAuthn gets no certificate", async () => {
    const issuer = fakeIssuer();
    // Replay: the same ID token a second time.
    let caught = "";
    const a = app(issuer, (u) => {
      const back = issuer.page(u)!;
      caught = parseStepUpUrl(back)!.idToken;
      return back;
    });
    const key = generateOneOffKey();
    await certify(a.http, key, "user1", "control-plane", PERSON, a.login);
    await expect(a.http.issue(key.publicKey, "user1", "control-plane", caught)).rejects.toThrow(/HTTP 403/);
    // Caught by another program on the PC: useless with its own key — the nonce is bound to this connection's key.
    const mine = generateOneOffKey();
    const start = await a.http.stepUp(mine.publicKey, "user1", "control-plane");
    caught = parseStepUpUrl(issuer.page(start.authUrl)!)!.idToken;
    await expect(a.http.issue(generateOneOffKey().publicKey, "user1", "control-plane", caught)).rejects.toThrow(/HTTP 403/);
    // A token for a nonce whose WebAuthn approval never happened.
    const unapproved = await a.http.stepUp(mine.publicKey, "user1", "control-plane");
    const forged = idToken({ aud: "issuer-client", email: PERSON, nonce: unapproved.nonce, exp: issuer.now + 600 });
    await expect(a.http.issue(mine.publicKey, "user1", "control-plane", forged)).rejects.toThrow(/HTTP 403/);
  });

  it("an approval that does not pass hands nothing back: the person closes the window, nothing connects", async () => {
    const issuer = fakeIssuer();
    const a = app(issuer, (u) => issuer.page(u, { webauthn: false }));
    await expect(certify(a.http, generateOneOffKey(), "user1", "control-plane", PERSON, a.login)).rejects.toBeInstanceOf(StepUpCancelled);
    expect(issuer.requests.map((r) => r.path)).toEqual(["/step-up"]);
    expect(new StepUpCancelled().message).toMatch(/승인을 마치지 않아/);
  });

  it("opens only the issuer's own https page — Google's or anyone else's address is refused before any browser opens", () => {
    const base = "https://issuer.test/ssh";
    expect(issuerPageUrl("https://issuer.test/step-up/page?n=x", base)).toBe("https://issuer.test/step-up/page?n=x");
    for (const authUrl of [
      "https://accounts.google.com/o/oauth2/v2/auth",
      "https://evil.test/step-up",
      "http://issuer.test/step-up",
      "https://issuer.test:8443/step-up",
      "https://u:p@issuer.test/step-up",
      "nope",
    ]) {
      expect(() => issuerPageUrl(authUrl, base), authUrl).toThrow(IssueFailed);
      expect(() => parseStepUpAnswer({ nonce: "n".repeat(20), auth_url: authUrl }, base), authUrl).toThrow(IssueFailed);
    }
    expect(() => parseStepUpAnswer({ nonce: "short", auth_url: "https://issuer.test/" }, base)).toThrow(IssueFailed);
    expect(() => parseStepUpAnswer({ nonce: "a b c d e f g h i j k l", auth_url: "https://issuer.test/" }, base)).toThrow(IssueFailed);
  });

  it("takes a quring://step-up answer only once, only for a nonce it waits for, only with a token for that nonce", async () => {
    const pending = new PendingStepUps();
    const nonce = "N".repeat(32);
    expect(parseStepUpUrl("quring://auth?code=x&state=y")).toBeNull();
    expect(parseStepUpUrl("https://step-up?nonce=a&id_token=b")).toBeNull();
    expect(parseStepUpUrl(`quring://issuer-login?nonce=${nonce}&id_token=t`)).toBeNull();
    expect(parseCallbackUrl(`quring://issuer-login?nonce=${nonce}&id_token=t`, "issuer-login")).toEqual({ nonce, idToken: "t" });
    expect(parseStepUpUrl(`quring://step-up/?nonce=${nonce}&id_token=t`)).toEqual({ nonce, idToken: "t" });
    expect(pending.deliver({ nonce, idToken: idToken({ nonce }) })).toBe(false); // nobody waits

    const w = pending.wait(nonce);
    expect(pending.deliver({ nonce, idToken: idToken({ nonce: "M".repeat(32) }) })).toBe(true);
    await expect(w.promise).rejects.toThrow(/이 접속의 것이 아니에요/);
    expect(pending.deliver({ nonce, idToken: idToken({ nonce }) })).toBe(false); // used up

    const w2 = pending.wait(nonce);
    expect(pending.deliver({ nonce, idToken: idToken({ nonce }) })).toBe(true);
    await expect(w2.promise).resolves.toBe(idToken({ nonce }));
    w2.cancel(); // after the answer, closing the window changes nothing
  });
});

describe("the issuer's page opens at the person's press", () => {
  function page(begin?: () => Promise<{ nonce: string; authUrl: string }>) {
    const pending = new PendingStepUps();
    const opened: string[] = [];
    let n = 0;
    const p = new IssuerPage(
      pending,
      begin ?? (async () => (n++, { nonce: `nonce-${n}`, authUrl: `https://issuer.test/p?n=${n}` })),
      (u) => opened.push(u),
      () => new StepUpCancelled(),
    );
    return { p, pending, opened, asked: () => n };
  }

  it("★ asks for no nonce and opens nothing before it: the nonce ends five minutes after it was given", async () => {
    const t = page();
    expect([t.asked(), t.opened]).toEqual([0, []]);
    await t.p.press();
    expect([t.asked(), t.opened]).toEqual([1, ["https://issuer.test/p?n=1"]]);
    t.pending.deliver({ nonce: "nonce-1", idToken: idToken({ nonce: "nonce-1" }) });
    await expect(t.p.answer).resolves.toBe(idToken({ nonce: "nonce-1" }));
  });

  it("★ every press opens an approval the issuer still knows, though the page before was used or refused a moment ago — and an answer to either is taken, once", async () => {
    const t = page();
    await t.p.press();
    await t.p.press();
    await t.p.press();
    expect(t.opened).toEqual(["https://issuer.test/p?n=1", "https://issuer.test/p?n=2", "https://issuer.test/p?n=3"]);
    t.pending.deliver({ nonce: "nonce-2", idToken: idToken({ nonce: "nonce-2" }) });
    await expect(t.p.answer).resolves.toBe(idToken({ nonce: "nonce-2" }));
    expect(t.pending.pending).toBe(0);
    await t.p.press();
    expect(t.opened).toHaveLength(3);
  });

  it("the page opened first may still be the one that is finished", async () => {
    const t = page();
    await t.p.press();
    await t.p.press();
    t.pending.deliver({ nonce: "nonce-1", idToken: idToken({ nonce: "nonce-1" }) });
    await expect(t.p.answer).resolves.toBe(idToken({ nonce: "nonce-1" }));
  });

  it("★ a press the issuer did not answer says why and may be pressed again; given up then, the connection ends in those words", async () => {
    let up = false;
    const start = { nonce: "nonce-1", authUrl: "https://issuer.test/p" };
    const t = page(() => (up ? Promise.resolve(start) : Promise.reject(new IssueFailed("HTTP 503"))));
    expect(await t.p.press()).toBe("HTTP 503");
    up = true;
    expect(await t.p.press()).toBeNull();
    t.pending.deliver({ nonce: "nonce-1", idToken: idToken({ nonce: "nonce-1" }) });
    await expect(t.p.answer).resolves.toBe(idToken({ nonce: "nonce-1" }));

    const refused = page(() => Promise.reject(new IssueFailed("HTTP 403")));
    await refused.p.press();
    refused.p.cancel();
    await expect(refused.p.answer).rejects.toThrow("HTTP 403");
  });

  it("closed before or while the nonce is asked opens nothing", async () => {
    let give!: (v: { nonce: string; authUrl: string }) => void;
    const slow = page(() => new Promise((r) => (give = r)));
    const pressed = slow.p.press();
    slow.p.cancel();
    await expect(slow.p.answer).rejects.toBeInstanceOf(StepUpCancelled);
    give({ nonce: "late", authUrl: "https://issuer.test/p" });
    await pressed;
    expect([slow.opened, slow.pending.pending]).toEqual([[], 0]);
  });
});

describe("a step-up certificate logs in to a box that trusts the CA", () => {
  const running: (() => Promise<void>)[] = [];
  afterEach(async () => {
    for (const r of running.splice(0)) await r();
  });

  /** A box whose root-owned principals file lets `PERSON` in as `user1`. */
  async function sshd(ca: Ca): Promise<number> {
    const conns = new Set<Connection>();
    const principals = (account: string) => (account === "user1" ? [PERSON] : []);
    const srv = new Server({ hostKeys: [hostKey()] }, (client) => {
      conns.add(client);
      client.on("authentication", (ctx: AuthContext) =>
        ctx.method === "publickey" && sshdCheck(ca, ctx as never, principals) === null ? ctx.accept() : ctx.reject(["publickey"]),
      );
      client.on("ready", () => client.on("session", (accept) => accept().on("exec", (ok) => (ok().end("ok"), undefined))));
      client.on("error", () => undefined);
    });
    await new Promise<void>((r) => srv.listen(0, "127.0.0.1", () => r()));
    running.push(() => new Promise<void>((r) => (conns.forEach((c) => c.end()), srv.close(() => r()))));
    return (srv.address() as AddressInfo).port;
  }

  it("connects as the account with the one-off key and the person's certificate the step-up brought", async () => {
    const issuer = fakeIssuer();
    const port = await sshd(issuer.ca);
    const a = app(issuer);
    const key = generateOneOffKey();
    const cert = await certify(a.http, key, "user1", "control-plane", PERSON, a.login);
    const c = new Client();
    await new Promise<void>((resolve, reject) => {
      c.once("ready", () => (c.end(), resolve()));
      c.once("error", reject);
      c.connect({ host: "127.0.0.1", port, username: "user1", hostVerifier: () => true, authHandler: certificateAuth(c, "user1", certificateKey(key, cert)) });
    });
  });
});
