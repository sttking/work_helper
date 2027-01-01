// incident 2026-12-27: a stopped or failed transfer left its other pieces running on a closed file number, which the next
// opened file takes over, and a resume counted what was already written past a gap. Both end in a wrong file with no error.
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import type { SFTPWrapper } from "ssh2";
import { afterEach, describe, expect, it } from "vitest";
import { directFiles, Stopped } from "../src/main/workspace/remoteFiles";
import { Transfers } from "../src/main/workspace/transfers";
import type { WsTransfer } from "../src/shared/workspace";

const PIECE = 64 * 1024;
const SPLIT = 32 * 1024;
const cleanup: (() => void)[] = [];
afterEach(() => {
  for (const c of cleanup.splice(0)) c();
});
const wait = (ms: number) => new Promise((r) => setTimeout(r, ms));

function tmp(): string {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), "quring-resume-"));
  cleanup.push(() => fs.rmSync(d, { recursive: true, force: true }));
  return d;
}

const body = Buffer.from(Array.from({ length: 5 * PIECE }, (_, i) => (i * 7 + (i >> 8)) & 0xff));

/** One remote file; `delay` says how long the answer at a position takes, -1 for an error. */
function server(delay: (pos: number, len: number) => number) {
  let remote: Buffer = Buffer.alloc(0);
  const sent: number[] = [];
  const open = new Set<string>();
  let n = 0;
  type Cb = (e: Error | null, v?: unknown) => void;
  const answer = (pos: number, len: number, cb: Cb, f: () => unknown) => {
    const ms = delay(pos, len);
    setTimeout(() => (ms < 0 ? cb(new Error("Failure")) : cb(null, f())), Math.abs(ms));
  };
  const s = {
    realpath: (_p: string, cb: Cb) => cb(null, "/home/user1"),
    stat: (_p: string, cb: Cb) => cb(null, { size: remote.length, mode: 0o100644, isFile: () => true, isDirectory: () => false }),
    fstat: (_h: Buffer, cb: Cb) => cb(null, { size: remote.length }),
    open: (_p: string, mode: string, cb: Cb) => {
      if (mode === "w") remote = Buffer.alloc(0);
      open.add(String(++n));
      cb(null, Buffer.from(String(n)));
    },
    close: (h: Buffer, cb: Cb) => (open.delete(h.toString()), cb(null)),
    read: (_h: Buffer, buf: Buffer, off: number, len: number, pos: number, cb: Cb) =>
      answer(pos, len, cb, () => (remote.copy(buf, off, pos, pos + len), len)),
    // As ssh2 writes to a server that is not OpenSSH: the second half is sent once the first is answered.
    write: (h: Buffer, buf: Buffer, off: number, len: number, pos: number, cb: Cb) => {
      const half = Math.min(len, SPLIT);
      sent.push(pos);
      const data = Buffer.from(buf.subarray(off, off + half));
      if (!open.has(h.toString())) return void setTimeout(() => cb(new Error("bad handle")), 0);
      const next = Buffer.alloc(Math.max(remote.length, pos + half));
      remote.copy(next);
      data.copy(next, pos);
      remote = next;
      answer(pos, half, (e) => (e || len <= half ? cb(e) : s.write(h, buf, off + half, len - half, pos + half, cb)), () => undefined);
    },
  };
  return { sent, sftp: s as unknown as SFTPWrapper, remote: () => remote, serve: (b: Buffer) => void (remote = b) };
}

describe("a transfer that ended early", () => {
  it("writes nothing into a file opened after it: a stopped download", async () => {
    const box = server((pos) => (pos === 0 ? 1 : 30));
    box.serve(Buffer.alloc(80 * PIECE, 1));
    const files = await directFiles(box.sftp, null);
    const dir = tmp();
    const stop = new AbortController();
    await expect(files.get("a", path.join(dir, "a"), 0, (n) => (n > 0 ? stop.abort() : undefined), stop.signal)).rejects.toBeInstanceOf(Stopped);
    const other = fs.openSync(path.join(dir, "other"), "w+");
    await wait(80);
    expect(fs.fstatSync(other).size).toBe(0);
    fs.closeSync(other);
  });

  it("sends nothing more of the file, nor of one opened after it: a failed upload", async () => {
    const long = Buffer.alloc(80 * PIECE);
    const box = server((pos) => (pos === 0 ? -1 : 20));
    const files = await directFiles(box.sftp, null);
    const local = path.join(tmp(), "a");
    fs.writeFileSync(local, long);
    await expect(files.put(local, "a", 0, () => undefined, new AbortController().signal)).rejects.toThrow("Failure");
    const other = fs.openSync(local, "r");
    const before = box.sent.filter((p) => p % PIECE === 0).length;
    await wait(100);
    expect(box.sent.filter((p) => p % PIECE === 0).length).toBe(before);
    fs.closeSync(other);
  });

  it.each(["up", "down"] as const)("goes on from before the first gap, so the file is whole: %s", async (dir) => {
    let first = true;
    // The second piece is lost while the ones after it arrive.
    const box = server((pos) => (first && pos >= PIECE && pos < 2 * PIECE ? -20 : 1));
    const files = await directFiles(box.sftp, null);
    const local = path.join(tmp(), "a");
    if (dir === "up") fs.writeFileSync(local, body);
    else box.serve(body);
    let list: WsTransfer[] = [];
    const q = new Transfers((l) => (list = l), () => undefined);
    q.add({ conn: 1, host: "box", dir, remote: "/home/user1/a", local, size: body.length, files: async () => files });
    await expect.poll(() => list[0]!.state).toBe("failed");
    first = false;
    q.resume(list[0]!.id);
    await expect.poll(() => list[0]!.state).toBe("done");
    expect((dir === "up" ? box.remote() : fs.readFileSync(local)).equals(body)).toBe(true);
  });
});
