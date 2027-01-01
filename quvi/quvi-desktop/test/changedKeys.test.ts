// boundary — a host whose key is not the pinned one is never connected to, and only the person's press in the window that
// shows both fingerprints changes the pin.
//
// Rule: RD-I36
import { mkdirSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import type { AddressInfo } from "node:net";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Server } from "ssh2";
import type { MessageOptions } from "../src/main/message";
import { hostKey } from "./support/hostKey";

let dir = "";
const first = vi.fn(async () => 0);
vi.mock("electron", () => ({ app: { getPath: () => dir } }));
vi.mock("../src/main/message", () => ({ showMessage: () => first() }));
const { KnownHosts } = await import("../src/main/hosts/knownHosts");
const { ChangedKeys, CHANGED_KEYS_ROW, changedKeyMessage } = await import("../src/main/hosts/changedKeys");
const { connectChain, connectFailure } = await import("../src/main/hosts/hosts");

const { connect, useCertificates } = await import("../src/main/relay/ssh");

const running: (() => void)[] = [];
beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), "changed-keys-"));
  first.mockClear();
});
afterEach(() => {
  for (const r of running.splice(0)) r();
  rmSync(dir, { recursive: true, force: true });
});

/** A server on `port` that lets anyone in; `tried` counts the sign-ins that reached it. */
async function server(key: string, port = 0): Promise<{ port: number; tried: () => number; stop: () => Promise<void> }> {
  let tried = 0;
  const srv = new Server({ hostKeys: [key] }, (c) => {
    c.on("authentication", (ctx) => (tried++, ctx.accept()));
    c.on("error", () => undefined);
  });
  await new Promise<void>((r) => srv.listen(port, "127.0.0.1", () => r()));
  const stop = () => new Promise<void>((r) => srv.close(() => r()));
  running.push(() => void srv.close());
  return { port: (srv.address() as AddressInfo).port, tried: () => tried, stop };
}

const session = { auth: async (_c: unknown, username: string) => [{ type: "none", username }] } as never;

function setup(answers: number[]) {
  const windows: MessageOptions[] = [];
  const known = new KnownHosts();
  const refresh = vi.fn();
  const changed = new ChangedKeys(known, async (m) => (windows.push(m), answers.shift() ?? 0), refresh);
  const open = (port: number, byPerson = false) => connectChain("box", [{ host: "127.0.0.1", port, user: "user1" }], session, known, changed, { byPerson });
  return { windows, known, changed, refresh, open };
}
const settled = () => new Promise((r) => setTimeout(r, 0));

describe("a server made anew at the same address", () => {
  /** Pinned with the first key, then the second stands there. */
  async function remade(answers: number[]) {
    const s = setup(answers);
    const old = await server(hostKey());
    (await s.open(old.port)).close();
    const pinned = s.known.get(`127.0.0.1:${old.port}`)!;
    await old.stop();
    const anew = await server(hostKey(), old.port);
    return { ...s, port: old.port, pinned, anew };
  }

  it("is refused before any sign-in, and stays refused while the person does not change it", async () => {
    const s = await remade([0]);
    const why = connectFailure(await s.open(s.port).catch((e: unknown) => e));
    await settled();
    const [w] = s.windows;
    const rows = Object.fromEntries(w!.rows!);
    // The agent's error says what differed and where the person changes it.
    expect(why).toContain(s.pinned);
    expect(why).toContain(rows["받은 지문"]);
    expect(why).toContain(CHANGED_KEYS_ROW());
    expect(rows["등록된 지문"]).toBe(s.pinned);
    expect(w!.code!.text).toBe("ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub");
    expect(s.anew.tried()).toBe(0);
    expect(s.known.get(`127.0.0.1:${s.port}`)).toBe(s.pinned);
    await expect(s.open(s.port)).rejects.toThrow(/접속하지 않았어요/);
    expect(first).toHaveBeenCalledTimes(1);
  });

  it("connects on the next try once the person took the new fingerprint, also after a restart", async () => {
    const s = await remade([1]);
    await expect(s.open(s.port)).rejects.toThrow();
    await settled();
    expect(s.changed.list()).toEqual([]);
    (await s.open(s.port)).close();
    expect(new KnownHosts().get(`127.0.0.1:${s.port}`)).toBe(Object.fromEntries(s.windows[0]!.rows!)["받은 지문"]);
    expect(JSON.parse(readFileSync(join(dir, "known-hosts.json"), "utf8"))).not.toMatchObject({ [`127.0.0.1:${s.port}`]: s.pinned });
  });

  it("brings the window up once for a conversation's calls, and each time for the person's own", async () => {
    const s = await remade([]);
    for (const byPerson of [false, false, true, true]) {
      await s.open(s.port, byPerson).catch(() => undefined);
      await settled();
    }
    expect(s.windows).toHaveLength(3);
    expect(s.changed.list().map((r) => r.name)).toEqual(["box"]);
    await s.changed.ask(`127.0.0.1:${s.port}`);
    expect(s.windows).toHaveLength(4);
  });
});

