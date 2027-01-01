// Running a remote server call (core/remoteTools.ts) on a connection this PC holds — a `key` customer domain's pinned
// target. `remote_exec` sends the agent's command after a `cd` into
// the directory; the file calls go over SFTP and keep to the directory as the host resolves it: the directory and the path
// are both resolved there (symlinks followed), and a path that is not the directory or inside it is refused before a byte
// moves. A pulled file must be a regular file within the bound and is read whole; a pushed file's bytes come from quring
// only after the path has passed, and must be exactly the size the call stated. A `remote_exec` that names secret slots
// gets their values on its stdin and has them masked in its output (core/secrets.ts).
// It runs what it is handed: whether a call runs unasked is decided before, in relay.ts by the app's own judgement
// (core/ownJudgement.ts), never by quring's `auto` alone.
import { posix } from "node:path";
import type { Client, ClientChannel, SFTPWrapper, Stats } from "ssh2";
import { REMOTE_PULL_MAX_BYTES, REMOTE_PUSH_MAX_BYTES } from "@contracts/remote";
import { readCapped, TooLarge } from "../../core/capped";
import { inSharedDir, weightyFile, type WrittenFile } from "../../core/commandRules";
import { fileNameOf, isInside, parentOf, type RemotePlan, sftpPath } from "../../core/remoteTools";
import { OutputMasker, type SecretValue, secretStdin } from "../../core/secrets";
import { endError } from "../../core/execEnd";
import type { RelayResult } from "./callKinds";
import { exec, type ExecIo, openSftp } from "./ssh";
import { say } from "../../core/i18n";

export class RemoteRefused extends Error {}

export interface RemoteRunHooks {
  /** The pushed file's bytes (`GET /relay/:id/content`), read up to `max`. */
  content(max: number): Promise<Buffer>;
  /**
   * The values of the slots a `remote_exec` names, in its order (core/secrets.ts) — taken at the moment it runs; throws,
   * in words, when the app holds none for one of them. Absent: a command that names slots is refused.
   */
  secrets?(names: readonly string[]): SecretValue[];
  /**
   * The rules let a push run by the path it names: refuse one that a link takes to a file they would have asked about
   * (core/commandRules.ts `weightyFile`). Absent: every push here was asked.
   */
  judgedByPath?: boolean;
  /** The files a `remote_exec` run unasked may write, as its line names them: refused when a link takes one elsewhere (RD-I3d). */
  writes?: readonly WrittenFile[];
  /** The command's channel, as soon as it opens — [지금 모두 중지] signals it. */
  onStream?(s: ClientChannel): void;
}

function call<T>(fn: (cb: (err: Error | null | undefined, v?: T) => void) => void, what: string): Promise<T> {
  return new Promise<T>((ok, fail) => fn((err, v) => (err ? fail(new Error(`${what}: ${err.message}`)) : ok(v as T))));
}

const sftpOf = openSftp;

const realpath = (s: SFTPWrapper, p: string) => call<string>((cb) => s.realpath(sftpPath(p), cb), p);

/** `lstat`, or null when nothing is there. */
async function lstatOrNull(s: SFTPWrapper, p: string): Promise<Stats | null> {
  try {
    return await call<Stats>((cb) => s.lstat(p, cb), p);
  } catch (e) {
    if (/no such file|does not exist/i.test(e instanceof Error ? e.message : "")) return null;
    throw e;
  }
}

/** The directory as the host resolves it; refused when it is not a directory there. */
async function resolvedDir(s: SFTPWrapper, dir: string): Promise<string> {
  let real: string;
  try {
    real = await realpath(s, dir);
  } catch (e) {
    throw new RemoteRefused(say("run.noStart", { error: e instanceof Error ? e.message : e }));
  }
  const st = await call<Stats>((cb) => s.stat(real, cb), real);
  if (!st.isDirectory()) throw new RemoteRefused(say("run.notDir", { dir }));
  return real;
}

function outside(path: string, real: string, dir: string, realDir: string): RemoteRefused {
  const via = real === path ? "" : ` (${real})`;
  return new RemoteRefused(say("run.outside", { path, via, dir, real: realDir === dir ? "" : ` (${realDir})` }));
}

