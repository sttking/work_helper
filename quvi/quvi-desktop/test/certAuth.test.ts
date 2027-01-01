import type { AddressInfo } from "node:net";
import { afterEach, describe, expect, it } from "vitest";
import { Client, Server, type AuthContext, type Connection } from "ssh2";
import { certificateAuth, certificateKey } from "../src/core/certAuth";
import { generateOneOffKey } from "../src/core/sshKey";
import { makeCa, sshdCheck, type Ca } from "./support/ca";
import { hostKey } from "./support/hostKey";

// Purpose (ADR d0aw9x): the app logs in with a one-off key and a short certificate through ssh2 the way OpenSSH does —
// the certificate presented as the public key, the signature named `ssh-ed25519` — against a real ssh2 server that checks
// it as sshd's TrustedUserCAKeys does; a certificate of another CA, for another account or out of date is refused.

const running: { close(): Promise<void> }[] = [];
afterEach(async () => {
  for (const r of running.splice(0)) await r.close();
});

async function sshd(ca: Ca): Promise<{ port: number; seen: string[] }> {
  const seen: string[] = [];
  const conns = new Set<Connection>();
  const srv = new Server({ hostKeys: [hostKey()] }, (client) => {
    conns.add(client);
    client.on("authentication", (ctx: AuthContext) => {
      if (ctx.method !== "publickey") return ctx.reject(["publickey"]);
      const why = sshdCheck(ca, ctx as never);
      seen.push(`${ctx.signature === undefined ? "probe" : "signed"}:${why ?? "ok"}`);
      return why === null ? ctx.accept() : ctx.reject(["publickey"]);
    });
    client.on("ready", () =>
      client.on("session", (accept) =>
        accept().on("exec", (ok, _no, info) => {
          const ch = ok();
          ch.write(`ran ${info.command}`);
          ch.exit(0);
          ch.end();
        }),
      ),
    );
    client.on("error", () => undefined);
  });
  await new Promise<void>((r) => srv.listen(0, "127.0.0.1", () => r()));
  running.push({
    close: () =>
      new Promise<void>((r) => {
        for (const c of conns) c.end();
        srv.close(() => r());
      }),
  });
  return { port: (srv.address() as AddressInfo).port, seen };
}

function login(port: number, user: string, keyCert: { key: ReturnType<typeof generateOneOffKey>; cert: string }): Promise<string> {
  const c = new Client();
  return new Promise((resolve, reject) => {
    c.once("ready", () =>
      c.exec("whoami", (err, s) => {
        if (err) return reject(err);
        let out = "";
        s.on("data", (d: Buffer) => (out += d.toString()));
        s.on("close", () => (c.end(), resolve(out)));
      }),
    );
    c.once("error", (e) => reject(e));
    c.connect({ host: "127.0.0.1", port, username: user, hostVerifier: () => true, authHandler: certificateAuth(c, user, certificateKey(keyCert.key, keyCert.cert)) });
  });
}

describe("a one-off key and a short certificate through ssh2", () => {
  it("logs in when the CA is trusted and the account is a principal — the signature named as OpenSSH wants it", async () => {
    const ca = makeCa();
    const box = await sshd(ca);
    const key = generateOneOffKey();
    expect(await login(box.port, "user1", { key, cert: ca.issue(key.raw, ["user1"]) })).toBe("ran whoami");
    expect(box.seen).toEqual(["probe:ok", "signed:ok"]);
  });

  it("is refused for another account, another CA, or an expired certificate — and tries nothing else", async () => {
    const ca = makeCa();
    const box = await sshd(ca);
    const key = generateOneOffKey();
    await expect(login(box.port, "root", { key, cert: ca.issue(key.raw, ["user1"]) })).rejects.toMatchObject({ level: "client-authentication" });
    await expect(login(box.port, "user1", { key, cert: makeCa().issue(key.raw, ["user1"]) })).rejects.toMatchObject({ level: "client-authentication" });
    const old = Math.floor(Date.now() / 1000) - 3600;
    await expect(login(box.port, "user1", { key, cert: ca.issue(key.raw, ["user1"], { after: old - 60, before: old }) })).rejects.toMatchObject({
      level: "client-authentication",
    });
    expect(box.seen).toEqual(["probe:principal not allowed", "probe:unknown CA", "probe:expired"]);
  });

  it("will not pair a key with a certificate for another key", () => {
    const ca = makeCa();
    const a = generateOneOffKey();
    const b = generateOneOffKey();
    expect(() => certificateKey(a, ca.issue(b.raw, ["user1"]))).toThrow();
  });
});
