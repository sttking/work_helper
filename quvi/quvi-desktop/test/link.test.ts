import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { LinkExtension } from "../src/main/relay/link";

// The shell's relay link with a fake extension on it (main/relay/link.ts): the shell reads its own messages, hands every
// other one to the extensions, opens a domain's channel only through the extension that owns it, and ends what it holds
// with the socket.

vi.mock("../src/main/config", () => ({ SERVER_ORIGIN: "https://console.test" }));
const { ServerLink, closesKept } = await import("../src/main/relay/link");

class FakeSocket {
  static last: FakeSocket;
  readyState = 1;
  bufferedAmount = 0;
  binaryType = "";
  sent: string[] = [];
  onopen: (() => void) | null = null;
  onmessage: ((ev: { data: unknown }) => void) | null = null;
  onclose: (() => void) | null = null;
  onerror: (() => void) | null = null;
  constructor(
    readonly url: string,
    readonly init: { headers: Record<string, string> },
  ) {
    FakeSocket.last = this;
  }
  send(d: string | ArrayBuffer) {
    if (typeof d === "string") this.sent.push(d);
  }
  close() {
    this.onclose?.();
  }
  say(m: unknown) {
    this.onmessage?.({ data: JSON.stringify(m) });
  }
  sentTypes() {
    return this.sent.map((s) => (JSON.parse(s) as { type: string }).type);
  }
}

const api = { sessionCookie: async () => "cookie1" } as never;
const tick = () => new Promise((r) => setTimeout(r, 0));

beforeEach(() => {
  vi.stubGlobal("WebSocket", FakeSocket);
});
afterEach(() => {
  vi.unstubAllGlobals();
});

async function started(opts: ConstructorParameters<typeof ServerLink>[3] = {}) {
  const link = new ServerLink(api, "pc1", "0.0.1", opts);
  link.start();
  await tick();
  const ws = FakeSocket.last;
  ws.onopen?.();
  return { link, ws };
}

describe("the link", () => {
  it("opens with the session cookie and the server's origin, says hello, and is ready when the server says so", async () => {
    const { link, ws } = await started();
    expect(ws.url).toBe("wss://console.test/native/relay");
    expect(ws.init.headers).toEqual({ Cookie: "quvi_login=cookie1", Origin: "https://console.test" });
    expect(JSON.parse(ws.sent[0]!)).toEqual({ type: "hello", device: "pc1", version: "0.0.1", handover: true });
    expect(link.isReady()).toBe(false);
    ws.say({ type: "ready" });
    expect(link.isReady()).toBe(true);
    link.stop();
  });

  it("reads the waiting calls when the link is ready and each time the server says one is waiting — the live stream's old job", async () => {
    let reads = 0;
    const { link, ws } = await started({ waiting: () => void reads++ });
    expect(reads).toBe(0);
    ws.say({ type: "ready" });
    expect(reads).toBe(1);
    ws.say({ type: "pc_call_waiting" });
    ws.say({ type: "pc_call_waiting" });
    expect(reads).toBe(3);
    link.stop();
  });

  it("tells whether it dropped or was stopped, and only a stop closes what is kept for the conversations", async () => {
    const { link, ws } = await started();
    const why: string[] = [];
    link.onDown((w) => why.push(w));
    ws.close();
    link.stop();
    expect(why).toEqual(["dropped", "stopped"]);
    expect([closesKept("dropped"), closesKept("stopped")]).toEqual([false, true]);
  });

  it("★ refuses an MCP relay open and a network open the app does not serve, with no extension asked", async () => {
    const open = vi.fn(() => null);
    const { link, ws } = await started({ extensions: [{ onMessage: () => false, open }] });
    ws.say({ type: "open", channel: 1, domain: "d", host: "h", port: 1, mcp: { id: 1, name: "x" } });
    ws.say({ type: "open", channel: 2, domain: "", host: "h", port: 1, net: { session: "s", title: null, from: "sandbox" } });
    expect(ws.sentTypes().slice(1)).toEqual(["open_failed", "open_failed"]);
    expect(open).not.toHaveBeenCalled();
    link.stop();
  });

  it("★ refuses a domain's channel when no extension owns the domain", async () => {
    const { link, ws } = await started();
    ws.say({ type: "open", channel: 3, domain: "domain1", host: "10.0.0.1", port: 22 });
    expect(JSON.parse(ws.sent.at(-1)!)).toMatchObject({ type: "open_failed", channel: 3 });
    link.stop();
  });

  it("asks the extension that owns a domain, and carries what it refuses back in its words", async () => {
    const ext: LinkExtension = { onMessage: () => false, open: (d) => (d === "domain1" ? { refused: "not pinned" } : null) };
    const { link, ws } = await started({ extensions: [ext] });
    ws.say({ type: "open", channel: 4, domain: "domain1", host: "10.0.0.1", port: 22 });
    expect(JSON.parse(ws.sent.at(-1)!)).toEqual({ type: "open_failed", channel: 4, reason: "not pinned" });
    link.stop();
  });

  it("hands a message the shell does not read to the extensions in order, until one takes it, and may answer on the socket", async () => {
    const seen: string[] = [];
    const first: LinkExtension = { onMessage: (m) => (seen.push(`a:${m.type}`), false) };
    const second: LinkExtension = { onMessage: (m, port) => (seen.push(`b:${m.type}`), port.send({ type: "pong" })) };
    const third: LinkExtension = { onMessage: (m) => (seen.push(`c:${m.type}`), true) };
    const { link, ws } = await started({ extensions: [first, second, third] });
    ws.say({ type: "ping" });
    expect(seen).toEqual(["a:ping", "b:ping"]);
    expect(ws.sentTypes().at(-1)).toBe("pong");
    link.stop();
  });

  it("ignores a message nobody takes, and an extension that throws takes nothing down", async () => {
    const boom: LinkExtension = { onMessage: () => { throw new Error("bug"); }, onDown: () => { throw new Error("bug"); } };
    const { link, ws } = await started({ extensions: [boom] });
    expect(() => ws.say({ type: "ping" })).not.toThrow();
    expect(() => link.stop()).not.toThrow();
  });

  it("tells every extension the link ended, with why", async () => {
    const downs: string[] = [];
    const ext: LinkExtension = { onMessage: () => false, onDown: (reason, why) => downs.push(`${why}:${reason}`) };
    const { link, ws } = await started({ extensions: [ext] });
    ws.close();
    link.stop();
    expect(downs).toEqual(["dropped:QUVI와의 연결이 끊겼어요.", "stopped:QUVI와의 연결을 닫았어요."]);
  });

  it("reads how a run the server kept ended", async () => {
    const results: unknown[] = [];
    const { link, ws } = await started({ runResult: (m) => results.push(m) });
    ws.say({ type: "run_result", relayCallId: "9", ok: false, error: "x" });
    expect(results).toEqual([{ type: "run_result", relayCallId: "9", ok: false, error: "x" }]);
    expect(link.runCall(9)).toBe(true);
    expect(JSON.parse(ws.sent.at(-1)!)).toEqual({ type: "run_call", relayCallId: "9" });
    link.stop();
  });
});
