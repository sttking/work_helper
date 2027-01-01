// The commands conversations run on this PC (PCU-I5): started as the person, in the shell the system has, and kept until they
// end — a command may go on after the call that started it was answered. Nothing here decides whether one may run.
import { type ChildProcess, execFile, spawn } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { HeadTail } from "../../core/capture";
import { endError } from "../../core/execEnd";
import { say } from "../../core/i18n";
import { psParts, type PsParts, READER } from "../../core/powershellRules";
import type { ShellName } from "../../core/pcShell";
import { Refused } from "../relay/callKinds";

/** How much of each output stays in memory; a command that says more is to write a file. */
const KEEP_BYTES = 4 * 1024 * 1024;
/** Ended commands whose output can still be asked for. */
const KEEP_ENDED = 30;
/** A program the command left running may hold its output open: what comes after this is not waited for. */
const DRAIN_MS = 500;
const KILL_MS = 3_000;
/** The app's end waits for the stops: one that hangs must not hold it. */
const TASKKILL_MS = 10_000;
const READ_MS = 20_000;

/** The script comes on the standard input, so that it is as long as it needs to be and is on no command line. */
export const POWERSHELL_RUN = [
  "$ProgressPreference='SilentlyContinue'",
  "$OutputEncoding=[Console]::OutputEncoding=New-Object System.Text.UTF8Encoding $false",
  "$quviIn=(New-Object System.IO.StreamReader([Console]::OpenStandardInput(),(New-Object System.Text.UTF8Encoding $false))).ReadToEnd()",
  // Whether its last statement did what it said is known only right after it.
  "$quviRun=[ScriptBlock]::Create($quviIn+[char]10+'$global:quviOk=$?')",
  "$global:LASTEXITCODE=0;$global:quviOk=$true",
  // Wide, so that a table is not cut at the width of a window nobody sees.
  ". $quviRun|Out-String -Stream -Width 400|ForEach-Object{$_.TrimEnd()}",
  "if($global:LASTEXITCODE){exit $global:LASTEXITCODE};if(-not $global:quviOk){exit 1}",
].join("\n");

const powershellArgs = (command: string): string[] => ["-NoLogo", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "RemoteSigned", "-OutputFormat", "Text", "-Command", command];

export interface ShellHost {
  name: ShellName;
  program: string;
  env: NodeJS.ProcessEnv;
  home: string;
}

/** An app started from the Dock has only the system's PATH; the person's own is what their login shell says. */
async function loginPath(shell: string): Promise<string | null> {
  return new Promise((done) => {
    const mark = "quvi-path:";
    execFile(shell, ["-ilc", `printf '\\n${mark}%s\\n' "$PATH"`], { timeout: 5_000, encoding: "utf8" }, (_e, out) =>
      done(out.split("\n").findLast((l) => l.startsWith(mark))?.slice(mark.length) || null));
  });
}

export async function thisShell(): Promise<ShellHost> {
  const env: NodeJS.ProcessEnv = { ...process.env };
  delete env["ELECTRON_RUN_AS_NODE"];
  if (process.platform === "win32") {
    return { name: "powershell", program: path.join(process.env["SystemRoot"] ?? "C:\\Windows", "System32", "WindowsPowerShell", "v1.0", "powershell.exe"), env, home: os.homedir() };
  }
  const own = await loginPath(process.env["SHELL"] || "/bin/zsh");
  return { name: "bash", program: "/bin/bash", env: own === null ? env : { ...env, PATH: own }, home: os.homedir() };
}

/** The parts of a PowerShell script, read by the shell that would run it; null when it could not be. Nothing in it is run. */
export function readParts(h: ShellHost, script: string): Promise<PsParts | null> {
  return new Promise((done) => {
    const p = execFile(h.program, powershellArgs(READER), { env: h.env, timeout: READ_MS, maxBuffer: 64 * 1024 * 1024, windowsHide: true, encoding: "utf8" }, (e, out) => done(e ? null : psParts(out)));
    p.stdin?.on("error", () => undefined);
    p.stdin?.end(script);
  });
}

export interface JobEnd {
  exitCode: number | null;
  error: string | null;
  at: number;
}

export interface Job {
  id: string;
  conversation: string;
  grant: string;
  startedAt: number;
  out: HeadTail;
  err: HeadTail;
  end: JobEnd | null;
  /** Settles when it has ended. */
  done: Promise<void>;
  stopped: boolean;
  stop(): void;
}

