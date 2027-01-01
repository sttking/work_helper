import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { LinkExtension, LinkPort } from "../src/main/relay/link";

// The link while the server is being replaced (main/relay/link.ts): a server that says `draining` keeps its socket until it
// closes it, a second socket reaches the server that took over, and a server that never says it is served by one, as ever.

vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://console.test" }));
const { ServerLink, RECONNECT_MS } = await import("../src/main/relay/link");
const { DomainLink } = await import("../src/main/relay/domainLink");

const QUIET = 5 * 60_000;

class FakeSocket {
  static all: FakeSocket[] = [];
  readyState = 0;
  bufferedAmount = 0;
  binaryType = "";
  sent: Record<string, unknown>[] = [];
  onopen: (() => void) | null = null;
  onmessage: ((ev: { data: unknown }) => void) | null = null;
  onclose: ((ev: { code: number; reason: string }) => void) | null = null;
  onerror: (() => void) | null = null;
  constructor() {
    FakeSocket.all.push(this);
  }
  send(d: string | ArrayBuffer) {
    if (typeof d === "string") this.sent.push(JSON.parse(d) as Record<string, unknown>);
  }
  close(code = 1000) {
    if (this.readyState === 3) return;
    this.readyState = 3;
    this.onclose?.({ code, reason: "" });
  }
  say(m: unknown) {
    this.onmessage?.({ data: JSON.stringify(m) });
  }
  /** The upgrade went through and the server answered the hello. */
  up(instance?: string, draining = false) {
    this.readyState = 1;
    this.onopen?.();
    this.say({ type: "ready", ...(instance ? { instance } : {}) });
    if (draining) this.say({ type: "draining" });
    return this;
  }
  get open() {
    return this.readyState === 1;
  }
}

const api = { sessionCookie: async () => "cookie1" } as never;
const settle = () => vi.advanceTimersByTimeAsync(0);
let link: InstanceType<typeof ServerLink>;