export async function runRemote(client: Client, p: RemotePlan, hooks: RemoteRunHooks): Promise<RelayResult> {
  if (p.tool === "remote_exec") {
    if (hooks.writes !== undefined && hooks.writes.length > 0) {
      const refused = await refusedWrite(client, p.dir, hooks.writes);
      if (refused !== null) return { ok: false, error: refused };
    }
    // A secret slot's value goes to this one command's stdin, read by the line's own first lines, and every occurrence
    // of it in the output is masked before anything is kept (ADR v7sq2k).
    let io: ExecIo = {};
    if (p.secrets.length > 0) {
      if (!hooks.secrets) return { ok: false, error: say("run.noSlots") };
      const values = hooks.secrets(p.secrets);
      io = { stdin: secretStdin(values), filter: () => new OutputMasker(values) };
    }
    const r = await exec({ client }, p.line, undefined, hooks.onStream, io);
    const error = endError(r.exitCode, r.signal);
    return {
      ok: r.exitCode === 0,
      ...(r.exitCode !== null ? { exitCode: r.exitCode } : {}),
      stdout: r.stdout.toString(),
      stderr: r.stderr.toString(),
      ...(error ? { error } : {}),
    };
  }
  const s = await sftpOf(client);
  try {
    const realDir = await resolvedDir(s, p.dir);
    return p.tool === "remote_pull" ? await pull(s, p, realDir) : await push(s, p, realDir, hooks);
  } catch (e) {
    if (e instanceof RemoteRefused || e instanceof TooLarge) return { ok: false, error: e.message };
    throw e;
  } finally {
    s.end();
  }
}

/** Why the files a command would write are not where its line says, in words; null when they are. */
async function refusedWrite(client: Client, dir: string, writes: readonly WrittenFile[]): Promise<string | null> {
  const s = await sftpOf(client);
  try {
    const realDir = await resolvedDir(s, dir);
    // One path once, however many of the line's commands write it.
    const each = new Map(writes.map((w) => [`${w.entry} ${w.path}`, w]));
    await Promise.all([...each.values()].map((w) => unlinked(s, w, dir, realDir)));
    await Promise.all(movedOnto(writes).map((w) => unmoved(s, w, dir, realDir)));
    return null;
  } catch (e) {
    if (e instanceof RemoteRefused) return e.message;
    throw e;
  } finally {
    s.end();
  }
}

type JudgedPath = Pick<WrittenFile, "path" | "dir" | "entry">;

/**
 * What the host has now at the places another command of the line may write through once `mv` has moved them: what is moved
 * away, and under it the end of each path another command writes.
 */
function movedOnto(writes: readonly WrittenFile[]): JudgedPath[] {
  const out = new Map<string, JudgedPath>();
  const add = (path: string, dir: string) => out.set(`${dir} ${path}`, { path, dir, entry: false });
  for (const from of writes.filter((w) => w.entry)) {
    for (const to of writes.filter((w) => w.by !== from.by)) {
      add(from.path, from.dir);
      const names = to.path.split("/").filter((n) => n !== "" && n !== "." && n !== "~");
      for (let i = 1; i < names.length; i++) add(`${from.path}/${names.slice(i).join("/")}`, from.dir);
    }
  }
  return [...out.values()];
}

async function unmoved(s: SFTPWrapper, w: JudgedPath, dir: string, realDir: string): Promise<void> {
  try {
    await unlinked(s, w, dir, realDir);
  } catch (e) {
    if (!(e instanceof RemoteRefused)) throw e;
    throw new RemoteRefused(say("run.mvLink", { path: w.path }));
  }
}

/** The nearest directory of `path` that is there, as the host resolves it, and the names below it: nothing is there, so no link either. */
async function nearest(s: SFTPWrapper, path: string): Promise<{ real: string; there: Stats; rest: string }> {
  let parent = parentOf(path);
  let rest = fileNameOf(path);
  for (;;) {
    const real = await realpath(s, parent).catch(() => "");
    // Some hosts resolve a name that is not there too.
    const there = real === "" ? null : await call<Stats>((cb) => s.stat(real, cb), real).catch(() => null);
    if (there !== null) return { real, there, rest };
    if (parent === parentOf(parent)) throw new RemoteRefused(say("run.noWriteDir", { path }));
    rest = `${fileNameOf(parent)}/${rest}`;
    parent = parentOf(parent);
  }
}

