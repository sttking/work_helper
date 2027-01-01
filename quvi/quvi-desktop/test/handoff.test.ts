import { describe, expect, it } from "vitest";
import { challengeOf, findSchemeArg, HandoffStates, loginUrl, newState, newVerifier, parseAuthUrl } from "../src/core/handoff";

describe("parseAuthUrl", () => {
  it("reads code and state from quring://auth", () => {
    expect(parseAuthUrl("quring://auth?code=abc&state=xyz")).toEqual({ code: "abc", state: "xyz" });
  });
  it("accepts the slash Windows may add after the host", () => {
    expect(parseAuthUrl("quring://auth/?code=abc&state=xyz")).toEqual({ code: "abc", state: "xyz" });
  });
  it("refuses other schemes, hosts, paths and missing parts", () => {
    expect(parseAuthUrl("https://auth?code=a&state=b")).toBeNull();
    expect(parseAuthUrl("quring://other?code=a&state=b")).toBeNull();
    expect(parseAuthUrl("quring://auth/x?code=a&state=b")).toBeNull();
    expect(parseAuthUrl("quring://auth?code=a")).toBeNull();
    expect(parseAuthUrl("quring://auth?state=b")).toBeNull();
    expect(parseAuthUrl("not a url")).toBeNull();
  });
});

describe("findSchemeArg", () => {
  it("finds the quring:// argument a second instance gets", () => {
    expect(findSchemeArg(["quring.exe", "--flag", "quring://auth?code=a&state=b"])).toBe("quring://auth?code=a&state=b");
    expect(findSchemeArg(["quring.exe", "--flag"])).toBeNull();
  });
});

describe("state and PKCE", () => {
  it("makes url-safe states and verifiers within 16–128 / 43–128 characters", () => {
    for (const v of [newState(), newVerifier()]) {
      expect(v).toMatch(/^[A-Za-z0-9_-]+$/);
      expect(v.length).toBeGreaterThanOrEqual(43);
      expect(v.length).toBeLessThanOrEqual(128);
    }
    expect(newState()).not.toBe(newState());
  });

  it("derives the S256 challenge as RFC 7636 appendix B does", () => {
    expect(challengeOf("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk")).toBe("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM");
  });

  it("gives back the verifier of an issued state once, and nothing for a foreign state", () => {
    const states = new HandoffStates();
    const a = states.issue();
    const b = states.issue();
    expect(a.state).not.toBe(b.state);
    expect(states.consume("someone-elses-state-value")).toBeNull();
    const verifier = states.consume(a.state);
    expect(verifier).not.toBeNull();
    expect(challengeOf(verifier!)).toBe(a.challenge);
    expect(states.consume(a.state)).toBeNull();
    expect(states.pending).toBe(1);
    states.clear();
    expect(states.consume(b.state)).toBeNull();
  });

  // incident 2026-12-23: after signing in, the app warned "이 앱이 시작하지 않은 로그인입니다" — the browser had handed back
  // a state the app had issued and already retired.
  it("tells a state it used or retired apart from one it never issued", () => {
    const states = new HandoffStates();
    const used = states.issue();
    const other = states.issue();
    states.consume(used.state);
    states.clear();
    expect(states.wasRetired(used.state)).toBe(true);
    expect(states.wasRetired(other.state)).toBe(true);
    expect(states.wasRetired("someone-elses-state-value")).toBe(false);
    expect(states.consume(used.state)).toBeNull();
  });
});

describe("loginUrl", () => {
  it("opens /native/login with the client, the state and the S256 challenge", () => {
    const u = new URL(loginUrl("https://quring.example", { state: "s-123", challenge: "c_456" }));
    expect(u.origin + u.pathname).toBe("https://quring.example/native/login");
    expect(Object.fromEntries(u.searchParams)).toEqual({ client: "desktop", state: "s-123", challenge: "c_456" });
  });
});
