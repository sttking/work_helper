import { describe, expect, it } from "vitest";
import { Client } from "ssh2";
import { CertSession } from "../src/main/hosts/certificates";
import { certify, HttpIssuer, IssueFailed, noIssuer, parseIssuerAnswer, type IdentitySource } from "../src/core/issuer";
import { certificateProblem, parseCertificate } from "../src/core/sshCert";
import { generateOneOffKey } from "../src/core/sshKey";
import { makeCa } from "./support/ca";

// Purpose (ADR d0aw9x, ADR yd4q8m; control-plane adr/mj902e): the app asks the issuer directly, in the seam's shape, as the
// signed-in person, and uses a certificate only when it is for this connection's key, valid now, and its key ID is that
// person — the certificate names the person, not the account. A quring that names no issuer is an error, never a wait.

const ME = "me@example.com";
const fixed = (token: string, refusedList: string[] = []): IdentitySource => ({ token: async () => token, refused: (t) => void refusedList.push(t) });

describe("where the issuer is", () => {
  it("is a plain https URL and the signed-in person from quring — anything else is not tried", () => {
    expect(parseIssuerAnswer({ url: "https://issuer.example.com/ssh/", email: ME })).toEqual({ url: "https://issuer.example.com/ssh", email: ME });
    for (const v of [
      { off: true },
      { url: "https://issuer.example.com" },
      { url: "http://issuer.example.com", email: ME },
      { url: "https://a:b@issuer.example.com", email: ME },
      { url: "x", email: ME },
      { url: "https://issuer.example.com", email: "not an address" },
      null,
      "https://issuer.example.com",
    ]) {
      expect(() => parseIssuerAnswer(v), JSON.stringify(v)).toThrow(IssueFailed);
    }
  });

  it("is none in a deployment that sets none, and the person is told so rather than that the server is old", () => {
    expect(() => parseIssuerAnswer({ url: null, email: ME })).toThrow(noIssuer());
    expect(() => parseIssuerAnswer({ url: "", email: ME })).toThrow(/오래된 버전/);
  });
});

describe("asking the issuer", () => {
  it("posts {public_key, principal, host} with the person's ID token as the bearer to <url>/sign and takes {certificate}", async () => {
    const ca = makeCa();
    const key = generateOneOffKey();
    const sent: { url: string; headers: Record<string, string>; body: unknown }[] = [];
    const issuer = new HttpIssuer("https://issuer.example.com", fixed("tok"), async (url, init) => {
      sent.push({ url, headers: init.headers, body: JSON.parse(init.body) });
      return { ok: true, status: 200, text: async () => JSON.stringify({ certificate: ca.issue(key.raw, [ME], { keyId: ME }) }) };
    });
    const line = await certify(issuer, key, "user1", "quring", ME);
    expect(line.startsWith("ssh-ed25519-cert-v01@openssh.com ")).toBe(true);
    expect(sent).toEqual([
      { url: "https://issuer.example.com/sign", headers: expect.objectContaining({ Authorization: "Bearer tok" }), body: { public_key: key.publicKey, principal: "user1", host: "quring" } },
    ]);
  });

  it("refuses a certificate for another key, out of date, or naming someone else — and a refusal from the issuer", async () => {
    const ca = makeCa();
    const key = generateOneOffKey();
    const answering = (cert: string) => new HttpIssuer("https://i", fixed("t"), async () => ({ ok: true, status: 200, text: async () => JSON.stringify({ certificate: cert }) }));
    await expect(certify(answering(ca.issue(generateOneOffKey().raw, [ME], { keyId: ME })), key, "user1", "h", ME)).rejects.toThrow(/이 연결의 키/);
    const past = Math.floor(Date.now() / 1000) - 3600;
    await expect(certify(answering(ca.issue(key.raw, [ME], { after: past - 60, before: past, keyId: ME })), key, "user1", "h", ME)).rejects.toThrow(/유효 기간/);
    await expect(certify(answering(ca.issue(key.raw, ["other@example.com"], { keyId: "other@example.com" })), key, "user1", "h", ME)).rejects.toThrow(/me@example.com의 것이 아니에요/);
    await expect(certify(answering("ssh-ed25519 AAAA"), key, "user1", "h", ME)).rejects.toBeInstanceOf(IssueFailed);
    const refusing = new HttpIssuer("https://i", fixed("t"), async () => ({ ok: false, status: 403, text: async () => "" }));
    await expect(certify(refusing, key, "user1", "h", ME)).rejects.toThrow(/HTTP 403/);
  });

  it("a 401 drops the ID token it was asked with; another refusal keeps it", async () => {
    const refused: string[] = [];
    const status = { v: 401 };
    const issuer = new HttpIssuer("https://i", fixed("tok", refused), async () => ({ ok: false, status: status.v, text: async () => "" }));
    await expect(issuer.issue("ssh-ed25519 AAAA", "user1", "h")).rejects.toThrow(/HTTP 401/);
    expect(refused).toEqual(["tok"]);
    status.v = 403;
    await expect(issuer.issue("ssh-ed25519 AAAA", "user1", "h")).rejects.toThrow(/HTTP 403/);
    expect(refused).toEqual(["tok"]);
  });

  it("checks the key, the validity and the key ID — not the account among the principals (the box's principals file says who may be it)", () => {
    const ca = makeCa();
    const key = generateOneOffKey();
    const c = parseCertificate(ca.issue(key.raw, [ME], { keyId: ME }));
    expect(c.principals).toEqual([ME]);
    expect(c.keyId).toBe(ME);
    expect(c.caKey.equals(ca.blob)).toBe(true);
    expect(certificateProblem(c, key.raw, ME)).toBeNull();
    expect(certificateProblem(c, key.raw, "Me@Example.com")).toBeNull();
    expect(certificateProblem(parseCertificate(ca.issue(key.raw, [ME], { keyId: "test-cert" })), key.raw, ME)).toMatch(/key ID test-cert/);
    expect(() => parseCertificate(ca.issue(key.raw, [ME], { type: 2 }))).toThrow(/사용자 인증서/);
  });
});

describe("one connection's certificates, one per leg", () => {
  it("★ asks the jump VM's leg for control-plane's name for it and every other leg for the connection's host", async () => {
    const ca = makeCa();
    const hosts: unknown[] = [];
    const issuer = {
      issue: async (publicKey: string, principal: string, host: string) => {
        hosts.push({ principal, host });
        return ca.issue(Buffer.from(publicKey.split(" ")[1]!, "base64").subarray(-32), [ME], { keyId: ME });
      },
      stepUp: async () => Promise.reject(new Error("no step-up here")),
    };
    const session = new CertSession(issuer, "acme", ME, async () => "unused");
    await session.auth(new Client(), "jump", false, "jump");
    await session.auth(new Client(), "acmeuser");
    // The issuer declares the jump VM on its own and refuses "jump on acme" (HTTP 403, measured 2026-11-08).
    expect(hosts).toEqual([{ principal: "jump", host: "jump" }, { principal: "acmeuser", host: "acme" }]);
  });
});
