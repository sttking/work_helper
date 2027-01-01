import fs from "node:fs";
import type { AddressInfo } from "node:net";
import os from "node:os";
import path from "node:path";
import { randomBytes } from "node:crypto";
import { afterEach, describe, expect, it } from "vitest";
import { Client, Server, utils, type AuthContext, type Connection } from "ssh2";
import { SFTP_CHUNK, type SftpRequest, type SftpResultMsg } from "@contracts/ssh";
import { certificateAuth, certificateKey } from "../src/core/certAuth";
import { generateOneOffKey } from "../src/core/sshKey";
import { directFiles, relayFiles, Stopped, type RemoteSftp } from "../src/main/workspace/remoteFiles";
import { makeCa, sshdCheck } from "./support/ca";
import { hostKey } from "./support/hostKey";

// Purpose (ADR d0aw9x, ADR k5ws2e): the work space's files on either side — straight SFTP on a connection logged in with a
// one-off key and a short certificate, and quring's session over the relay in chunks of at most SFTP_CHUNK — browse, make a
// folder, upload, download, rename, chmod and delete; a transfer that stops goes on from where it stopped.

const cleanup: (() => Promise<void> | void)[] = [];
afterEach(async () => {
  for (const c of cleanup.splice(0).reverse()) await c();
});

function tmp(): string {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), "quring-files-"));
  cleanup.push(() => fs.rmSync(d, { recursive: true, force: true }));
  return d;
}