async function unlinked(s: SFTPWrapper, w: JudgedPath, dir: string, realDir: string): Promise<void> {
  const { real, there, rest } = await nearest(s, w.path);
  let dest = posix.join(real, rest);
  if (!w.entry && !rest.includes("/") && there.isDirectory() && (await lstatOrNull(s, dest))?.isSymbolicLink()) {
    dest = await realpath(s, dest).catch(() => {
      throw new RemoteRefused(say("run.deadLink", { path: w.path }));
    });
  }
  let root = realDir;
  if (w.dir !== dir) {
    // A directory the line enters, which only its text names: where it is on the host is judged as well.
    const at = await nearest(s, `${w.dir}/_`);
    root = parentOf(posix.join(at.real, at.rest));
  }
  if (root === "/" || !isInside(root, dest) || weightyFile(dest) !== null || (w.dir !== dir && inSharedDir(dest))) {
    throw new RemoteRefused(say("run.realPathCommand", { path: w.path, dest }));
  }
}

async function pull(s: SFTPWrapper, p: Extract<RemotePlan, { tool: "remote_pull" }>, realDir: string): Promise<RelayResult> {
  let real: string;
  try {
    real = await realpath(s, p.path);
  } catch (e) {
    throw new RemoteRefused(say("run.noFile", { error: e instanceof Error ? e.message : e }));
  }
  if (!isInside(realDir, real)) throw outside(p.path, real, p.dir, realDir);
  const st = await call<Stats>((cb) => s.stat(real, cb), real);
  if (!st.isFile()) throw new RemoteRefused(say("run.notRegularGet", { path: p.path }));
  if (Number(st.size) > REMOTE_PULL_MAX_BYTES) {
    throw new RemoteRefused(say("run.tooBigGet", { path: p.path, size: st.size, max: REMOTE_PULL_MAX_BYTES }));
  }
  // Read up to the bound whatever the size said: the file may grow while it is read.
  const rs = s.createReadStream(real);
  // ssh2 emits `error` on a read stream when a read or the close of its handle fails, also after this loop has left it
  // (past the bound, or the channel closing under it); an `error` with no listener left would be uncaught.
  rs.on("error", () => undefined);
  try {
    const data = await readCapped(rs as AsyncIterable<Buffer>, REMOTE_PULL_MAX_BYTES);
    return { ok: true, contentBase64: data.toString("base64") };
  } finally {
    rs.destroy();
  }
}

async function push(s: SFTPWrapper, p: Extract<RemotePlan, { tool: "remote_push" }>, realDir: string, hooks: RemoteRunHooks): Promise<RelayResult> {
  const name = fileNameOf(p.path);
  const parent = parentOf(p.path);
  let realParent: string;
  try {
    realParent = await realpath(s, parent);
  } catch (e) {
    throw new RemoteRefused(say("run.noDirToWrite", { error: e instanceof Error ? e.message : e }));
  }
  if (!isInside(realDir, realParent)) throw outside(parent, realParent, p.dir, realDir);
  const target = posix.join(realParent, name);
  // What is there now: a link is followed and must stay inside too; anything but a regular file is never replaced.
  const there = await lstatOrNull(s, target);
  let dest = target;
  if (there?.isSymbolicLink()) {
    dest = await realpath(s, target).catch(() => {
      throw new RemoteRefused(say("run.deadLink", { path: p.path }));
    });
    if (!isInside(realDir, dest)) throw outside(p.path, dest, p.dir, realDir);
    const st = await call<Stats>((cb) => s.stat(dest, cb), dest);
    if (!st.isFile()) throw new RemoteRefused(say("run.notRegularPut", { path: p.path }));
  } else if (there && !there.isFile()) {
    throw new RemoteRefused(say("run.notRegularPut", { path: p.path }));
  }
  if (hooks.judgedByPath && weightyFile(p.path) === null && weightyFile(dest) !== null) {
    throw new RemoteRefused(say("run.realPathPut", { path: p.path, dest }));
  }
  const bytes = await hooks.content(REMOTE_PUSH_MAX_BYTES);
  if (bytes.length !== p.size) throw new RemoteRefused(say("run.sizeDiffers", { bytes: bytes.length, size: p.size }));
  await call<void>((cb) => s.writeFile(dest, bytes, cb), dest);
  return { ok: true, stdout: say("run.wrote", { dest, bytes: bytes.length }) };
}
