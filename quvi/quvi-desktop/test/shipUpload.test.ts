import { createHash } from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { afterAll, describe, expect, it } from "vitest";
import { type PutSftp, putFrom, resumeFrom, resumePoint, startPoint, type UploadTuning } from "../src/core/shipUpload";

// A cut upload is taken up again behind the end of what the target holds, and only after the part before that point
// hashes the same on both sides; anything else starts from 0, so a wrong resume can never pass as the package.

const T: UploadTuning = { chunk: 4, inFlight: 2, guard: 8 };
const sha = (b: Buffer) => createHash("sha256").update(b).digest("hex");

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "ship-upload-"));
afterAll(() => fs.rmSync(tmp, { recursive: true, force: true }));
let n = 0;
function localFile(content: Buffer): string {
  const f = path.join(tmp, `pkg-${n++}`);
  fs.writeFileSync(f, content);
  return f;
}

/** An in-memory target: files by path, `w` truncates, `r+` keeps; writes may be held back to settle later. */
function fakeSftp(files: Map<string, Buffer> = new Map()) {
  const log: string[] = [];
  const f: PutSftp & { files: Map<string, Buffer>; log: string[] } = {
    files,
    log,
    open(p, flags, cb) {
      if (flags === "r+" && !files.has(p)) return cb(new Error("No such file"), Buffer.alloc(0));
      if (flags === "w") files.set(p, Buffer.alloc(0));
      log.push(`open ${flags}`);
      cb(null, Buffer.from(p));
    },
    write(handle, buf, off, len, pos, cb) {
      const p = handle.toString();
      let cur = files.get(p)!;
      if (cur.length < pos + len) cur = Buffer.concat([cur, Buffer.alloc(pos + len - cur.length)]);
      buf.copy(cur, pos, off, off + len);
      files.set(p, cur);
      log.push(`write ${pos}`);
      cb(null);
    },
    close(_h, cb) {
      log.push("close");
      cb(null);
    },
    stat(p, cb) {
      const b = files.get(p);
      if (b) cb(null, { size: b.length });
      else cb(new Error("No such file"), { size: 0 });
    },
  };
  return f;
}

describe("where a cut upload may start", () => {
  it("starts over when nothing is there, when no more than the guard is there, or more than the package", () => {
    expect(resumePoint(null, 100, T)).toBe(0);
    expect(resumePoint(0, 100, T)).toBe(0);
    expect(resumePoint(8, 100, T)).toBe(0);
    expect(resumePoint(101, 100, T)).toBe(0);
  });

  it("is the guard's distance behind the end of what is there, rounded down to a chunk", () => {
    expect(resumePoint(18, 100, T)).toBe(8); // 18 - 8 = 10 → 8
    expect(resumePoint(20, 100, T)).toBe(12);
    expect(resumePoint(100, 100, T)).toBe(92);
  });

  it("keeps the point only when the target's hash of the bytes before it is the package's", () => {
    const ours = sha(Buffer.from("abc"));
    expect(resumeFrom(12, ours, ours)).toBe(12);
    expect(resumeFrom(12, ours, ours.toUpperCase() + "\n")).toBe(12);
    expect(resumeFrom(12, ours, sha(Buffer.from("abd")))).toBe(0);
    expect(resumeFrom(12, ours, null)).toBe(0);
    expect(resumeFrom(0, ours, ours)).toBe(0);
  });
});

