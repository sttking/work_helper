import { describe, expect, it } from "vitest";
import { describeRoute, describeRow, hostAction, knownHostKey, parseHostRow, parseHostsAnswer, resolveRoute } from "../src/core/hosts";

const vpn = { host: "kite-core", address: "100.64.0.10", port: 22, user: "wonow", route: "vpn", tier: 2 };
const jump = {
  host: "qap-core",
  address: "10.178.0.20",
  port: 22,
  user: "wonow",
  route: "jump",
  tier: 1,
  jump: { host: "jump", address: "198.51.100.30", port: 2222, user: "jump" },
};
const customer = { host: "bank", address: "192.168.10.5", port: 22, user: null, route: "customer_vpn" };

describe("hosts route resolution", () => {
  it("goes straight to a vpn host", () => {
    expect(resolveRoute(parseHostRow(vpn))).toEqual([{ host: "100.64.0.10", port: 22, user: "wonow" }]);
  });
  it("goes through the jump VM first for a jump route — a Tier-1 host's own leg marked for the step-up, the jump leg not", () => {
    expect(resolveRoute(parseHostRow(jump))).toEqual([
      { host: "198.51.100.30", port: 2222, user: "jump", name: "jump" },
      { host: "10.178.0.20", port: 22, user: "wonow", stepUp: true },
    ]);
    expect(describeRoute(resolveRoute(parseHostRow(jump)))).toBe("wonow@10.178.0.20:22 (경유 jump@198.51.100.30:2222)");
  });
  it("has no route to a row without an account", () => {
    expect(() => resolveRoute(parseHostRow(customer))).toThrow();
    expect(describeRow(parseHostRow(customer))).toBe("(계정 미선언)@192.168.10.5:22");
  });
  it("refuses malformed rows", () => {
    expect(() => parseHostRow({ ...jump, jump: undefined })).toThrow();
    expect(() => parseHostRow({ ...vpn, route: "direct" })).toThrow();
    expect(() => parseHostRow({ ...vpn, port: 0 })).toThrow();
    expect(() => parseHostRow({ ...vpn, port: undefined })).toThrow();
    expect(() => parseHostRow({ ...vpn, user: "a b" })).toThrow();
    expect(() => parseHostRow({ ...vpn, address: "x@y" })).toThrow();
    expect(() => parseHostRow({ ...vpn, host: "" })).toThrow();
  });
});

describe("what 서버 opens (ADR d0aw9x, decided 2026-11-07)", () => {
  it("★ the app's own windows for every host with an account, Tier-1 included — no OS ssh; nothing without an account", () => {
    expect(hostAction(parseHostRow(vpn))).toBe("app");
    expect(hostAction(parseHostRow(jump))).toBe("app");
    expect(hostAction(parseHostRow(customer))).toBe("none");
  });
  it("tolerates an app_key field of either value and ignores it", () => {
    for (const app_key of [true, false, "x", undefined]) {
      const row = parseHostRow({ ...jump, app_key });
      expect(row).not.toHaveProperty("app_key");
      expect(hostAction(row)).toBe("app");
      expect(resolveRoute(row)[1]).toMatchObject({ stepUp: true });
    }
    expect(resolveRoute(parseHostRow({ ...vpn, app_key: false }))).toEqual([{ host: "100.64.0.10", port: 22, user: "wonow" }]);
  });
  it("★ fails closed on tier: no tier, or anything but a number of 2 or more, takes the step-up like Tier-1", () => {
    for (const tier of [undefined, null, 1, 0, "2", 1.5]) {
      expect(resolveRoute(parseHostRow({ ...vpn, tier })).at(-1), String(tier)).toMatchObject({ stepUp: true });
    }
    for (const tier of [2, 3, 5]) expect(resolveRoute(parseHostRow({ ...vpn, tier })).at(-1)).not.toHaveProperty("stepUp");
  });
});

describe("hosts answer", () => {
  it("reads no declaration", () => {
    expect(parseHostsAnswer({ available: false, generatedAt: null, hosts: [] })).toEqual({ available: false });
    expect(parseHostsAnswer(null)).toEqual({ available: false });
    expect(parseHostsAnswer([vpn])).toEqual({ available: false });
    expect(parseHostsAnswer({ hosts: [vpn] })).toEqual({ available: false });
  });
  it("reads rows, dropping bad ones", () => {
    const a = parseHostsAnswer({ available: true, generatedAt: "2026-11-06T00:00:00Z", hosts: [vpn, jump, { host: "bad" }] });
    expect(a.available && a.hosts.map((h) => h.host)).toEqual(["kite-core", "qap-core"]);
    expect(a.available && a.generatedAt).toBe("2026-11-06T00:00:00Z");
  });
  it("files host keys by host:port", () => {
    expect(knownHostKey({ host: "Jump.Example.com", port: 2222 })).toBe("jump.example.com:2222");
    expect(knownHostKey({ host: "fd00::1", port: 22 })).toBe("[fd00::1]:22");
  });
});