/** An in-memory SFTP server that admits only a certificate of `ca` for `user`. */
async function sftpServer(ca: ReturnType<typeof makeCa>, user: string) {
  const files = new Map<string, Buffer>();
  const rooms = new Map<string, Buffer>();
  const dirs = new Set(["/", "/home", "/home/user1"]);
  const conns = new Set<Connection>();
  const { STATUS_CODE, OPEN_MODE } = utils.sftp;
  const modes = new Map<string, number>();
  const attrs = (size: number, dir: boolean, p = "") => ({ mode: (dir ? 0o040000 : 0o100000) | (modes.get(p) ?? (dir ? 0o755 : 0o644)), uid: 0, gid: 0, size, atime: 0, mtime: 1700000000 }) as never;
  const srv = new Server({ hostKeys: [hostKey()] }, (client) => {
    conns.add(client);
    client.on("authentication", (ctx: AuthContext) => {
      if (ctx.method !== "publickey" || ctx.username !== user) return ctx.reject(["publickey"]);
      return sshdCheck(ca, ctx as never) === null ? ctx.accept() : ctx.reject(["publickey"]);
    });
    client.on("ready", () =>
      client.on("session", (accept) =>
        accept().on("sftp", (ok) => {
          const f = ok();
          const open = new Map<string, string>();
          const listed = new Set<string>();
          let n = 0;
          const stat = (id: number, p: string) =>
            dirs.has(p) ? f.attrs(id, attrs(0, true, p)) : files.has(p) ? f.attrs(id, attrs(files.get(p)!.length, false, p)) : f.status(id, STATUS_CODE.NO_SUCH_FILE);
          f.on("STAT", stat).on("LSTAT", stat);
          f.on("REALPATH", (id, p) => {
            const abs = path.posix.normalize(p.startsWith("/") ? p : `/home/user1/${p}`);
            if (!dirs.has(abs)) return f.status(id, STATUS_CODE.NO_SUCH_FILE);
            f.name(id, [{ filename: abs, longname: abs, attrs: {} }] as never);
          });
          f.on("OPENDIR", (id, p) => {
            if (!dirs.has(p)) return f.status(id, STATUS_CODE.NO_SUCH_FILE);
            const h = `d${++n}`;
            open.set(h, p);
            f.handle(id, Buffer.from(h));
          });
          f.on("READDIR", (id, hb) => {
            const h = hb.toString();
            if (listed.has(h)) return f.status(id, STATUS_CODE.EOF);
            listed.add(h);
            const dir = open.get(h)!;
            const under = (x: string) => x !== dir && path.posix.dirname(x) === dir;
            f.name(id, [
              ...[...dirs].filter(under).map((d) => ({ filename: path.posix.basename(d), longname: "", attrs: attrs(0, true, d) })),
              ...[...files].filter(([x]) => under(x)).map(([x, b]) => ({ filename: path.posix.basename(x), longname: "", attrs: attrs(b.length, false, x) })),
            ] as never);
          });
          f.on("MKDIR", (id, p) => (dirs.add(p), f.status(id, STATUS_CODE.OK)));
          f.on("RMDIR", (id, p) => f.status(id, dirs.delete(p) ? STATUS_CODE.OK : STATUS_CODE.NO_SUCH_FILE));
          f.on("REMOVE", (id, p) => f.status(id, files.delete(p) ? STATUS_CODE.OK : STATUS_CODE.NO_SUCH_FILE));
          f.on("RENAME", (id, a, b) => {
            const v = files.get(a);
            if (!v) return f.status(id, STATUS_CODE.NO_SUCH_FILE);
            files.delete(a);
            files.set(b, v);
            f.status(id, STATUS_CODE.OK);
          });
          f.on("SETSTAT", (id, p, a) => {
            if (!files.has(p) && !dirs.has(p)) return f.status(id, STATUS_CODE.NO_SUCH_FILE);
            if (typeof a.mode === "number") modes.set(p, a.mode & 0o7777);
            f.status(id, STATUS_CODE.OK);
          });
          f.on("OPEN", (id, p, flags) => {
            const write = (flags & OPEN_MODE.WRITE) !== 0;
            if (!files.has(p) && !(flags & OPEN_MODE.CREAT)) return f.status(id, STATUS_CODE.NO_SUCH_FILE);
            if (write && (flags & OPEN_MODE.TRUNC || !files.has(p))) files.set(p, Buffer.alloc(0));
            const h = `f${++n}`;
            open.set(h, p);
            f.handle(id, Buffer.from(h));
          });
          f.on("WRITE", (id, hb, offset, data) => {
            const p = open.get(hb.toString())!;
            const cur = files.get(p)!;
            const size = Math.max(cur.length, offset + data.length);
            // Room to grow: copying the whole file at every write took longer than the test's time on a busy machine.
            let room = rooms.get(p);
            if (!room || room.length < size || cur.buffer !== room.buffer) {
              room = Buffer.alloc(size * 2);
              cur.copy(room);
              rooms.set(p, room);
            }
            data.copy(room, offset);
            files.set(p, room.subarray(0, size));
            f.status(id, STATUS_CODE.OK);
          });
          f.on("READ", (id, hb, offset, len) => {
            const b = files.get(open.get(hb.toString())!)!;
            if (offset >= b.length) return f.status(id, STATUS_CODE.EOF);
            f.data(id, b.subarray(offset, Math.min(b.length, offset + len)));
          });
          f.on("FSTAT", (id, hb) => f.attrs(id, attrs(files.get(open.get(hb.toString())!)?.length ?? 0, false)));
          f.on("CLOSE", (id, hb) => (open.delete(hb.toString()), f.status(id, STATUS_CODE.OK)));
        }),
      ),
    );
    client.on("error", () => undefined);
  });
  await new Promise<void>((r) => srv.listen(0, "127.0.0.1", () => r()));
  cleanup.push(
    () =>
      new Promise<void>((r) => {
        for (const c of conns) c.end();
        srv.close(() => r());
      }),
  );
  return { port: (srv.address() as AddressInfo).port, files, dirs };
}

async function login(ca: ReturnType<typeof makeCa>, port: number) {
  const key = generateOneOffKey();
  const client = new Client();
  await new Promise<void>((ok, fail) => {
    client.once("ready", () => ok());
    client.once("error", fail);
    client.connect({
      host: "127.0.0.1",
      port,
      username: "user1",
      hostVerifier: () => true,
      authHandler: certificateAuth(client, "user1", certificateKey(key, ca.issue(key.raw, ["user1"]))),
    });
  });
  cleanup.push(() => void client.end());
  const s = await new Promise<import("ssh2").SFTPWrapper>((ok, fail) => client.sftp((e, w) => (e ? fail(e) : ok(w))));
  return s;
}

