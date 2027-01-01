import { describe, expect, it } from "vitest";
import type { SshReachRow } from "../contracts/src/ssh";
import { checkAddress, checkPort, checkUser, keyRouteOf, parseReachRow, sameVia, viaDrift } from "../src/core/reach";

const jumpRow: SshReachRow = {
  host: "bank",
  address: "10.20.0.5",
  port: 22,
  user: null,
  route: "jump",
  jump: { host: "jump", address: "198.51.100.30", port: 22, user: "jump" },
};
const vpnRow: SshReachRow = { host: "bank", address: "192.168.10.5", port: 22, user: null, route: "customer_vpn" };

describe("strict checks", () => {
  it("takes IPv4 literals and DNS names as written", () => {
    expect(checkAddress("10.0.0.1", "a")).toBe("10.0.0.1");
    expect(checkAddress("jump.example.com", "a")).toBe("jump.example.com");
    expect(() => checkAddress("jump.example.com", "a", false)).toThrow();
  });
  it("refuses anything a shell or cmd.exe could read", () => {
    for (const bad of ["", " 10.0.0.1", "10.0.0.256", "1.2.3", "a;b", "a&b", "a|b", "$(x)", "a b", "-oProxyCommand=x", "a\"b", "%PATH%", "u@h", "a\nb"]) {
      expect(() => checkAddress(bad, "a")).toThrow();
    }
    for (const bad of ["", "-l", ".x", "a b", "a;b", "a$b", "a'b", "a@b", "a%b", "x".repeat(65)]) expect(() => checkUser(bad, "u")).toThrow();
    for (const bad of [0, 65536, 22.5, "22", null]) expect(() => checkPort(bad, "p")).toThrow();
    expect(checkUser("ubuntu", "u")).toBe("ubuntu");
    expect(checkUser("svc_deploy-1.a", "u")).toBe("svc_deploy-1.a");
  });
  it("needs an IPv4 target on the jump route", () => {
    expect(() => parseReachRow({ ...jumpRow, address: "bank.internal" })).toThrow();
    expect(parseReachRow({ ...vpnRow, address: "bank.internal" }).address).toBe("bank.internal");
  });
});

describe("a key domain's route", () => {
  it("goes through control-plane's jump VM on the jump route", () => {
    expect(keyRouteOf(jumpRow)).toEqual({
      route: "jump",
      via: { jump: { host: "198.51.100.30", port: 22, user: "jump", name: "jump" }, address: "10.20.0.5", port: 22, targets: [{ address: "10.20.0.5", port: 22 }] },
    });
  });
  it("★ keeps a jump without control-plane's name for it (its leg then asks for the domain), refuses a malformed name", () => {
    const { host: _, ...unnamed } = jumpRow.jump!;
    expect(keyRouteOf({ ...jumpRow, jump: unnamed })).toEqual({
      route: "jump",
      via: { jump: { host: "198.51.100.30", port: 22, user: "jump" }, address: "10.20.0.5", port: 22, targets: [{ address: "10.20.0.5", port: 22 }] },
    });
    expect(() => parseReachRow({ ...jumpRow, jump: { ...jumpRow.jump, host: "jump; rm" } })).toThrow();
  });
  it("★ carries every address control-plane opened for the project, and refuses a malformed one", () => {
    const targets = [{ address: "10.20.0.5", port: 22 }, { address: "10.20.0.6", port: 2002 }];
    const r = keyRouteOf({ ...jumpRow, targets });
    expect(r.route === "jump" ? r.via.targets : null).toEqual(targets);
    expect(() => parseReachRow({ ...jumpRow, targets: [{ address: "bank.internal", port: 22 }] })).toThrow();
    expect(() => parseReachRow({ ...jumpRow, targets: "10.20.0.6:22" })).toThrow();
  });
  it("goes straight to the pinned target on customer_vpn or without a row", () => {
    expect(keyRouteOf(vpnRow)).toEqual({ route: "direct" });
    expect(keyRouteOf(null)).toEqual({ route: "direct" });
    expect(keyRouteOf(undefined)).toEqual({ route: "direct" });
  });
  it("throws on a jump row without its jump", () => {
    expect(() => keyRouteOf({ ...jumpRow, jump: null })).toThrow();
  });
});

describe("a pinned route against control-plane's", () => {
  const via = { jump: { host: "198.51.100.30", port: 22, user: "jump" }, address: "10.20.0.5", port: 22 };
  it("agrees when nothing moved, or when control-plane's answer is not known", () => {
    expect(viaDrift("bank", via, keyRouteOf(jumpRow))).toBeNull();
    expect(viaDrift("bank", null, keyRouteOf(vpnRow))).toBeNull();
    expect(viaDrift("bank", undefined, { route: "direct" })).toBeNull();
    expect(viaDrift("bank", via, undefined)).toBeNull();
  });
  it("refuses a route that changed", () => {
    expect(viaDrift("bank", null, keyRouteOf(jumpRow))).toMatch(/등록: 직접 연결/);
    expect(viaDrift("bank", via, keyRouteOf(vpnRow))).toMatch(/지금: 직접 연결/);
    expect(viaDrift("bank", via, keyRouteOf({ ...jumpRow, address: "10.20.0.6" }))).not.toBeNull();
    expect(sameVia(via, { ...via, jump: { ...via.jump, user: "other" } })).toBe(false);
  });
});
