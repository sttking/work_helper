import { describe, expect, it } from "vitest";
import { describePinned, parseDestination, parseJumpChain, type PinnedTarget, targetDrift, scrubPin } from "../src/core/target";

describe("target pinning compare", () => {
  const pinned = { host: "user1@10.0.0.1", dir: "/opt/quvi", jumpHost: "user1@bastion" };
  it("agrees when quring says the same thing (blanks and empty jump aside)", () => {
    expect(targetDrift({ host: " user1@10.0.0.1 ", dir: "/opt/quvi", jumpHost: "user1@bastion " }, pinned)).toEqual([]);
    expect(targetDrift({ host: "h", dir: "/d", jumpHost: "" }, { host: "h", dir: "/d", jumpHost: null })).toEqual([]);
  });
  it("names every field that moved", () => {
    expect(targetDrift({ host: "user1@10.0.0.2", dir: "/opt/quvi", jumpHost: "user1@bastion" }, pinned)).toEqual(["host"]);
    expect(targetDrift({ host: "user1@10.0.0.1", dir: "/opt/other", jumpHost: null }, pinned)).toEqual(["dir", "jumpHost"]);
  });
});

describe("destinations", () => {
  it("parses OpenSSH destinations", () => {
    expect(parseDestination("host")).toEqual({ username: null, host: "host", port: null });
    expect(parseDestination("user1@10.0.0.1")).toEqual({ username: "user1", host: "10.0.0.1", port: null });
    expect(parseDestination("user1@10.0.0.1:2222")).toEqual({ username: "user1", host: "10.0.0.1", port: 2222 });
    expect(parseDestination("ssh://u@h:22")).toEqual({ username: "u", host: "h", port: 22 });
    expect(parseDestination("u@[fe80::1]:2200")).toEqual({ username: "u", host: "fe80::1", port: 2200 });
    expect(parseDestination("fe80::1")).toEqual({ username: null, host: "fe80::1", port: null });
  });
  it("refuses malformed ones", () => {
    expect(() => parseDestination("")).toThrow();
    expect(() => parseDestination("@h")).toThrow();
    expect(() => parseDestination("u@h:port")).toThrow();
    expect(() => parseDestination("u@h:70000")).toThrow();
    expect(() => parseDestination("u@h/x")).toThrow();
  });
  it("splits a ProxyJump chain in order", () => {
    expect(parseJumpChain(null)).toEqual([]);
    expect(parseJumpChain("  ")).toEqual([]);
    expect(parseJumpChain("a@j1,j2:2222").map((d) => d.host)).toEqual(["j1", "j2"]);
  });
  it("describes the route for a person", () => {
    const auth = { kind: "cert" as const };
    const p: PinnedTarget = {
      domain: "acme",
      quring: { host: "u@t", dir: "/opt/q", jumpHost: "j" },
      hops: [{ host: "j", port: 22, username: "ju", auth }],
      target: { host: "t", port: 2222, username: "u", auth },
      options: { connectTimeoutSec: null, legacyAlgorithms: false },
      pinnedAt: "2026-11-06T00:00:00Z",
    };
    expect(describePinned(p)).toBe("u@t:2222:/opt/q (경유 ju@j:22)");
  });
});

describe("a stored pin keeps no credential (ADR d0aw9x, decided 2026-11-07)", () => {
  it("★ reads every endpoint as a certificate and drops key paths, passphrases, passwords, agent sockets and proxy credentials", () => {
    const old = {
      domain: "acme",
      quring: { host: "u@t", dir: "/opt/q", jumpHost: "j" },
      hops: [{ host: "j", port: 22, username: "ju", auth: { kind: "password", password: "hunter2" }, hostKey: "SHA256:j" }],
      target: { host: "t", port: 2222, username: "u", auth: { kind: "key", keyPath: "C:\\Users\\me\\.ssh\\id_ed25519", passphrase: "pp" } },
      options: { connectTimeoutSec: 10, legacyAlgorithms: true, firstHop: { kind: "socks5", host: "proxy", port: 1080, username: "pu", password: "pw" } },
      pinnedAt: "2026-11-06T00:00:00Z",
    } as unknown as PinnedTarget;
    const { pin, changed } = scrubPin(old);
    expect(changed).toBe(true);
    expect(pin.hops).toEqual([{ host: "j", port: 22, username: "ju", auth: { kind: "cert" }, hostKey: "SHA256:j" }]);
    expect(pin.target).toEqual({ host: "t", port: 2222, username: "u", auth: { kind: "cert" } });
    expect(pin.options).toEqual({ connectTimeoutSec: 10, legacyAlgorithms: true, firstHop: { kind: "socks5", host: "proxy", port: 1080 } });
    expect(JSON.stringify(pin)).not.toMatch(/hunter2|id_ed25519|"pp"|"pw"|"pu"|agent|password/);
    for (const kind of ["agent", "keyboard-interactive", "device"]) {
      expect(scrubPin({ ...old, hops: [], target: { ...old.target, auth: { kind } } } as unknown as PinnedTarget).pin.target.auth).toEqual({ kind: "cert" });
    }
    expect(scrubPin(pin)).toEqual({ pin, changed: false });
    // A ProxyCommand first hop is read as a direct connection, and the store rewrites it.
    const cmd = scrubPin({ ...pin, options: { ...pin.options, firstHop: { kind: "command", command: "ssh -i ~/.ssh/id -W %h:%p b" } } } as unknown as PinnedTarget);
    expect(cmd.changed).toBe(true);
    expect(cmd.pin.options.firstHop).toBeNull();
    expect(JSON.stringify(cmd.pin)).not.toMatch(/ssh -i/);
  });
});