const never = new AbortController().signal;
const ignore = () => undefined;

describe("the files straight from the PC, on a certificate login", () => {
  it("browses, makes a folder, uploads, downloads, renames, changes permissions and deletes", async () => {
    const ca = makeCa();
    const box = await sftpServer(ca, "user1");
    const b = await directFiles(await login(ca, box.port), null);
    expect(b.home).toBe("/home/user1");

    await b.mkdir("work");
    const dir = tmp();
    const local = path.join(dir, "pkg.tgz");
    const body = randomBytes(300_000);
    fs.writeFileSync(local, body);
    const seen: number[] = [];
    await b.put(local, "work/pkg.tgz", 0, (n) => seen.push(n), never);
    expect(box.files.get("/home/user1/work/pkg.tgz")?.equals(body)).toBe(true);
    expect(seen.at(-1)).toBe(body.length);
    expect((await b.list("/home/user1")).entries.map((e) => `${e.kind}:${e.name}`)).toEqual(["dir:work"]);
    expect((await b.list("work")).entries).toEqual([{ name: "pkg.tgz", kind: "file", size: body.length, mtime: 1700000000, mode: 0o644 }]);

    await b.chmod("work/pkg.tgz", 0o755);
    expect(await b.stat("work/pkg.tgz")).toEqual({ kind: "file", size: body.length, mode: 0o755 });
    expect(await b.stat("work/none")).toBeNull();

    const back = path.join(dir, "back.tgz");
    await b.get("/home/user1/work/pkg.tgz", back, 0, ignore, never);
    expect(fs.readFileSync(back).equals(body)).toBe(true);

    await b.rename("work/pkg.tgz", "work/renamed.tgz");
    expect([...box.files.keys()]).toEqual(["/home/user1/work/renamed.tgz"]);
    await b.remove("work/renamed.tgz", false);
    await b.remove("work", true);
    expect(box.dirs.has("/home/user1/work")).toBe(false);
  });

  // 12 MB of real encryption, both ends in this process: seconds when other test files run beside it.
  it("an upload that stopped goes on from what is already there, and the result is whole", async () => {
    const ca = makeCa();
    const box = await sftpServer(ca, "user1");
    const b = await directFiles(await login(ca, box.port), null);
    const local = path.join(tmp(), "big.bin");
    const body = randomBytes(6_000_000);
    fs.writeFileSync(local, body);
    const stop = new AbortController();
    await expect(
      b.put(local, "big.bin", 0, (n) => (n > 0 ? stop.abort() : undefined), stop.signal),
    ).rejects.toBeInstanceOf(Stopped);
    const partial = box.files.get("/home/user1/big.bin")!.length;
    expect(partial).toBeGreaterThan(0);
    expect(partial).toBeLessThan(body.length);
    // What the queue does on [이어서]: start where the destination ends.
    await b.put(local, "big.bin", (await b.stat("big.bin"))!.size, ignore, never);
    expect(box.files.get("/home/user1/big.bin")?.equals(body)).toBe(true);

    const back = path.join(tmp(), "back.bin");
    fs.writeFileSync(back, body.subarray(0, 123_456));
    await b.get("big.bin", back, 123_456, ignore, never);
    expect(fs.readFileSync(back).equals(body)).toBe(true);
  }, 60_000);
});

