import { describe, expect, it } from "vitest";
import { describeForward, parseForward, parseSocksConnect, parseSocksGreeting, socksReply } from "../src/core/forward";

// Purpose: a terminal tab's port forwards in OpenSSH's own spelling — loopback unless an address is written — and the SOCKS5
// end of a dynamic one.

describe("parseForward", () => {
  it("reads L, R and D in OpenSSH's spelling, defaulting to the loopback", () => {
    expect(parseForward("L 8080:localhost:80")).toEqual({ kind: "local", bindHost: "127.0.0.1", bindPort: 8080, host: "localhost", port: 80 });
    expect(parseForward("-R 0.0.0.0:9000:127.0.0.1:3000")).toEqual({ kind: "remote", bindHost: "0.0.0.0", bindPort: 9000, host: "127.0.0.1", port: 3000 });
    expect(parseForward("R 9000:db:5432")).toEqual({ kind: "remote", bindHost: "localhost", bindPort: 9000, host: "db", port: 5432 });
    expect(parseForward("d 1080")).toEqual({ kind: "dynamic", bindHost: "127.0.0.1", bindPort: 1080 });
    expect(parseForward("D [::1]:1080")).toEqual({ kind: "dynamic", bindHost: "::1", bindPort: 1080 });
    expect(parseForward("L 5432:[fd00::5]:5432")).toEqual({ kind: "local", bindHost: "127.0.0.1", bindPort: 5432, host: "fd00::5", port: 5432 });
  });
  it("lets only a remote forward ask for any port (0)", () => {
    expect(parseForward("R 0:localhost:3000").bindPort).toBe(0);
    expect(() => parseForward("L 0:localhost:80")).toThrow();
  });
  it("refuses everything else", () => {
    for (const bad of ["", "X 1:a:2", "L 8080", "L 8080:host", "L a:host:80", "L 8080:host:99999", "D 1:2:3", "L [::1:80:h:1", "L 1:h:2 extra"]) {
      expect(() => parseForward(bad), bad).toThrow();
    }
  });
  it("describes a forward", () => {
    expect(describeForward(parseForward("L 8080:localhost:80"))).toBe("L 127.0.0.1:8080 → localhost:80");
    expect(describeForward(parseForward("D [::1]:1080"))).toBe("D [::1]:1080 (SOCKS5)");
  });
});

describe("the SOCKS5 server side of D", () => {
  it("waits for a whole greeting and sees whether no-auth is offered", () => {
    expect(parseSocksGreeting(Buffer.from([5]))).toBeNull();
    expect(parseSocksGreeting(Buffer.from([5, 2, 0]))).toBeNull();
    expect(parseSocksGreeting(Buffer.from([5, 2, 2, 0]))).toEqual({ length: 4, noAuth: true });
    expect(parseSocksGreeting(Buffer.from([5, 1, 2]))).toEqual({ length: 3, noAuth: false });
    expect(() => parseSocksGreeting(Buffer.from([4, 1]))).toThrow();
  });
  it("reads CONNECT for a name, IPv4 and IPv6", () => {
    expect(parseSocksConnect(Buffer.from([5, 1, 0, 3, 2, 97, 98, 0, 80]))).toEqual({ length: 9, host: "ab", port: 80 });
    expect(parseSocksConnect(Buffer.from([5, 1, 0, 1, 10, 0, 0, 1, 0x1f, 0x90]))).toEqual({ length: 10, host: "10.0.0.1", port: 8080 });
    expect(parseSocksConnect(Buffer.from([5, 1, 0, 4, ...Array(15).fill(0), 1, 0, 22]))).toEqual({ length: 22, host: "0:0:0:0:0:0:0:1", port: 22 });
    expect(parseSocksConnect(Buffer.from([5, 1, 0, 3, 5, 97]))).toBeNull();
    expect(() => parseSocksConnect(Buffer.from([5, 2, 0, 1, 0, 0, 0, 0, 0, 0]))).toThrow(/CONNECT/);
    expect([...socksReply(0)]).toEqual([5, 0, 0, 1, 0, 0, 0, 0, 0, 0]);
  });
});