describe("the start point against a target", () => {
  const pkg = Buffer.from("0123456789abcdefghijklmnopqrstuvwxyz");
  const remoteHash = (s: ReturnType<typeof fakeSftp>) => async (k: number) => sha(s.files.get("/r")!.subarray(0, k));

  it("resumes when the target holds a prefix of the package", async () => {
    const s = fakeSftp(new Map([["/r", pkg.subarray(0, 22)]]));
    expect(await startPoint(s, localFile(pkg), "/r", pkg.length, remoteHash(s), T)).toBe(12);
  });

  it("starts from 0 when the bytes before the point differ", async () => {
    const other = Buffer.from(pkg.subarray(0, 22));
    other[3] = 0x21;
    const s = fakeSftp(new Map([["/r", other]]));
    expect(await startPoint(s, localFile(pkg), "/r", pkg.length, remoteHash(s), T)).toBe(0);
  });

  it("starts from 0 when the target cannot hash", async () => {
    const s = fakeSftp(new Map([["/r", pkg.subarray(0, 22)]]));
    expect(await startPoint(s, localFile(pkg), "/r", pkg.length, async () => null, T)).toBe(0);
    expect(await startPoint(s, localFile(pkg), "/r", pkg.length, () => Promise.reject(new Error("no sha256sum")), T)).toBe(0);
  });

  it("does not ask the target to hash when there is nothing to resume", async () => {
    let asked = 0;
    const s = fakeSftp();
    expect(await startPoint(s, localFile(pkg), "/r", pkg.length, async () => (asked++, null), T)).toBe(0);
    expect(asked).toBe(0);
  });
});

describe("putFrom", () => {
  const pkg = Buffer.from("0123456789abcdefghijklmnopqrstuvwxyz");

  it("from 0 truncates what was there and writes the whole package", async () => {
    const s = fakeSftp(new Map([["/r", Buffer.alloc(100, 0x2e)]]));
    const sent: number[] = [];
    await putFrom(s, localFile(pkg), "/r", 0, pkg.length, (d) => sent.push(d), T);
    expect(s.files.get("/r")).toEqual(pkg);
    expect(s.log[0]).toBe("open w");
    expect(s.log.at(-1)).toBe("close");
    expect(sent.at(-1)).toBe(pkg.length);
  });

  it("from N keeps the bytes before N and writes the rest", async () => {
    const there = Buffer.concat([Buffer.from("KEPTKEPTKEPT"), Buffer.alloc(30, 0x2e)]);
    const s = fakeSftp(new Map([["/r", there]]));
    const sent: number[] = [];
    await putFrom(s, localFile(pkg), "/r", 12, pkg.length, (d) => sent.push(d), T);
    expect(s.files.get("/r")!.subarray(0, pkg.length).toString()).toBe("KEPTKEPTKEPT" + pkg.subarray(12).toString());
    expect(s.log[0]).toBe("open r+");
    expect(s.log.filter((l) => l.startsWith("write")).every((l) => Number(l.split(" ")[1]) >= 12)).toBe(true);
    expect(Math.min(...sent)).toBeGreaterThan(12);
    expect(sent.at(-1)).toBe(pkg.length);
  });

  it("writes nothing when there is nothing left to send", async () => {
    const s = fakeSftp(new Map([["/r", Buffer.from(pkg)]]));
    await putFrom(s, localFile(pkg), "/r", pkg.length, pkg.length, () => undefined, T);
    expect(s.log.filter((l) => l.startsWith("write"))).toEqual([]);
  });

  it("rejects with the first error only after the writes in flight settled, and sends no write after it", async () => {
    const s = fakeSftp();
    let inFlight = 0;
    let failedAt = -1;
    const after: number[] = [];
    const inner = s.write.bind(s);
    s.write = (h, buf, off, len, pos, cb) => {
      if (failedAt >= 0) after.push(pos);
      inFlight++;
      const done = (err?: Error | null) => {
        inFlight--;
        if (err && failedAt < 0) failedAt = pos;
        cb(err);
      };
      // The write at 4 fails at once; the one at 0, sent beside it, answers later.
      if (pos === 4) setTimeout(() => done(new Error("Failure")), 1);
      else setTimeout(() => inner(h, buf, off, len, pos, (e) => done(e)), 20);
    };
    let settledWhenRejected = -1;
    await putFrom(s, localFile(pkg), "/r", 0, pkg.length, () => undefined, T).catch((e: Error) => {
      settledWhenRejected = inFlight;
      expect(e.message).toBe("Failure");
    });
    expect(failedAt).toBe(4);
    expect(settledWhenRejected).toBe(0);
    expect(after).toEqual([]);
  });

  it("says so when the target refuses to open the file", async () => {
    const s = fakeSftp();
    await expect(putFrom(s, localFile(pkg), "/missing", 12, pkg.length, () => undefined, T)).rejects.toThrow("/missing: No such file");
  });
});
