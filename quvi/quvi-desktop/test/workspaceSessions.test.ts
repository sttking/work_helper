import { expect, it, vi } from "vitest";
import type { SshDomain } from "@contracts/ssh";
import { Sessions, type SessionDeps } from "../src/main/workspace/sessions";

// Purpose (invariant): a person's use of a customer domain is asked at every opening, not once per connection — a tab of a
// `key` domain left open gives no new terminal and no files to a person a domain manager has removed since.
// Rule: RD-I29

const client = vi.hoisted(() => ({
  on: () => undefined,
  shell: vi.fn((_o: unknown, cb: (e: null, ch: unknown) => void) => cb(null, { on: () => undefined, end: () => undefined })),
}));
const sftp = vi.hoisted(() => ({ realpath: (_p: string, cb: (e: null, v: string) => void) => cb(null, "/opt/app"), end: () => undefined }));
vi.mock("../src/main/message", () => ({ showMessage: vi.fn() }));
vi.mock("../src/main/relay/ssh", () => ({ connect: async () => ({ client, close: () => undefined }), exec: vi.fn(), openSftp: async () => sftp }));
vi.mock("../src/main/relay/pinning", () => ({
  ensurePinned: async () => ({ target: { username: "deploy", host: "192.0.2.30", port: 22 }, hops: [], options: {}, quring: { dir: "/opt/app" } }),
}));

const acme: SshDomain = {
  name: "acme",
  auth: "key",
  target: { host: "deploy@192.0.2.30", port: 22, dir: "/opt/app" },
  jump: null,
  reach: { host: "acme", address: "192.0.2.30", port: 22, user: null, route: "customer_vpn" },
};

it("asks the person's use again before each new terminal and each use of the files on an open `key` connection", async () => {
  let usable = [acme];
  let reachable = true;
  const getJson = async () => {
    if (!reachable) throw new Error("offline");
    return { available: true, generatedAt: null, hosts: [acme.reach] };
  };
  const s = await new Sessions({ api: { getJson }, domains: async () => usable } as unknown as SessionDeps).open("acme", () => undefined);
  await s.shell(80, 24);
  expect((await s.files()).home).toBe("/opt/app");
  expect(client.shell).toHaveBeenCalledTimes(1);

  usable = [];
  await expect(s.shell(80, 24)).rejects.toThrow("acme: ");
  await expect(s.files()).rejects.toThrow("acme: ");
  expect(client.shell).toHaveBeenCalledTimes(1);

  usable = [acme];
  reachable = false;
  await expect(s.shell(80, 24)).rejects.toThrow("offline");
  await expect(s.files()).rejects.toThrow("offline");

  reachable = true;
  await s.shell(80, 24);
  expect(client.shell).toHaveBeenCalledTimes(2);
});
