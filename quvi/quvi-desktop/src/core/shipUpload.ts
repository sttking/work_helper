// A package's SFTP upload that takes up again where a cut one stopped — every delivery, the app's own included. What the
// target holds is trusted only after the part before the resume point hashes the same on both sides; otherwise it starts
// from 0.
import { createHash } from "node:crypto";
import { createReadStream } from "node:fs";
import { open as openFile } from "node:fs/promises";
import { say } from "./i18n";

/** One write request's bytes — ssh2's own default for `fastPut`, which this replaces. */
export const UPLOAD_CHUNK = 32 * 1024;
/** Write requests in flight at once — ssh2's own default for `fastPut`, a 2 MiB window. */
export const UPLOAD_IN_FLIGHT = 64;
/**
 * A cut upload may have had a window of writes in flight, so what the target holds is not known to be whole up to its
 * length. A resume starts this far behind the end of what is there.
 */
export const RESUME_GUARD = 8 * 1024 * 1024;

/** The tuning a test shrinks; production uses the constants above. */
export interface UploadTuning {
  chunk: number;
  inFlight: number;
  guard: number;
}
export const UPLOAD_TUNING: UploadTuning = { chunk: UPLOAD_CHUNK, inFlight: UPLOAD_IN_FLIGHT, guard: RESUME_GUARD };

/** The SFTP calls an upload makes — `ssh2`'s `SFTPWrapper` has them, and a test gives them in memory. */
export interface PutSftp {
  open(path: string, flags: "w" | "r+", cb: (err: Error | null | undefined, handle: Buffer) => void): void;
  write(handle: Buffer, buf: Buffer, offset: number, length: number, position: number, cb: (err?: Error | null) => void): void;
  close(handle: Buffer, cb: (err?: Error | null) => void): void;
  stat(path: string, cb: (err: Error | null | undefined, stats: { size: number }) => void): void;
}

/**
 * Where an upload of `size` bytes to a target that already holds `have` bytes of the file (null: none) may start. Nothing
 * there, more than the package, or no more than the guard starts over; otherwise it is the guard's distance behind the end
 * of what is there, rounded down to a chunk — a candidate only, until {@link resumeFrom} has compared the part before it.
 */
export function resumePoint(have: number | null, size: number, t: UploadTuning = UPLOAD_TUNING): number {
  if (have == null || have > size || have <= t.guard) return 0;
  return Math.floor((have - t.guard) / t.chunk) * t.chunk;
}

/**
 * Where the upload starts: `point` when the target's sha256 of the bytes before it (`theirs`; null — the target could not
 * hash them) equals the package's (`ours`), else 0.
 */
export function resumeFrom(point: number, ours: string, theirs: string | null): number {
  return point > 0 && theirs !== null && theirs.trim().toLowerCase() === ours.toLowerCase() ? point : 0;
}

/** The sha256 of the first `n` bytes of a local file (hex). */
export async function sha256Prefix(file: string, n: number): Promise<string> {
  const h = createHash("sha256");
  if (n > 0) for await (const chunk of createReadStream(file, { start: 0, end: n - 1 })) h.update(chunk as Buffer);
  return h.digest("hex");
}

/** The size of a remote file — null when it is not there. */
export function remoteSize(f: Pick<PutSftp, "stat">, path: string): Promise<number | null> {
  return new Promise((ok) => f.stat(path, (err, st) => ok(err ? null : Number(st.size))));
}

/**
 * Where to start uploading `file` (`size` bytes) to `remote`: {@link resumePoint} of what the target holds, kept only when
 * `remotePrefix(n)` — the target's sha256 of its first `n` bytes, null when it cannot say — matches the package's.
 */
export async function startPoint(
  f: Pick<PutSftp, "stat">,
  file: string,
  remote: string,
  size: number,
  remotePrefix: (n: number) => Promise<string | null>,
  t: UploadTuning = UPLOAD_TUNING,
): Promise<number> {
  const point = resumePoint(await remoteSize(f, remote), size, t);
  if (point === 0) return 0;
  const theirs = await remotePrefix(point).catch(() => null);
  return resumeFrom(point, await sha256Prefix(file, point), theirs);
}

/**
 * Writes `file` into `remote` from byte `from` up to `size`, `inFlight` requests at a time. From 0 the target's file is
 * truncated; from anywhere else it is kept (`r+`) and written over from there. `onSent` is told the bytes done so far
 * (those completed, counting the part before `from`). Rejects with the first error once what was in flight has settled.
 */
export async function putFrom(
  f: PutSftp,
  file: string,
  remote: string,
  from: number,
  size: number,
  onSent: (done: number) => void,
  t: UploadTuning = UPLOAD_TUNING,
): Promise<void> {
  const handle = await new Promise<Buffer>((ok, fail) =>
    f.open(remote, from === 0 ? "w" : "r+", (err, h) => (err ? fail(new Error(`${remote}: ${err.message}`)) : ok(h))),
  );
  // After a failure the channel may be gone, and a gone channel answers no request again: that close is not waited for.
  const abandon = () => {
    try {
      f.close(handle, () => undefined);
    } catch {
      // Gone already.
    }
  };
  let local;
  try {
    local = await openFile(file, "r");
  } catch (e) {
    abandon();
    throw e;
  }
  try {
    await writeAll(f, handle, local, from, size, onSent, t);
  } catch (e) {
    abandon();
    throw e;
  } finally {
    await local.close();
  }
  await new Promise<void>((ok) => f.close(handle, () => ok()));
}

function writeAll(
  f: PutSftp,
  handle: Buffer,
  local: { read(buf: Buffer, off: number, len: number, pos: number): Promise<{ bytesRead: number }> },
  from: number,
  size: number,
  onSent: (done: number) => void,
  t: UploadTuning,
): Promise<void> {
  return new Promise<void>((resolve, reject) => {
    let next = from;
    let done = from;
    let active = 0;
    let failed: Error | null = null;
    const settle = (len: number, err: Error | null | undefined) => {
      active--;
      if (err) failed ??= err;
      else if (len > 0) {
        done += len;
        onSent(done);
      }
      if (failed != null) return active === 0 ? reject(failed) : undefined;
      if (next >= size && active === 0) return resolve();
      pump();
    };
    const pump = () => {
      while (failed == null && active < t.inFlight && next < size) {
        const pos = next;
        const len = Math.min(t.chunk, size - pos);
        next += len;
        active++;
        const buf = Buffer.allocUnsafe(len);
        local.read(buf, 0, len, pos).then(
          ({ bytesRead }) => {
            if (bytesRead !== len) return settle(0, new Error(say("ship.shortRead", { offset: pos, wanted: len, bytesRead })));
            // trap: a write sent after another failed may go to a channel that answers no more, and would never settle.
            if (failed != null) return settle(0, null);
            try {
              f.write(handle, buf, 0, len, pos, (err) => settle(len, err));
            } catch (e) {
              settle(0, e as Error);
            }
          },
          (e: unknown) => settle(0, e as Error),
        );
      }
    };
    if (from >= size) return resolve();
    pump();
  });
}
