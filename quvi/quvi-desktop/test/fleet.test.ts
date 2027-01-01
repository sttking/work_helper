import { describe, expect, it, vi } from "vitest";
import { boxOf, fleetHops, fleetRefusal, ownAccountNote } from "../src/core/fleet";
import { parseHostsAnswer, resolveRoute } from "../src/core/hosts";
import { parseReachRow } from "../src/core/reach";
import type { PendingCall } from "../src/main/relay/callKinds";

vi.mock("../src/main/message", () => ({ showMessage: vi.fn() }));
const { fleetCalls } = await import("../src/main/relay/fleetCalls");

// A conversation's remote server on an internal box (SHL-C15, RD-I8a): a box of the person's own reach rows (vpn or jump)
// is opened as their own account — exactly the terminal's hops, Tier-1 included with the step-up on the box's own leg;
// `agent_user` is never read; a call on a box the person has no row for is refused in words.

const vpn = { host: "box-1", address: "10.0.0.26", port: 22, user: "user1", agent_user: "agent-1", route: "vpn", tier: 2 };
const jump = {
  host: "box-2",
  address: "10.0.0.40",
  port: 22,
  user: "user1",
  agent_user: "agent-1",
  route: "jump",
  tier: 3,
  jump: { host: "jump", address: "192.0.2.10", port: 22, user: "jump" },
};

describe("which rows a box's call opens, and how", () => {
  it("runs as the person's own account — straight over the VPN, or through the jump VM — never as agent_user", () => {
    expect(fleetHops(parseReachRow(vpn))).toEqual([{ host: "10.0.0.26", port: 22, user: "user1" }]);
    expect(fleetHops(parseReachRow(jump))).toEqual([
      { host: "192.0.2.10", port: 22, user: "jump", name: "jump" },
      { host: "10.0.0.40", port: 22, user: "user1" },
    ]);
  });

  it("opens Tier-1 and an untiered row with the step-up on the box's own leg only, as the terminal does", () => {
    for (const row of [{ ...vpn, tier: 1 }, { ...vpn, tier: undefined }, { ...jump, tier: 1 }, { ...jump, tier: undefined }]) {
      const parsed = parseReachRow(row);
      expect(fleetRefusal(parsed), JSON.stringify(row)).toBeNull();
      const hops = fleetHops(parsed);
      expect(hops).toEqual(resolveRoute(parsed));
      expect(hops[hops.length - 1]!.stepUp).toBe(true);
      expect(hops.slice(0, -1).every((h) => h.stepUp !== true)).toBe(true);
    }
    expect(fleetHops(parseReachRow(vpn))[0]!.stepUp).toBeUndefined();
  });

  it("refuses a customer row and a row without the person's account", () => {
    for (const row of [{ ...vpn, user: null }, { ...vpn, route: "customer_vpn" }]) {
      const parsed = parseReachRow(row);
      expect(fleetRefusal(parsed), JSON.stringify(row)).not.toBeNull();
      expect(() => fleetHops(parsed)).toThrow();
    }
  });
});

describe("the box a call names, from the person's own rows", () => {
  it("is found by its host among the rows the app may open; anything else is refused in words", () => {
    const answer = parseHostsAnswer({ available: true, generatedAt: null, hosts: [vpn, { ...jump, route: "customer_vpn", user: null }] });
    const found = boxOf(answer, "box-1");
    expect("row" in found && found.row.user).toBe("user1");
    expect(boxOf(answer, "box-2")).toEqual({ refused: expect.stringContaining("box-2") });
    expect(boxOf(answer, "nowhere")).toEqual({ refused: expect.stringContaining("목록에 없어요") });
    expect(boxOf(parseHostsAnswer({ available: false }), "box-1")).toEqual({ refused: expect.stringContaining("reach 파일") });
  });

  it("the approval window says the call runs as the person's own account", () => {
    expect(ownAccountNote("box-1", "user1", "위 내용")).toContain("내 계정(user1)");
  });
});

const call = (over: Partial<PendingCall>): PendingCall => ({
  id: "1",
  domain: "box-1",
  tool: "remote_exec",
  args: { command: "ls", dir: "/srv", alias: "box" },
  conversation: { id: "s1", title: "t" },
  createdAt: "",
  expiresAt: "2099-01-01T00:00:00Z",
  ...over,
});

