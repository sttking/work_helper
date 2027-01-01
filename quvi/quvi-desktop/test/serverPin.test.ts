import { describe, expect, it } from "vitest";
import { authOf, checkOpen, describeServerPin, endpointsFromDomain, endpointsFromQuring, sameEndpoints, type ServerPin } from "../src/core/serverPin";

const pin: ServerPin = {
  domain: "bank",
  endpoints: [{ host: "bastion.bank", port: 2222 }, { host: "10.0.0.5", port: 22 }],
  dir: "/opt/quvi",
  pinnedAt: "2026-11-06T00:00:00Z",
};

describe("which address a relay may open", () => {
  it("allows the pinned target and jump of that domain", () => {
    expect(checkOpen(pin, "bank", "10.0.0.5", 22)).toBeNull();
    expect(checkOpen(pin, "bank", "BASTION.bank", 2222)).toBeNull();
  });
  it("refuses another port, another host, another domain, no pin", () => {
    expect(checkOpen(pin, "bank", "10.0.0.5", 2222)).not.toBeNull();
    expect(checkOpen(pin, "bank", "10.0.0.6", 22)).not.toBeNull();
    expect(checkOpen(pin, "bank", "127.0.0.1", 22)).not.toBeNull();
    expect(checkOpen(pin, "other", "10.0.0.5", 22)).not.toBeNull();
    expect(checkOpen(null, "bank", "10.0.0.5", 22)).not.toBeNull();
  });
  it("refuses malformed addresses", () => {
    expect(checkOpen(pin, "bank", "", 22)).not.toBeNull();
    expect(checkOpen(pin, "bank", "10.0.0.5", "22")).not.toBeNull();
    expect(checkOpen(pin, "bank", "10.0.0.5", 22.5)).not.toBeNull();
    expect(checkOpen(pin, "bank", 5, 22)).not.toBeNull();
  });
  it("compares IPv6 with or without brackets", () => {
    const v6: ServerPin = { ...pin, endpoints: [{ host: "fd00::5", port: 22 }] };
    expect(checkOpen(v6, "bank", "[FD00::5]", 22)).toBeNull();
  });
});

describe("addresses of a domain", () => {
  it("reads quring's OpenSSH destinations, default port 22", () => {
    expect(endpointsFromQuring({ host: "user1@10.0.0.5", dir: "/opt", jumpHost: "ops@bastion.bank:2222" })).toEqual(pin.endpoints);
    expect(endpointsFromQuring({ host: "10.0.0.5:2200", dir: "/opt", jumpHost: null })).toEqual([{ host: "10.0.0.5", port: 2200 }]);
  });
  it("reads a domains row", () => {
    expect(endpointsFromDomain({ host: "10.0.0.5", port: 22 }, { host: "bastion.bank", port: 2222 })).toEqual(pin.endpoints);
    expect(endpointsFromDomain({ host: "10.0.0.5" }, null)).toEqual([{ host: "10.0.0.5", port: 22 }]);
    expect(() => endpointsFromDomain({ host: "10.0.0.5", port: 70000 }, null)).toThrow();
  });
  it("compares in order", () => {
    expect(sameEndpoints(pin.endpoints, [{ host: "Bastion.Bank", port: 2222 }, { host: "10.0.0.5", port: 22 }])).toBe(true);
    expect(sameEndpoints(pin.endpoints, [...pin.endpoints].reverse())).toBe(false);
    expect(sameEndpoints(pin.endpoints, pin.endpoints.slice(1))).toBe(false);
  });
  it("describes the route", () => {
    expect(describeServerPin(pin)).toBe("10.0.0.5:22 (경유 bastion.bank:2222)");
  });
});

describe("how a domain authenticates, as the app routes a terminal or [앱으로 보내기]", () => {
  it("follows quring's answer for the domain when there is one", () => {
    expect(authOf({ auth: "password" }, false, true)).toBe("password");
    expect(authOf({ auth: "key" }, true, false)).toBe("key");
  });
  it("without an answer, only a domain pinned here address-only alone goes to quring", () => {
    expect(authOf(undefined, true, false)).toBe("password");
    expect(authOf(undefined, true, true)).toBe("key");
    expect(authOf(undefined, false, false)).toBe("key");
    expect(authOf(undefined, false, true)).toBe("key");
  });
});
