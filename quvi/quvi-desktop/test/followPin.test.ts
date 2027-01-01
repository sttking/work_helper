import { describe, expect, it } from "vitest";
import { followPin, sameConnection } from "../src/core/followPin";
import type { KeyRoute } from "../src/core/reach";
import type { PinnedTarget } from "../src/core/target";

// Purpose (ADR v3hq8d): a key domain connects to what its managers set in quring, on control-plane's route — followed
// when either changes, with nothing for the person to register or clear. Only a host key once confirmed, for the same
// host:port, and an older copy's options are kept from the device.

const direct: KeyRoute = { route: "direct" };
const viaJump: KeyRoute = { route: "jump", via: { jump: { host: "198.51.100.7", port: 22, user: "jump", name: "jump" }, address: "203.0.113.10", port: 22, targets: [{ address: "203.0.113.10", port: 22 }] } };

describe("following the domain's settings", () => {
  it("★ acme, pinned through the old on-prem jump, follows control-plane's jump VM without asking (2026-11-08)", () => {
    const old: PinnedTarget = {
      domain: "acme",
      quring: { host: "user1@203.0.113.10", dir: "~/qv_acme", jumpHost: "user1@198.51.100.20" },
      target: { host: "203.0.113.10", port: 22, username: "user1", auth: { kind: "cert" }, hostKey: "SHA256:acme" },
      hops: [{ host: "198.51.100.20", port: 22, username: "user1", auth: { kind: "cert" }, hostKey: "SHA256:dev" }],
      options: { connectTimeoutSec: 30, legacyAlgorithms: true, firstHop: null },
      pinnedAt: "2026-11-01T00:00:00Z",
    };
    const next = followPin("acme", { host: "user1@203.0.113.10", dir: "~/qv_acme", jumpHost: "user1@jump" }, viaJump, old);
    expect(next.hops).toEqual([{ host: "198.51.100.7", port: 22, username: "jump", auth: { kind: "cert" }, name: "jump" }]);
    // The same customer host keeps the key the person confirmed; the new jump hop is checked afresh.
    expect(next.target).toEqual({ host: "203.0.113.10", port: 22, username: "user1", auth: { kind: "cert" }, hostKey: "SHA256:acme" });
    expect(next.options).toEqual(old.options);
    expect(next.via).toEqual(viaJump.route === "jump" ? viaJump.via : null);
    expect(sameConnection(old, next)).toBe(false);
  });

  it("★ on the jump route connects to the domain's own target among the project's — its second server, not its first (2026-11-23)", () => {
    const project: KeyRoute = {
      route: "jump",
      via: {
        jump: { host: "198.51.100.7", port: 22, user: "jump", name: "jump" },
        address: "203.0.113.26",
        port: 22,
        targets: [{ address: "203.0.113.26", port: 22 }, { address: "203.0.113.35", port: 22 }],
      },
    };
    const p = followPin("globex", { host: "user2@203.0.113.35", dir: "~", jumpHost: null }, project, null);
    expect(p.target).toMatchObject({ host: "203.0.113.35", port: 22, username: "user2" });
    expect(() => followPin("globex", { host: "user2@203.0.113.39", dir: "~", jumpHost: null }, project, null)).toThrow(
      /203\.0\.113\.39:22.*열어 둔 주소\(203\.0\.113\.26:22, 203\.0\.113\.35:22\)/,
    );
  });

  it("takes the domain's own jump hosts off control-plane's route, each with its account and port", () => {
    const p = followPin("initech", { host: "qv@10.0.0.5:2222", dir: "/opt/qv", jumpHost: "ops@bastion:2200" }, direct, null);
    expect(p.hops).toEqual([{ host: "bastion", port: 2200, username: "ops", auth: { kind: "cert" } }]);
    expect(p.target).toMatchObject({ host: "10.0.0.5", port: 2222, username: "qv" });
    expect(p.options).toEqual({ connectTimeoutSec: null, legacyAlgorithms: false, firstHop: null });
  });

  it("★ refuses, in words for the manager, a host written without its account — nothing is asked of the person", () => {
    expect(() => followPin("initech", { host: "10.0.0.5", dir: "/opt/qv", jumpHost: null }, direct, null)).toThrow(/user@host/);
    expect(() => followPin("initech", { host: "qv@10.0.0.5", dir: "", jumpHost: null }, direct, null)).toThrow(/디렉터리/);
  });

  it("a copy that already connects the same way is the same connection — not rewritten", () => {
    const a = followPin("initech", { host: "qv@10.0.0.5", dir: "/opt/qv", jumpHost: null }, direct, null, new Date(0));
    const b = followPin("initech", { host: "qv@10.0.0.5", dir: "/opt/qv", jumpHost: " " }, direct, a, new Date(1));
    expect(sameConnection(a, b)).toBe(true);
  });
});