describe("the internal box's call kind", () => {
  const hosts = { available: true, generatedAt: null, hosts: [vpn] };
  const kind = fleetCalls({ api: { getJson: async () => hosts }, secrets: null, trustedGitOrgs: () => [] } as never);

  it("takes a remote server's calls on an internal box only, and says it can ask one", () => {
    for (const tool of ["remote_exec", "remote_pull", "remote_push"]) {
      expect(kind.claims(call({ tool, kind: "fleet" }))).toBe(true);
      expect(kind.claims(call({ tool, kind: "ship" }))).toBe(false);
      expect(kind.claims(call({ tool }))).toBe(false);
    }
    expect(kind.claims(call({ tool: "fleet_exec", kind: "fleet" }))).toBe(false);
    expect(kind.caps).toEqual(["ask-fleet"]);
  });

  it("judges by the ask list: what it does not name runs at once, a delete is asked", () => {
    expect(kind.judge("remote_exec", { command: "make build" }, () => false, "fleet").verdict).toBe("auto");
    expect(kind.judge("remote_exec", { command: "rm -rf build" }, () => false, "fleet").verdict).toBe("ask");
  });

  it("plans the call on a box of the person's rows, as their own account, and refuses one they have no row for", async () => {
    const p = await kind.prepare(call({ kind: "fleet" }));
    expect(p.label).toBe("ls");
    expect(p.detached).toBe(true);
    expect(p.approval.rows).toContainEqual(["계정", "user1 (내 계정)"]);
    await expect(kind.prepare(call({ kind: "fleet", domain: "box-9" }))).rejects.toThrow(/목록에 없어요/);
  });

  it("refuses a command naming a slot this app holds no value for before anything is asked", async () => {
    await expect(kind.prepare(call({ kind: "fleet", args: { command: "echo $API_KEY", dir: "/srv", alias: "box", secrets: ["API_KEY"] } }))).rejects.toThrow();
  });
});

describe("a file pushed to a box that quring let be written unasked", () => {
  const SCRIPT = "#!/bin/sh\necho a\nsudo reboot\n";
  const push = (path: string, content: string, over: Partial<PendingCall> = {}): PendingCall => ({
    id: "c1",
    kind: "fleet",
    domain: "box-1",
    tool: "remote_push",
    args: { path, dir: "~/app", size: Buffer.byteLength(content), alias: "b" },
    conversation: { id: "s", title: "t" },
    createdAt: "",
    expiresAt: "",
    auto: true,
    ...over,
  });
  const handler = (content: string | Error) => {
    const getBytes = vi.fn(async (_path: string, _max: number) => {
      if (content instanceof Error) throw content;
      return Buffer.from(content);
    });
    const api = { getJson: async () => ({ available: true, generatedAt: null, hosts: [vpn] }), getBytes };
    return { getBytes, h: fleetCalls({ api, certs: {}, known: {}, kept: {}, secrets: null, trustedGitOrgs: () => [] } as never) };
  };

  it("is asked for the lines of a script the command rules ask, and for nothing else", async () => {
    const { h, getBytes } = handler(SCRIPT);
    expect((await h.prepare(push("~/app/x", SCRIPT))).asks).toEqual([
      { part: "sudo reboot", why: "스크립트 3번째 줄: sudo 는 권한을 바꿔 실행해요.", source: "base" },
    ]);
    expect(getBytes.mock.calls[0]![0]).toBe("/relay/c1/content");
    for (const [path, text] of [["~/app/x.sh", "echo a\n"], ["~/app/x.md", "sudo reboot\n"], ["~/app/x.py", "sudo\n"]] as const) {
      expect((await handler(text).h.prepare(push(path, text))).asks, path).toEqual([]);
    }
  });

  it("is asked when this app cannot read what would be written", async () => {
    vi.spyOn(console, "warn").mockImplementation(() => {});
    const asks = (await handler(new Error("404")).h.prepare(push("~/app/x.sh", "a"))).asks;
    expect(asks?.map((r) => r.part)).toEqual(["~/app/x.sh"]);
  });

  it("is not read before the answer when quring asks it already", async () => {
    const { h, getBytes } = handler(SCRIPT);
    expect((await h.prepare(push("~/app/x.sh", SCRIPT, { auto: false }))).asks).toEqual([]);
    expect(getBytes).not.toHaveBeenCalled();
  });
});
