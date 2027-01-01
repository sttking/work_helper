import net from "node:net";
import { afterEach, describe, expect, it } from "vitest";
import { describeFirstHop, httpConnectRequest, ipv6Bytes, openProxyTunnel, socks5ConnectRequest, validateFirstHop } from "../src/core/proxy";

describe("first hop settings", () => {
  it("takes none as a direct connection", () => {
    expect(validateFirstHop(undefined)).toBeNull();
    expect(validateFirstHop({ kind: "none", command: "ignored" })).toBeNull();
  });
  it("★ refuses a ProxyCommand — a typed command could open the connection with a personal key (ADR d0aw9x)", () => {
    expect(() => validateFirstHop({ kind: "command", command: "nc -x p:1080 %h %p" })).toThrow(/ProxyCommand/);
    expect(() => validateFirstHop({ kind: "command", command: "ssh -i ~/.ssh/id_ed25519 -W %h:%p bastion" })).toThrow();
  });
  it("validates a SOCKS5 or HTTP proxy, and ★ drops any proxy user or password — the PC keeps no credential (ADR d0aw9x)", () => {
    expect(validateFirstHop({ kind: "socks5", host: "proxy", port: "1080", username: "", password: "" })).toEqual({ kind: "socks5", host: "proxy", port: 1080 });
    expect(validateFirstHop({ kind: "http", host: "p", port: 3128, username: "u", password: "pw" })).toEqual({ kind: "http", host: "p", port: 3128 });
    expect(() => validateFirstHop({ kind: "http", host: "", port: 3128 })).toThrow();
    expect(() => validateFirstHop({ kind: "socks5", host: "p", port: 0 })).toThrow();
    expect(() => validateFirstHop({ kind: "tor" })).toThrow();
  });
  it("describes the route", () => {
    expect(describeFirstHop(null)).toBe("직접 연결");
    expect(describeFirstHop({ kind: "socks5", host: "p", port: 1080 })).toBe("SOCKS5 p:1080");
  });
});

describe("proxy wire format", () => {
  it("writes SOCKS5 CONNECT for names, IPv4 and IPv6", () => {
    expect([...socks5ConnectRequest("1.2.3.4", 22)]).toEqual([5, 1, 0, 1, 1, 2, 3, 4, 0, 22]);
    expect([...socks5ConnectRequest("ab", 2222)]).toEqual([5, 1, 0, 3, 2, 97, 98, 0x08, 0xae]);
    expect(socks5ConnectRequest("::1", 22).subarray(3, 4)[0]).toBe(4);
    expect([...ipv6Bytes("fe80::1")]).toEqual([0xfe, 0x80, ...Array(13).fill(0), 1]);
  });
  it("writes HTTP CONNECT, with no Proxy-Authorization", () => {
    expect(httpConnectRequest("h", 22)).toBe("CONNECT h:22 HTTP/1.1\r\nHost: h:22\r\n\r\n");
    expect(httpConnectRequest("::1", 22)).toBe("CONNECT [::1]:22 HTTP/1.1\r\nHost: [::1]:22\r\n\r\n");
  });
});

describe("openProxyTunnel against local proxies", () => {
  const servers: net.Server[] = [];
  afterEach(() => servers.splice(0).forEach((s) => s.close()));
  const listen = (onConn: (s: net.Socket) => void) =>
    new Promise<number>((resolve) => {
      const s = net.createServer(onConn);
      servers.push(s);
      s.listen(0, "127.0.0.1", () => resolve((s.address() as net.AddressInfo).port));
    });
  const readAll = (s: net.Socket) => new Promise<string>((r) => { let b = ""; s.on("data", (d) => (b += d)); s.on("end", () => r(b)); });

  it("goes through SOCKS5 offering no authentication only, and keeps bytes sent right after the reply", async () => {
    const port = await listen((s) => {
      let step = 0;
      s.on("data", (d) => {
        if (step === 0) { expect([...d]).toEqual([5, 1, 0]); s.write(Buffer.from([5, 0])); }
        if (step === 1) {
          expect([...d]).toEqual([...socks5ConnectRequest("target", 22)]);
          s.end(Buffer.concat([Buffer.from([5, 0, 0, 1, 0, 0, 0, 0, 0, 0]), Buffer.from("SSH-2.0-test\r\n")]));
        }
        step++;
      });
    });
    const sock = await openProxyTunnel({ kind: "socks5", host: "127.0.0.1", port }, "target", 22);
    expect(await readAll(sock.resume())).toBe("SSH-2.0-test\r\n");
  });

  it("refuses a SOCKS5 proxy that wants a user and password", async () => {
    const port = await listen((s) => s.on("data", () => s.write(Buffer.from([5, 0xff]))));
    await expect(openProxyTunnel({ kind: "socks5", host: "127.0.0.1", port }, "t", 22)).rejects.toThrow(/인증을 요구/);
  });

  it("reports a SOCKS5 refusal", async () => {
    const port = await listen((s) => {
      let step = 0;
      s.on("data", () => (step++ === 0 ? s.write(Buffer.from([5, 0])) : s.write(Buffer.from([5, 5, 0, 1, 0, 0, 0, 0, 0, 0]))));
    });
    await expect(openProxyTunnel({ kind: "socks5", host: "127.0.0.1", port }, "t", 22)).rejects.toThrow(/connection refused/);
  });

  it("goes through HTTP CONNECT", async () => {
    const port = await listen((s) =>
      s.once("data", (d) => {
        expect(d.toString()).toBe(httpConnectRequest("target", 22));
        s.end("HTTP/1.1 200 Connection established\r\n\r\nSSH-2.0-x\r\n");
      }),
    );
    const sock = await openProxyTunnel({ kind: "http", host: "127.0.0.1", port }, "target", 22);
    expect(await readAll(sock.resume())).toBe("SSH-2.0-x\r\n");
  });

  it("reports an HTTP refusal", async () => {
    const port = await listen((s) => s.once("data", () => s.end("HTTP/1.1 407 Proxy Authentication Required\r\n\r\n")));
    await expect(openProxyTunnel({ kind: "http", host: "127.0.0.1", port }, "t", 22)).rejects.toThrow(/407/);
  });
});
