import { describe, expect, it } from "vitest";
import { closesKept, KeptClosed, KeptConnections, type KeptKey, keptSigOf } from "../src/core/keptConnections";

// One connection per conversation and server, kept while the relay link is up (ADR o4wn7s §2 (3)): a Tier-1 box asks
// the step-up once for the conversation, not once per command; whatever ends it, the next call connects again.

class Conn {
  closed = 0;
  constructor(readonly n: number) {}
  close(): void {
    this.closed++;
  }
}

function pool() {
  const kept = new KeptConnections<Conn>();
  let made = 0;
  const open = async () => new Conn(++made);
  return { kept, open, made: () => made };
}

const a: KeptKey = { conversation: "c1", kind: "fleet", host: "cp" };
const b: KeptKey = { conversation: "c2", kind: "fleet", host: "cp" };

describe("a conversation's kept connection", () => {
  it("★ is made once and reused by the conversation's later calls; another conversation gets its own", async () => {
    const p = pool();
    const first = await p.kept.get(a, "sig", p.open);
    const second = await p.kept.get(a, "sig", p.open);
    expect(first.reused).toBe(false);
    expect(second).toEqual({ conn: first.conn, reused: true });
    const other = await p.kept.get(b, "sig", p.open);
    expect(other.conn).not.toBe(first.conn);
    expect(await p.kept.get({ ...a, kind: "key" }, "sig", p.open)).toMatchObject({ reused: false });
    expect(p.made()).toBe(3);
  });

  it("★ shares one open between calls that come while it is made (one step-up), and keeps no failed one", async () => {
    const kept = new KeptConnections<Conn>();
    let opens = 0;
    let release: () => void = () => {};
    const slow = () => {
      opens++;
      return new Promise<Conn>((r) => (release = () => r(new Conn(opens))));
    };
    const x = kept.get(a, "s", slow);
    const y = kept.get(a, "s", slow);
    expect(kept.has(a, "s")).toBe(true);
    release();
    const [cx, cy] = await Promise.all([x, y]);
    expect(cx.conn).toBe(cy.conn);
    expect(opens).toBe(1);

    const failing = new KeptConnections<Conn>();
    await expect(failing.get(a, "s", async () => Promise.reject(new Error("step-up cancelled")))).rejects.toThrow("step-up cancelled");
    expect(failing.has(a, "s")).toBe(false);
    expect((await failing.get(a, "s", async () => new Conn(9))).conn.n).toBe(9);
  });

  it("★ is in use from its making until a while after its last call began or ended", async () => {
    let at = 1_000_000;
    const kept = new KeptConnections<Conn>(() => at);
    let release: () => void = () => {};
    const made = kept.get(a, "s", () => new Promise<Conn>((r) => (release = () => r(new Conn(1)))));
    at += 60_000;
    expect(kept.inUse(1000), "being made").toBe(1);
    release();
    await made;
    expect(kept.inUse(1000)).toBe(1);
    at += 1000;
    expect(kept.inUse(1000), "quiet").toBe(0);
    await kept.get(a, "s", async () => new Conn(2));
    expect(kept.inUse(1000), "a call began").toBe(1);
    at += 5000;
    kept.used(a);
    kept.used(b);
    expect(kept.inUse(1000), "a long call ended").toBe(1);
    at += 1000;
    expect([kept.inUse(1000), kept.keys().length], "quiet, and still kept").toEqual([0, 1]);
  });

  it("connects again after the connection dropped by itself — only the one kept is forgotten", async () => {
    const p = pool();
    const { conn } = await p.kept.get(a, "s", p.open);
    p.kept.dropped(a, new Conn(99));
    expect((await p.kept.get(a, "s", p.open)).reused).toBe(true);
    p.kept.dropped(a, conn);
    const again = await p.kept.get(a, "s", p.open);
    expect(again.reused).toBe(false);
    expect(again.conn).not.toBe(conn);
  });

  it("replaces a connection made for other hops or accounts", async () => {
    const p = pool();
    const old = (await p.kept.get(a, "user1@10.0.0.1:22", p.open)).conn;
    const now = await p.kept.get(a, "root@10.0.0.1:22", p.open);
    expect(now.reused).toBe(false);
    expect(old.closed).toBe(1);
  });

  it("★ closes what is picked, and everything ([지금 모두 중지], the link ended, the app quit)", async () => {
    const p = pool();
    const ca = (await p.kept.get(a, "s", p.open)).conn;
    const cb = (await p.kept.get(b, "s", p.open)).conn;
    const ck = (await p.kept.get({ conversation: "c1", kind: "key", host: "acme" }, "s", p.open)).conn;
    expect(p.kept.closeWhere((k) => k.kind === "key" && k.host === "acme")).toBe(1);
    expect([ca.closed, cb.closed, ck.closed]).toEqual([0, 0, 1]);
    expect(p.kept.closeAll()).toBe(2);
    expect([ca.closed, cb.closed]).toEqual([1, 1]);
    expect(p.kept.keys()).toEqual([]);
    expect((await p.kept.get(a, "s", p.open)).reused).toBe(false);
  });

  it("★ closes, and does not hand out, a connection that arrives after everything was closed while it was made", async () => {
    const kept = new KeptConnections<Conn>();
    let release: () => void = () => {};
    const c = new Conn(1);
    const waiting = kept.get(a, "s", () => new Promise<Conn>((r) => (release = () => r(c))));
    expect(kept.closeAll()).toBe(1);
    release();
    await expect(waiting).rejects.toBeInstanceOf(KeptClosed);
    expect(c.closed).toBe(1);
    expect(kept.has(a, "s")).toBe(false);
  });
});

describe("what a key domain's connection is made for", () => {
  const ep = (host: string, username: string, hostKey?: string) => ({ host, port: 22, username, auth: { kind: "cert" as const }, ...(hostKey ? { hostKey } : {}) });
  const pin = { hops: [ep("jump.example", "jump")], target: ep("10.1.2.3", "deploy"), options: { connectTimeoutSec: null, legacyAlgorithms: false } };

  it("is the hops' addresses, ports and accounts and the options — not the host keys the first connection pins", () => {
    expect(keptSigOf({ ...pin, target: ep("10.1.2.3", "deploy", "SHA256:x") })).toBe(keptSigOf(pin));
    expect(keptSigOf({ ...pin, target: ep("10.1.2.3", "root") })).not.toBe(keptSigOf(pin));
    expect(keptSigOf({ ...pin, hops: [] })).not.toBe(keptSigOf(pin));
    expect(keptSigOf({ ...pin, options: { ...pin.options, legacyAlgorithms: true } })).not.toBe(keptSigOf(pin));
  });
});

describe("the relay link going down", () => {
  it("★ a dropped socket (a deploy, a network blip) keeps the connections; only the app stopping the link closes them (ADR m2kq7v)", async () => {
    const p = pool();
    const { conn } = await p.kept.get(a, "sig", p.open);
    const onDown = (why: "dropped" | "stopped") => {
      if (closesKept(why)) p.kept.closeAll();
    };
    onDown("dropped");
    const again = await p.kept.get(a, "sig", p.open);
    expect(again).toEqual({ conn, reused: true });
    expect(conn.closed).toBe(0);
    onDown("stopped");
    expect(conn.closed).toBe(1);
    expect(p.kept.keys()).toEqual([]);
  });
});