it("a customer domain's changed key is refused with both fingerprints, and opens no window that takes it", async () => {
  const srv = await server(hostKey());
  useCertificates({ session: async () => session } as never);
  const ep = { host: "127.0.0.1", port: srv.port, username: "user1", auth: { kind: "cert" as const }, hostKey: "SHA256:old" };
  const pin = { domain: "acme", hops: [], target: ep, options: { connectTimeoutSec: null, legacyAlgorithms: false } } as never;
  await expect(connect(pin, {} as never)).rejects.toThrow(/등록된 지문 SHA256:old, 받은 지문 SHA256:.+등록된 대상 지우기/);
  expect([srv.tried(), first.mock.calls.length, ep.hostKey]).toEqual([0, 0, "SHA256:old"]);
});

describe("the window", () => {
  const r = { key: "h:22", name: "box", where: "u@h:22", pinned: "SHA256:a", seen: "SHA256:b", kind: null };

  it("does nothing on Enter, on closing, and says that someone may stand in between", () => {
    const m = changedKeyMessage(r);
    expect([m.buttons![m.defaultId!], m.buttons![m.cancelId!]]).toEqual(["바꾸지 않음", "바꾸지 않음"]);
    expect(m.detail).toMatch(/가로채/);
    expect(m.code).toBeUndefined();
  });

  it("pins the fingerprint it showed, not one that came while it was open", async () => {
    const known = new KnownHosts();
    known.put("h:22", "SHA256:a");
    let press: (n: number) => void = () => {};
    const changed = new ChangedKeys(known, () => new Promise((p) => (press = p)), () => {});
    changed.refused(r, true);
    changed.refused({ ...r, seen: "SHA256:c" }, true);
    press(1);
    await settled();
    expect(known.get("h:22")).toBe("SHA256:b");
    expect(changed.list().map((x) => x.seen)).toEqual(["SHA256:c"]);
  });

  it("says that the pin is unchanged when it could not be saved, and takes the press again", async () => {
    const known = new KnownHosts();
    known.put("h:22", "SHA256:a");
    const tmp = join(dir, "known-hosts.json.tmp");
    mkdirSync(tmp); // the write fails
    const windows: MessageOptions[] = [];
    const changed = new ChangedKeys(
      known,
      async (m) => {
        windows.push(m);
        if (windows.length === 3) rmSync(tmp, { recursive: true });
        return windows.length <= 3 ? 1 : 0;
      },
      () => {},
    );
    changed.refused(r, true);
    await settled();
    expect(windows).toHaveLength(3);
    expect(windows[0]!.error).toBeUndefined();
    expect(windows[1]).toMatchObject({ kind: "error", rows: windows[0]!.rows, defaultId: 0, cancelId: 0, error: expect.stringContaining("EISDIR") });
    expect(windows[1]!.message).toMatch(/등록은 바뀌지 않았어요/);
    expect(known.get("h:22")).toBe("SHA256:b");
    expect(changed.list()).toEqual([]);
  });

  it("keeps the old pin, and the tray's row, when the person gives up after a failed save", async () => {
    const known = new KnownHosts();
    known.put("h:22", "SHA256:a");
    mkdirSync(join(dir, "known-hosts.json.tmp"));
    const answers = [1, 0];
    const changed = new ChangedKeys(known, async () => answers.shift()!, () => {});
    changed.refused(r, true);
    await settled();
    expect(answers).toEqual([]);
    expect([known.get("h:22"), new KnownHosts().get("h:22")]).toEqual(["SHA256:a", "SHA256:a"]);
    expect(changed.list()).toEqual([r]);
  });

  it("changes nothing when the pin is not the one it showed any more", () => {
    const known = new KnownHosts();
    known.put("h:22", "SHA256:z");
    expect(known.replace("h:22", "SHA256:a", "SHA256:b")).toBe(false);
    expect(known.get("h:22")).toBe("SHA256:z");
  });

  it("is no longer offered once the pinned key answers", () => {
    const changed = new ChangedKeys({ replace: () => true }, async () => 0, () => {});
    changed.refused(r, false);
    changed.matched("h:22");
    expect(changed.list()).toEqual([]);
  });
});