describe("the files over quring's session (a password domain)", () => {
  /** quring's side, faked: the operations it would run, on a memory file system. */
  function remote() {
    const files = new Map<string, Buffer>();
    const sent: SftpRequest[] = [];
    let h = 0;
    const handles = new Map<number, { path: string; at: number; up: boolean }>();
    const r: RemoteSftp = {
      home: "/opt/app",
      close: () => undefined,
      op: async (req) => {
        sent.push(req);
        const ok = (more: Partial<SftpResultMsg> = {}): SftpResultMsg => ({ type: "sftp_result", sftp: 1, ref: String(sent.length), ok: true, ...more });
        switch (req.op) {
          case "upload_begin":
            if (!req.offset) files.set(req.path, Buffer.alloc(0));
            else files.set(req.path, files.get(req.path)!.subarray(0, req.offset));
            handles.set(++h, { path: req.path, at: req.offset ?? 0, up: true });
            return ok({ handle: h });
          case "upload_chunk": {
            const t = handles.get(req.handle)!;
            const d = Buffer.from(req.data, "base64");
            if (d.length > SFTP_CHUNK) return ok({ ok: false, error: "too big" });
            files.set(t.path, Buffer.concat([files.get(t.path)!, d]));
            return ok();
          }
          case "download_begin":
            if (!files.has(req.path)) return ok({ ok: false, error: `${req.path}: No such file` });
            handles.set(++h, { path: req.path, at: req.offset ?? 0, up: false });
            return ok({ handle: h, size: files.get(req.path)!.length });
          case "download_chunk": {
            const t = handles.get(req.handle)!;
            const b = files.get(t.path)!;
            if (t.at >= b.length) return ok({ data: "", eof: true });
            if (t.path.endsWith("/broken") && t.at >= SFTP_CHUNK) return ok({ ok: false, error: "connection lost" });
            const piece = b.subarray(t.at, t.at + SFTP_CHUNK);
            t.at += piece.length;
            return ok({ data: piece.toString("base64"), eof: false });
          }
          case "stat":
            return files.has(req.path)
              ? ok({ entry: { name: path.posix.basename(req.path), kind: "file", size: files.get(req.path)!.length, mtime: 0, mode: 0o644 } })
              : ok({ missing: true });
          case "list":
            return ok({ entries: [...files].map(([p, b]) => ({ name: path.posix.basename(p), kind: "file" as const, size: b.length, mtime: 0 })) });
          default:
            return ok();
        }
      },
    };
    return { r, files, sent };
  }

  it("moves a file in chunks no larger than SFTP_CHUNK, both ways, under the domain's directory", async () => {
    const q = remote();
    const b = relayFiles(q.r);
    const dir = tmp();
    const local = path.join(dir, "big.bin");
    const body = randomBytes(SFTP_CHUNK * 2 + 17);
    fs.writeFileSync(local, body);
    await b.put(local, "big.bin", 0, ignore, never);
    expect(q.files.get("/opt/app/big.bin")?.equals(body)).toBe(true);
    const chunks = q.sent.filter((s): s is Extract<SftpRequest, { op: "upload_chunk" }> => s.op === "upload_chunk");
    expect(chunks.map((c) => Buffer.from(c.data, "base64").length)).toEqual([SFTP_CHUNK, SFTP_CHUNK, 17]);
    expect(q.sent.at(-1)).toMatchObject({ op: "upload_end" });

    const back = path.join(dir, "back.bin");
    await b.get("/opt/app/big.bin", back, 0, ignore, never);
    expect(fs.readFileSync(back).equals(body)).toBe(true);
    expect((await b.list(".")).path).toBe("/opt/app");
    expect(await b.stat("big.bin")).toEqual({ kind: "file", size: body.length, mode: 0o644 });
    expect(await b.stat("none")).toBeNull();
  });

  it("a resumed upload asks quring to keep what is there and sends only the rest", async () => {
    const q = remote();
    const b = relayFiles(q.r);
    const local = path.join(tmp(), "big.bin");
    const body = randomBytes(SFTP_CHUNK + 1000);
    fs.writeFileSync(local, body);
    q.files.set("/opt/app/big.bin", body.subarray(0, 1000));
    await b.put(local, "big.bin", 1000, ignore, never);
    expect(q.sent[0]).toMatchObject({ op: "upload_begin", offset: 1000, size: body.length });
    expect(q.files.get("/opt/app/big.bin")?.equals(body)).toBe(true);
  });

  it("a download that fails midway is aborted on quring and keeps what arrived, to go on from", async () => {
    const q = remote();
    q.files.set("/opt/app/broken", randomBytes(SFTP_CHUNK + 10));
    const b = relayFiles(q.r);
    const local = path.join(tmp(), "broken");
    await expect(b.get("broken", local, 0, ignore, never)).rejects.toThrow("connection lost");
    expect(fs.statSync(local).size).toBe(SFTP_CHUNK);
    expect(q.sent.at(-1)).toMatchObject({ op: "transfer_abort" });
  });
});
