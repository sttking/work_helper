import { describe, expect, it, vi } from "vitest";
import type { PendingCall } from "../src/main/relay/callKinds";

vi.mock("../src/main/message", () => ({ showMessage: vi.fn() }));
vi.mock("../src/main/relay/pinning", () => ({ ensurePinned: async () => ({ target: { username: "me" } }) }));
const { remoteCalls } = await import("../src/main/relay/remoteCalls");

// The shell's own call kind for a remote server on a customer domain: which calls it takes, and the rules it judges
// them by. The deps are only touched by prepare/run.
const call = (over: Partial<PendingCall>): PendingCall => ({
  id: "1",
  domain: "box",
  tool: "remote_exec",
  args: {},
  conversation: { id: 1, title: "t" },
  createdAt: "",
  expiresAt: "",
  ...over,
});

const kind = remoteCalls({ link: { isReady: () => false, runCall: () => false }, secrets: null, trustedGitOrgs: () => [] } as never);

describe("which calls the remote kind takes", () => {
  it("takes a remote server's calls on a customer domain, never an internal box's", () => {
    for (const tool of ["remote_exec", "remote_pull", "remote_push"]) {
      expect(kind.claims(call({ tool }))).toBe(true);
      expect(kind.claims(call({ tool, kind: "ship" }))).toBe(true);
      expect(kind.claims(call({ tool, kind: "fleet" }))).toBe(false);
    }
  });

  it("leaves every other tool to the shell, which refuses it in words", () => {
    for (const tool of ["something_new", "ssh_exec", "sftp_read", "ship_send", "fleet_exec"]) expect(kind.claims(call({ tool }))).toBe(false);
  });
});

describe("the rules the remote kind judges by", () => {
  it("are the command rules: a read-only command is not asked on a customer's server, a write is", () => {
    expect(kind.judge("remote_exec", { command: "ls -la" }, () => false, "ship").verdict).toBe("auto");
    expect(kind.judge("remote_push", { path: "/etc/x" }, () => false, "ship").verdict).toBe("ask");
    expect(kind.rememberable("remote_exec", { command: "ls" })).toBe("ls");
    expect(kind.rememberable("remote_pull", { path: "/x" })).toBeNull();
  });
});

// Rule: SHL-C26
it("a command run with the person's own account does not hold the next approval until it ends", async () => {
  const p = await kind.prepare(call({ args: { dir: "/srv", command: "make" }, target: {}, auth: "key", expiresAt: new Date().toISOString() }));
  expect(p.detached).toBe(true);
});
