import net from "node:net";
import type { AddressInfo } from "node:net";
import { afterEach, describe, expect, it } from "vitest";
import { Client, Server, type AuthContext, type Connection } from "ssh2";
import { certificateAuth, certificateKey } from "../src/core/certAuth";
import { IdTokens, issuerLoginUrl, newLoginNonce } from "../src/core/idToken";
import { certify, HttpIssuer } from "../src/core/issuer";
import type { Hop } from "../src/core/reach";
import { keyRouteOf } from "../src/core/reach";
import { dialRelay, relayRoute } from "../src/core/relayDial";
import { checkOpen, type ServerPin } from "../src/core/serverPin";
import { generateOneOffKey } from "../src/core/sshKey";
import { idTokenNonce } from "../src/core/stepUp";
import { sshdCheck, type Ca } from "./support/ca";
import { fakeIssuer, PERSON, type FakeIssuer } from "./support/fakeIssuer";
import { hostKey } from "./support/hostKey";

// Purpose (control-plane adr/dwva1j, ADR r7xk2p): quring holds no key to the jump VM. For a `password` domain on the
// `jump` route the person's app enters the jump VM as the person — the jump account, its own one-off key and the person's
// certificate — so the jump VM's own line for that person (its `permitopen`) decides, and forwards only to the address
// control-plane opened there, which must be the domain's pinned target. quring's session to the customer runs on top.

const running: (() => Promise<void>)[] = [];
afterEach(async () => {
  for (const r of running.splice(0)) await r();
});

/** The customer VM, standing in: a TCP echo. */
async function customer(): Promise<number> {
  const socks = new Set<net.Socket>();
  const srv = net.createServer((s) => {
    socks.add(s);
    s.on("error", () => undefined);
    s.pipe(s);
  });
  await new Promise<void>((r) => srv.listen(0, "127.0.0.1", () => r()));
  running.push(() => new Promise<void>((r) => (socks.forEach((s) => s.destroy()), srv.close(() => r()))));
  return (srv.address() as AddressInfo).port;
}

/**
 * control-plane's jump VM, standing in: it trusts the CA, lets `PERSON` in as `jump` (its principals file), and forwards
 * only to the one address its line for that person permits.
 */
async function jumpVm(ca: Ca, permit: { host: string; port: number }): Promise<{ port: number; forwards: string[] }> {
  const conns = new Set<Connection>();
  const forwards: string[] = [];
  const srv = new Server({ hostKeys: [hostKey()] }, (client) => {
    conns.add(client);
    client.on("authentication", (ctx: AuthContext) =>
      ctx.method === "publickey" && sshdCheck(ca, ctx as never, (a) => (a === "jump" ? [PERSON] : [])) === null ? ctx.accept() : ctx.reject(["publickey"]),
    );
    client.on("ready", () => {
      client.on("tcpip", (accept, reject, info) => {
        forwards.push(`${info.destIP}:${info.destPort}`);
        if (info.destIP !== permit.host || info.destPort !== permit.port) return reject();
        const ch = accept();
        const s = net.connect(info.destPort, info.destIP);
        s.on("error", () => ch.close());
        ch.pipe(s).pipe(ch);
      });
    });
    client.on("error", () => undefined);
  });
  await new Promise<void>((r) => srv.listen(0, "127.0.0.1", () => r()));
  running.push(() => new Promise<void>((r) => (conns.forEach((c) => c.end()), srv.close(() => r()))));
  return { port: (srv.address() as AddressInfo).port, forwards };
}

/** The app's way into the jump VM, as main.ts wires it (connectChain), without the window: the person's certificate. */
function enterJump(issuer: FakeIssuer, entered: Hop[]) {
  const tokens = new IdTokens(async (issuerUrl) => {
    const nonce = newLoginNonce();
    const back = new URL(issuer.page(issuerLoginUrl(issuerUrl, nonce))!);
    const idToken = back.searchParams.get("id_token")!;
    expect(idTokenNonce(idToken)).toBe(nonce);
    return idToken;
  });
  const http = new HttpIssuer(issuer.base, tokens.for(issuer.base, PERSON), (u, i) => issuer.fetch(u, i));
  return async (jump: Hop) => {
    entered.push(jump);
    const key = generateOneOffKey();
    // As CertSession.auth does: the jump VM's leg is certified for control-plane's name for it, else the domain.
    const cert = await certify(http, key, jump.user, jump.name ?? "acme", PERSON);
    const c = new Client();
    await new Promise<void>((resolve, reject) => {
      c.once("ready", () => resolve());
      c.once("error", reject);
      c.connect({ host: jump.host, port: jump.port, username: jump.user, hostVerifier: () => true, authHandler: certificateAuth(c, jump.user, certificateKey(key, cert)) });
    });
    return { client: c, close: () => c.end() };
  };
}

