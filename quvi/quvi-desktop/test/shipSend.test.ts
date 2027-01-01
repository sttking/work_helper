import { describe, expect, it, vi } from "vitest";
import { decideRun } from "../src/core/ownJudgement";
import { localShipOf, parseShipArgs, SHIP_JUDGE, shipJobOf } from "../src/core/shipSend";
import type { PendingCall } from "../src/main/relay/callKinds";
import { shipCalls } from "../src/main/relay/shipCalls";

// A delivery as the app reads it: the call is checked before anything is shown, fetched or written, it is asked every
// time and never remembered, and which path it takes — the app's own confirm window, or quring's run through this PC —
// is the domain's `auth`.

const SHA = "ab".repeat(32);
const call = (over: Partial<PendingCall> = {}): PendingCall => ({
  id: "41",
  kind: "packager",
  domain: "acme",
  tool: "ship_send",
  args: { name: "release-2611.tar", size: 1024, sha256: SHA, tag: "v26.11" },
  target: { host: "user1@10.0.0.5", dir: "~/qv", jumpHost: null },
  auth: "key",
  conversation: { id: "c1", title: "배포" },
  createdAt: "",
  expiresAt: "2099-01-01T00:00:00Z",
  ...over,
});

describe("a delivery's arguments", () => {
  it("takes a plain file name, a whole byte count and a 64-hex sha256 (kept lower-case)", () => {
    expect(parseShipArgs({ name: "a.tar", size: 0, sha256: SHA.toUpperCase() })).toEqual({ name: "a.tar", size: 0, sha256: SHA });
    expect(parseShipArgs({ name: "a.tar", size: 5, sha256: SHA, tag: " v1 " })).toEqual({ name: "a.tar", size: 5, sha256: SHA, tag: "v1" });
  });

  it("refuses a name with a directory part or a control character", () => {
    for (const name of ["", ".", "..", "a/b.tar", "..\\x", "a\nb", 7]) {
      expect(() => parseShipArgs({ name, size: 1, sha256: SHA })).toThrow();
    }
  });

  it("refuses a size that is not a safe whole non-negative number", () => {
    for (const size of [-1, 1.5, Number.MAX_SAFE_INTEGER + 1, "10", null]) {
      expect(() => parseShipArgs({ name: "a", size, sha256: SHA })).toThrow(/size/);
    }
  });

  it("refuses a sha256 that is not 64 hex characters", () => {
    for (const sha256 of ["ab", SHA + "0", "zz".repeat(32), undefined]) {
      expect(() => parseShipArgs({ name: "a", size: 1, sha256 })).toThrow(/sha256/);
    }
  });
});

describe("a pending ship_send as the job this PC keeps", () => {
  it("keeps what a later send from the tray needs: the domain, target, conversation and arguments", () => {
    expect(shipJobOf(call())).toEqual({
      id: "41",
      domain: "acme",
      target: { host: "user1@10.0.0.5", dir: "~/qv", jumpHost: null },
      conversation: { id: "c1", title: "배포" },
      args: { name: "release-2611.tar", size: 1024, sha256: SHA, tag: "v26.11" },
    });
  });

  it("refuses an id that could name a folder outside the app's own", () => {
    for (const id of ["../x", "a/b", "", "x".repeat(65)]) expect(() => shipJobOf(call({ id }))).toThrow(/id/);
  });

  it("refuses a call with no target or no directory", () => {
    expect(() => shipJobOf(call({ target: undefined }))).toThrow(/대상/);
    expect(() => shipJobOf(call({ target: { host: "h", dir: " ", jumpHost: null } }))).toThrow(/디렉터리/);
  });

  it("reads job.json back only when it is still a valid job", () => {
    const job = shipJobOf(call());
    expect(localShipOf(JSON.parse(JSON.stringify({ job, verified: true })))).toEqual({ job, verified: true });
    expect(localShipOf({ job: { ...job, args: { ...job.args, name: "../evil" } }, verified: true })).toBeNull();
    expect(localShipOf({ verified: true })).toBeNull();
    expect(localShipOf(null)).toBeNull();
  });
});

describe("how a delivery is judged", () => {
  it("is asked even when quring lists it to run unasked, and never offers 다시 묻지 않기", () => {
    const d = decideRun({ tool: "ship_send", args: call().args, auto: true }, SHIP_JUDGE, () => true);
    expect(d.unasked).toBe(false);
    if (!d.unasked) {
      expect(d.offerRemember).toBe(false);
      expect(d.reasons).toEqual([]);
    }
  });
});

describe("which path the delivery kind takes", () => {
  const ship = { agentSend: vi.fn(async () => undefined) };
  const runCall = vi.fn(() => true);
  const kind = shipCalls({ ship: ship as never, serverPins: null as never, link: { isReady: () => true, runCall }, openTerminal: () => undefined });

  it("takes ship_send of any registered server, and says so on the waiting-call reads", () => {
    expect(kind.claims(call())).toBe(true);
    expect(kind.claims(call({ kind: "other" }))).toBe(true);
    for (const tool of ["remote_exec", "remote_push", "fleet_exec"]) expect(kind.claims(call({ tool }))).toBe(false);
    expect(kind.caps).toEqual(["ship"]);
  });

  it("runs a key domain's delivery through the app's own confirm window, never the approval window", async () => {
    expect(kind.owns?.(call())).toBe(true);
    expect(kind.owns?.(call({ auth: undefined }))).toBe(true);
    await expect(kind.prepare(call())).rejects.toThrow();
  });

  it("asks a password domain's in the approval window, and after the decision hands it to quring", async () => {
    const c = call({ auth: "password", instance: "a" });
    expect(kind.owns?.(c)).toBe(false);
    const out = await kind.run(c, {} as never, {} as never);
    expect(out).toEqual({ handed: true });
    expect(runCall).toHaveBeenCalledWith("41", "a");
  });

  it("refuses a password domain's delivery in words when the call is malformed", async () => {
    await expect(kind.prepare(call({ auth: "password", args: { name: "a/b", size: 1, sha256: SHA } }))).rejects.toThrow(/파일 이름/);
  });
});