export class Shell {
  private readonly jobs = new Map<string, Job>();
  private host: Promise<ShellHost> | null = null;
  /** Stops that are not through yet; the shell itself may be over before what it started is. */
  private readonly stopping = new Set<Promise<void>>();
  private over = false;

  constructor(private readonly of: () => Promise<ShellHost> = thisShell) {}

  where(): Promise<ShellHost> {
    return (this.host ??= this.of());
  }

  /** `through`: the program that starts the shell kept out of the blocked places (PCU-I12); null: the shell is started as it is. */
  async start(p: { id: string; conversation: string; grant: string; script: string; dir: string; through?: string | null }): Promise<Job> {
    const h = await this.where();
    if (this.over) throw new Refused(say("shell.ended"));
    if (!fs.statSync(p.dir, { throwIfNoEntry: false })?.isDirectory()) throw new Refused(say("shell.noDir", { dir: p.dir }));
    const windows = h.name === "powershell";
    // A group of its own, so that what the command started is stopped with it.
    const args = windows ? powershellArgs(POWERSHELL_RUN) : ["-c", p.script];
    const child = spawn(p.through ?? h.program, p.through ? ["shell", h.program, ...args] : args, { cwd: p.dir, env: h.env, windowsHide: true, detached: !windows, stdio: ["pipe", "pipe", "pipe"] });
    child.stdin.on("error", () => undefined);
    child.stdin.end(windows ? p.script : undefined);
    const [out, err] = [new HeadTail(KEEP_BYTES), new HeadTail(KEEP_BYTES)];
    child.stdout.on("data", (b: Buffer) => out.push(b));
    child.stderr.on("data", (b: Buffer) => err.push(b));
    let ended = (): void => undefined;
    const job: Job = {
      id: p.id, conversation: p.conversation, grant: p.grant, startedAt: Date.now(), out, err, end: null, stopped: false,
      done: new Promise((go) => (ended = go)),
      stop: () => {
        if (job.end !== null || job.stopped) return;
        job.stopped = true;
        const through = killTree(child, windows).finally(() => this.stopping.delete(through));
        this.stopping.add(through);
      },
    };
    const end = (exitCode: number | null, error: string | null): void => {
      if (job.end !== null) return;
      job.end = { exitCode, error, at: Date.now() };
      child.stdout.destroy();
      child.stderr.destroy();
      this.forget();
      ended();
    };
    child.on("error", (e) => end(null, say("shell.notStarted", { error: e.message })));
    child.on("close", (code, signal) => end(code, endError(code, signal)));
    child.on("exit", (code, signal) => setTimeout(() => end(code, endError(code, signal)), DRAIN_MS));
    this.jobs.set(p.id, job);
    return job;
  }

  /** One of the conversation's own; another's is not told apart from none. */
  job(id: string, conversation: string): Job {
    const j = this.jobs.get(id);
    if (j === undefined || j.conversation !== conversation) throw new Refused(say("shell.gone"));
    return j;
  }

  /** Stops what runs by the grant, or everything. */
  stop(grant?: string): void {
    for (const j of this.jobs.values()) if (grant === undefined || j.grant === grant) j.stop();
  }

  /** The app ends: stops everything and starts nothing more. Settles when that is through; null when there is nothing to wait for. */
  end(): Promise<void> | null {
    this.over = true;
    this.stop();
    return this.stopping.size === 0 ? null : Promise.all(this.stopping).then(() => undefined);
  }

  private forget(): void {
    const over = [...this.jobs.values()].filter((j) => j.end !== null).sort((a, b) => b.end!.at - a.end!.at);
    for (const j of over.slice(KEEP_ENDED)) this.jobs.delete(j.id);
  }
}

/** Settles when all of it is gone or was killed. */
async function killTree(child: ChildProcess, windows: boolean): Promise<void> {
  if (child.pid === undefined) return;
  if (windows) {
    const taskkill = path.join(process.env["SystemRoot"] ?? "C:\\Windows", "System32", "taskkill.exe");
    return new Promise((done) => {
      execFile(taskkill, ["/T", "/F", "/PID", String(child.pid)], { windowsHide: true, timeout: TASKKILL_MS }, () => done());
    });
  }
  const group = -child.pid;
  /** False: the group is gone. */
  const send = (signal: NodeJS.Signals | 0): boolean => {
    try {
      return process.kill(group, signal);
    } catch {
      return false;
    }
  };
  send("SIGTERM");
  const until = Date.now() + KILL_MS;
  while (send(0)) {
    if (Date.now() >= until) return void send("SIGKILL");
    await new Promise((go) => setTimeout(go, 50));
  }
}