const noDirect = () => Promise.reject(new Error("the jump route must not dial directly"));

function echo(stream: NodeJS.ReadWriteStream, text: string): Promise<string> {
  return new Promise((resolve, reject) => {
    stream.once("data", (d: Buffer) => resolve(d.toString()));
    stream.once("error", reject);
    stream.write(text);
  });
}

describe("a password domain on the jump route, relayed by the person's app", () => {
  it("★ enters the jump VM with the person's certificate as the jump account and forwards to the pinned address only", async () => {
    const issuer = fakeIssuer();
    const port = await customer();
    const jump = await jumpVm(issuer.ca, { host: "127.0.0.1", port });
    const row = { host: "acme", address: "127.0.0.1", port, user: null, route: "jump" as const, jump: { host: "jump", address: "127.0.0.1", port: jump.port, user: "jump" } };
    const pin: ServerPin = { domain: "acme", endpoints: [{ host: "127.0.0.1", port }], dir: "/opt/qv", pinnedAt: "" };
    expect(checkOpen(pin, "acme", "127.0.0.1", port)).toBeNull();

    const entered: Hop[] = [];
    const stream = await dialRelay(keyRouteOf(row), "127.0.0.1", port, noDirect, enterJump(issuer, entered));
    expect(await echo(stream, "ping")).toBe("ping");
    stream.end();
    // The jump VM's address and account came from the person's reach row; the certificate named the person.
    expect(entered).toEqual([{ host: "127.0.0.1", port: jump.port, user: "jump", name: "jump" }]);
    expect(jump.forwards).toEqual([`127.0.0.1:${port}`]);
    const sign = issuer.requests.find((r) => r.path === "/sign")!;
    // ★ The jump leg's certificate is asked for the jump VM by control-plane's name, not for the customer domain: the
    // issuer declares `jump` on its own and refuses "jump on acme" (HTTP 403, measured 2026-11-08).
    expect(sign.body).toMatchObject({ principal: "jump", host: "jump" });
  });

  it("a forward the jump VM's line for the person does not permit fails — the jump VM decides, not quring", async () => {
    const issuer = fakeIssuer();
    const port = await customer();
    const jump = await jumpVm(issuer.ca, { host: "127.0.0.1", port: port + 1 });
    const row = { host: "acme", address: "127.0.0.1", port, user: null, route: "jump" as const, jump: { host: "jump", address: "127.0.0.1", port: jump.port, user: "jump" } };
    await expect(dialRelay(keyRouteOf(row), "127.0.0.1", port, noDirect, enterJump(issuer, []))).rejects.toThrow(/jump VM 경유 127\.0\.0\.1/);
  });

  it("refuses, before entering the jump VM, an address that is not the one control-plane opened there", async () => {
    const via = { route: "jump" as const, via: { jump: { host: "10.0.0.1", port: 22, user: "jump", name: "jump" }, address: "10.9.9.9", port: 22, targets: [{ address: "10.9.9.9", port: 22 }] } };
    const entered: Hop[] = [];
    await expect(dialRelay(via, "10.9.9.10", 22, noDirect, async (j) => (entered.push(j), Promise.reject(new Error("no"))))).rejects.toThrow(/경유 서버가 열어 둔 주소\(10\.9\.9\.9:22\)가 아니라/);
    expect(entered).toEqual([]);
    expect(relayRoute(via, "10.9.9.9", 22)).toEqual({ route: "jump", jump: { host: "10.0.0.1", port: 22, user: "jump", name: "jump" } });
  });

  it("★ relays to any address control-plane opened for the project, not only its first", () => {
    const via = {
      route: "jump" as const,
      via: { jump: { host: "10.0.0.1", port: 22, user: "jump", name: "jump" }, address: "10.9.9.9", port: 22, targets: [{ address: "10.9.9.9", port: 22 }, { address: "10.9.9.10", port: 22 }] },
    };
    expect(relayRoute(via, "10.9.9.10", 22)).toEqual({ route: "jump", jump: { host: "10.0.0.1", port: 22, user: "jump", name: "jump" } });
    expect(() => relayRoute(via, "10.9.9.11", 22)).toThrow(/열어 둔 주소\(10\.9\.9\.9:22, 10\.9\.9\.10:22\)/);
  });

  it("dials straight on customer_vpn, and not at all when the route cannot be read", async () => {
    expect(relayRoute(keyRouteOf({ host: "initech", address: "10.0.0.5", port: 22, user: null, route: "customer_vpn" }), "10.0.0.5", 22)).toEqual({ route: "direct" });
    expect(() => relayRoute(undefined, "10.0.0.5", 22)).toThrow(/경로를 읽지 못해/);
  });
});