beforeEach(() => {
  vi.useFakeTimers();
  FakeSocket.all = [];
  vi.stubGlobal("WebSocket", FakeSocket);
});
afterEach(() => {
  link.stop();
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

/** The app linked to server `a`. */
async function linked(opts: ConstructorParameters<typeof ServerLink>[3] = {}, instance: string | undefined = "a") {
  link = new ServerLink(api, "pc1", "0.0.1", opts);
  link.start();
  await settle();
  return FakeSocket.all[0]!.up(instance);
}

/** `a` says it is being replaced, and the second socket reached `b`. */
async function handedOver(opts: ConstructorParameters<typeof ServerLink>[3] = {}) {
  const a = await linked(opts);
  a.say({ type: "draining" });
  await settle();
  return { a, b: FakeSocket.all[1]!.up("b") };
}

describe("a server that is being replaced", () => {
  it("keeps its socket, and a second one is opened at once that says it is beside the first", async () => {
    const { a, b } = await handedOver();
    expect(a.open).toBe(true);
    expect(a.sent[0]).toEqual({ type: "hello", device: "pc1", version: "0.0.1", handover: true });
    expect(b.sent[0]).toEqual({ type: "hello", device: "pc1", version: "0.0.1", handover: true, beside: true });
  });

  it("is still ready between the notice and the second socket", async () => {
    const a = await linked();
    a.say({ type: "draining" });
    expect(link.isReady()).toBe(true);
    expect(link.runCall(1)).toBe(true);
    expect(a.sent.at(-1)).toEqual({ type: "run_call", relayCallId: "1" });
  });

  it("is not opened again when it closes its socket, and the link was never down", async () => {
    const downs: string[] = [];
    const { a, b } = await handedOver();
    link.onDown((why) => downs.push(why));
    a.close(1012);
    await vi.advanceTimersByTimeAsync(RECONNECT_MS * 3);
    expect(FakeSocket.all).toHaveLength(2);
    expect(b.open && link.isReady()).toBe(true);
    expect(downs).toEqual([]);
  });

  it("★ is met again while the address still leads to it: the second socket is closed and tried every 5 s, the first stays", async () => {
    const a = await linked();
    a.say({ type: "draining" });
    await settle();
    for (let i = 1; i <= 3; i++) {
      const again = FakeSocket.all[i]!.up("a", true);
      expect(again.open).toBe(false);
      expect(a.open && link.isReady()).toBe(true);
      await vi.advanceTimersByTimeAsync(RECONNECT_MS - 1);
      expect(FakeSocket.all).toHaveLength(i + 1);
      await vi.advanceTimersByTimeAsync(1);
      expect(FakeSocket.all).toHaveLength(i + 2);
    }
    const b = FakeSocket.all[4]!.up("b");
    expect(a.open && b.open).toBe(true);
  });

  it("met by an app that has just started is kept, for the turns that still run there", async () => {
    link = new ServerLink(api, "pc1", "0.0.1");
    link.start();
    await settle();
    const a = FakeSocket.all[0]!.up("a", true);
    await settle();
    const b = FakeSocket.all[1]!.up("b");
    expect(a.open && b.open).toBe(true);
  });

  it("never closes a second socket that already carries something", async () => {
    const a = await linked({ netDial: () => new Promise(() => undefined) });
    a.say({ type: "draining" });
    await settle();
    const again = FakeSocket.all[1]!.up("a");
    again.say({ type: "open", channel: 1, domain: "", host: "h", port: 1, net: { session: "s", title: null, from: "sandbox" } });
    again.say({ type: "draining" });
    expect(a.open && again.open).toBe(true);
  });

  it("the second socket that fails is tried again, and the first goes on alone meanwhile", async () => {
    const a = await linked();
    a.say({ type: "draining" });
    await settle();
    FakeSocket.all[1]!.close(1006);
    expect(a.open && link.isReady()).toBe(true);
    await vi.advanceTimersByTimeAsync(RECONNECT_MS);
    FakeSocket.all[2]!.up("b");
    expect(a.open).toBe(true);
  });

  it("the replacement taken back: the first server drains no more, the second does, and no socket is closed by the app", async () => {
    const { a, b } = await handedOver();
    b.say({ type: "draining" });
    await settle();
    const back = FakeSocket.all[2]!.up("a");
    expect([a.open, b.open, back.open]).toEqual([true, true, true]);
    b.close(1012);
    expect(link.isHandingOver(QUIET)).toBe(false);
  });

  it("closed at once by a server that has no turn of this person: the app comes back 5 s later, as after any close", async () => {
    const a = await linked();
    a.close(1012);
    await vi.advanceTimersByTimeAsync(RECONNECT_MS);
    const b = FakeSocket.all[1]!.up("b");
    expect(b.sent[0]).not.toHaveProperty("beside");
    expect(b.open && link.isReady()).toBe(true);
  });

  it("a server that says it is being replaced and closes at once leaves the second socket, opened meanwhile", async () => {
    const a = await linked();
    a.say({ type: "draining" });
    a.close(1012);
    await settle();
    expect(FakeSocket.all).toHaveLength(2);
    FakeSocket.all[1]!.up("b");
    await vi.advanceTimersByTimeAsync(RECONNECT_MS * 2);
    expect(FakeSocket.all).toHaveLength(2);
    expect(link.isReady()).toBe(true);
  });

  it("a sign-out closes both", async () => {
    const { a, b } = await handedOver();
    link.stop();
    await vi.advanceTimersByTimeAsync(RECONNECT_MS * 2);
    expect([a.open, b.open]).toEqual([false, false]);
    expect(FakeSocket.all).toHaveLength(2);
  });

  it("★ holds back the app's restart by itself only while a turn of that server uses this PC, a day at most", async () => {
    const { a } = await handedOver();
    expect(link.isHandingOver(QUIET)).toBe(false);
    a.say({ type: "pc_call_waiting" });
    expect(link.isHandingOver(QUIET)).toBe(true);
    await vi.advanceTimersByTimeAsync(QUIET);
    expect(link.isHandingOver(QUIET)).toBe(false);
    a.say({ type: "pc_call_waiting" });
    a.close(1012);
    expect(link.isHandingOver(QUIET)).toBe(false);
  });

  it("★ does not hold it back for a server whose turns find the app again, and tells both servers of the restart", async () => {
    const { a, b } = await handedOver();
    for (const s of [a, b]) s.say({ type: "ready", user: "u", instance: s === a ? "a" : "b", takes: ["restarting"], follows: true });
    a.say({ type: "pc_call_waiting" });
    expect(link.isHandingOver(QUIET)).toBe(false);
    link.restarting();
    expect([a, b].map((s) => s.sent.at(-1))).toEqual([{ type: "restarting" }, { type: "restarting" }]);
  });
});

describe("where a message goes with two sockets", () => {
  it("★ an approved call runs on the server that waits for it; one that names none, or one gone, on the newest", async () => {
    const { a, b } = await handedOver();
    link.runCall("1", "a");
    link.runCall("2", "b");
    link.runCall("3");
    link.runCall("4", "gone");
    expect(a.sent.slice(1).map((m) => m["relayCallId"])).toEqual(["1"]);
    expect(b.sent.slice(1).map((m) => m["relayCallId"])).toEqual(["2", "3", "4"]);
  });

  it("a notice of a waiting call is read whichever server says it", async () => {
    let reads = 0;
    const { a, b } = await handedOver({ waiting: () => void reads++ });
    const before = reads;
    a.say({ type: "pc_call_waiting" });
    b.say({ type: "pc_call_waiting" });
    expect(reads - before).toBe(2);
  });

  it("★ a terminal stays on the server it was opened on, though both give the same number, and ends only with it", async () => {
    const domain = new DomainLink(() => null, { hostKey: async () => false, prompt: async () => null });
    const a = await linked({ extensions: [domain] });
    domain.useLink(link);
    const first = domain.openShell("acme", 80, 24);
    a.say({ type: "shell_opened", shell: 7, ref: "1" });
    a.say({ type: "draining" });
    await settle();
    const b = FakeSocket.all[1]!.up("b");
    const second = domain.openShell("acme", 80, 24);
    expect(b.sent.at(-1)).toMatchObject({ type: "shell_open" });
    b.say({ type: "shell_opened", shell: 7, ref: "1" });
    const got = { a: "", b: "", endA: "", endB: "" };
    const [sa, sb] = [await first, await second];
    sa.onOutput((d) => (got.a += d));
    sb.onOutput((d) => (got.b += d));
    sa.onExit((m) => (got.endA = m));
    sb.onExit((m) => (got.endB = m));
    a.say({ type: "shell_output", shell: 7, data: "from a" });
    b.say({ type: "shell_output", shell: 7, data: "from b" });
    sa.write("to a");
    sb.write("to b");
    expect([got.a, got.b]).toEqual(["from a", "from b"]);
    expect([a.sent.at(-1)!["data"], b.sent.at(-1)!["data"]]).toEqual(["to a", "to b"]);
    a.close(1012);
    expect(got.endA).not.toBe("");
    expect(got.endB).toBe("");
  });

  it("an extension is told which socket dropped, and answers on the one asked", async () => {
    const asked: LinkPort[] = [];
    const downs: LinkPort[] = [];
    const ext: LinkExtension = { onMessage: (m, port) => (asked.push(port), port.send({ type: "pong", to: m["n"] })), onDown: (_r, _w, port) => downs.push(port) };
    const { a, b } = await handedOver({ extensions: [ext] });
    a.say({ type: "ping", n: 1 });
    b.say({ type: "ping", n: 2 });
    expect([a.sent.at(-1), b.sent.at(-1)]).toEqual([{ type: "pong", to: 1 }, { type: "pong", to: 2 }]);
    a.close(1012);
    expect(downs).toEqual([asked[0]]);
  });
});

describe("a server that says nothing of this", () => {
  it("an older server is served by one socket, opened again 5 s after it closes, and never told of a second", async () => {
    const a = await linked({}, undefined);
    a.close(1012);
    expect(link.isReady()).toBe(false);
    await vi.advanceTimersByTimeAsync(RECONNECT_MS);
    expect(FakeSocket.all).toHaveLength(2);
    expect(FakeSocket.all[1]!.up().sent).toEqual([{ type: "hello", device: "pc1", version: "0.0.1", handover: true }]);
    expect(link.runCall(9)).toBe(true);
  });
});
