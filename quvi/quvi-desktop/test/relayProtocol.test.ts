import { describe, expect, it } from "vitest";
import { decodeFrame, encodeFrame, parseServerMessage, relayUrl } from "../src/core/relayProtocol";

describe("channel frames", () => {
  it("round-trips a channel and its bytes, channel big-endian", () => {
    const f = encodeFrame(0x01020304, Buffer.from("hello"));
    expect([...f.subarray(0, 4)]).toEqual([1, 2, 3, 4]);
    const d = decodeFrame(f)!;
    expect(d.channel).toBe(0x01020304);
    expect(Buffer.from(d.payload).toString()).toBe("hello");
  });
  it("carries an empty payload and the largest channel", () => {
    const f = encodeFrame(0xffffffff, new Uint8Array(0));
    expect(f.length).toBe(4);
    expect(decodeFrame(f)!.channel).toBe(0xffffffff);
    expect(decodeFrame(f)!.payload.length).toBe(0);
  });
  it("decodes a view into a bigger buffer by its own offset", () => {
    const big = Buffer.concat([Buffer.from([9, 9]), encodeFrame(7, Buffer.from([1, 2]))]);
    const d = decodeFrame(big.subarray(2))!;
    expect(d.channel).toBe(7);
    expect([...d.payload]).toEqual([1, 2]);
  });
  it("refuses a short frame and a bad channel", () => {
    expect(decodeFrame(new Uint8Array([0, 0, 1]))).toBeNull();
    expect(() => encodeFrame(-1, Buffer.alloc(0))).toThrow();
    expect(() => encodeFrame(2 ** 32, Buffer.alloc(0))).toThrow();
  });
});

const shell = (text: string) => {
  const m = parseServerMessage(text);
  return m && "shell" in m ? m.shell : m;
};

describe("control messages", () => {
  it("reads the messages the shell serves", () => {
    expect(shell('{"type":"ready"}')).toEqual({ type: "ready" });
    expect(shell('{"type":"pc_call_waiting"}')).toEqual({ type: "pc_call_waiting" });
    expect(shell('{"type":"pc_call_over","id":"7"}')).toEqual({ type: "pc_call_over", id: "7" });
    expect(shell('{"type":"pc_call_over"}')).toBeNull();
    expect(shell('{"type":"open","channel":3,"domain":"domain1","host":"10.0.0.1","port":22}')).toEqual({
      type: "open", channel: 3, domain: "domain1", host: "10.0.0.1", port: 22,
    });
    expect(shell('{"type":"close","channel":3}')).toEqual({ type: "close", channel: 3 });
    expect(shell('{"type":"run_result","relayCallId":"12","ok":false,"error":"x"}')).toEqual({ type: "run_result", relayCallId: "12", ok: false, error: "x" });
    expect(shell('{"type":"error","reason":"bad"}')).toEqual({ type: "error", reason: "bad" });
  });
  it("hands a message of another kind on as it came, for an extension to take", () => {
    const m = parseServerMessage('{"type":"shell_output","shell":4,"data":"$ "}');
    expect(m).toEqual({ extension: { type: "shell_output", shell: 4, data: "$ " } });
    expect(parseServerMessage('{"type":"exec","command":"rm -rf /"}')).toEqual({ extension: { type: "exec", command: "rm -rf /" } });
  });
  it("★ drops a message of a kind the shell reads when it is malformed, never handing it on as an extension's", () => {
    for (const text of [
      '{"type":"open","channel":"3","domain":"domain1","host":"h","port":22}',
      '{"type":"open","channel":1.5,"domain":"domain1","host":"h","port":22}',
      '{"type":"close","channel":-1}',
      '{"type":"run_result","relayCallId":5,"ok":true}',
    ]) {
      expect(parseServerMessage(text), text).toBeNull();
    }
  });
  it("ignores what is not a message", () => {
    expect(parseServerMessage("not json")).toBeNull();
    expect(parseServerMessage("[1]")).toBeNull();
    expect(parseServerMessage('{"channel":3}')).toBeNull();
    expect(parseServerMessage('{"type":5}')).toBeNull();
  });
  it("derives the socket address from the server origin", () => {
    expect(relayUrl("https://quring.example")).toBe("wss://quring.example/native/relay");
    expect(relayUrl("http://localhost:8080")).toBe("ws://localhost:8080/native/relay");
  });
});

describe("an open for the network through the PC", () => {
  it("keeps net's conversation, title and what asked, and the top-level domain as it came", () => {
    const net = { session: "conv-0123456789ab", title: "ERP check", from: "mcp" };
    const m = shell(JSON.stringify({ type: "open", channel: 5, domain: "", host: "erp.internal", port: 443, net }));
    expect(m).toEqual({ type: "open", channel: 5, domain: "", host: "erp.internal", port: 443, net });
    const untitled = shell(JSON.stringify({ type: "open", channel: 5, domain: "", host: "10.1.2.3", port: 443, net: { session: "s", title: null, from: "quvi" } }));
    expect(untitled).toMatchObject({ net: { session: "s", title: null, from: "quvi" } });
  });
  it("★ keeps a malformed net as a tag with no conversation, so it is refused rather than read as an open for the domain", () => {
    for (const net of ["domain1", { domain: "domain1", name: "erp-api" }, { session: "s", title: null, from: "elsewhere" }, { session: 3, from: "sandbox" }]) {
      const m = shell(JSON.stringify({ type: "open", channel: 5, domain: "domain1", host: "10.1.2.3", port: 443, net }));
      expect(m, JSON.stringify(net)).toMatchObject({ type: "open", net: { session: "" } });
    }
  });
  it("adds no net to an open without one", () => {
    const m = shell(JSON.stringify({ type: "open", channel: 1, domain: "domain1", host: "10.0.0.5", port: 22 }));
    expect(m).not.toHaveProperty("net");
    expect(m).not.toHaveProperty("mcp");
  });
  it("★ keeps any mcp, however malformed, so the retired MCP relay is refused rather than read as an open for the domain", () => {
    for (const mcp of [{ id: 3, name: "erp" }, "x", { id: -1 }]) {
      const m = shell(JSON.stringify({ type: "open", channel: 1, domain: "domain1", host: "10.0.0.5", port: 443, mcp }));
      expect(m, JSON.stringify(mcp)).toHaveProperty("mcp");
    }
  });
});
