// The Claude process a daemon started, and ending it when that daemon is gone. Claude Code finishes the turn it is in when
// its input ends, tool calls included: a CLI whose daemon died works on with nobody reading it, beside the CLI that the
// next message resumes the same record with, and the work is done twice.
//
// The daemon writes down which process it started (pids and their start times, no word of the conversation), so whoever
// comes after it can tell. Without /proc nothing is recorded and nothing is ended.

import { readFileSync, writeFileSync } from 'node:fs';

/** A pid alone may have been given to another process since; with the start time it is one process. */
type Identity = string;

/** How long the CLI gets to stop its commands and save its record before it is killed. arbitrary. */
const LEAVE_MS = 5_000;

const recordOf = (socketPath: string) => socketPath.replace(/\.sock$/, '') + '.cli';

/** `<pid> <start time>`, or null when no such process runs. */
function identityOf(pid: number): Identity | null {
  try {
    const stat = readFileSync(`/proc/${pid}/stat`, 'utf8');
    // The name before the last parenthesis may hold spaces. After it: the state, and the start time as the 20th.
    const fields = stat.slice(stat.lastIndexOf(')') + 2).split(' ');
    return fields[0] === 'Z' ? null : `${pid} ${fields[19]}`;
  } catch {
    return null;
  }
}

const pidOf = (id: Identity) => Number(id.split(' ')[0]);
const runs = (id: Identity) => identityOf(pidOf(id)) === id;

function childrenOf(pid: number): number[] {
  try {
    return readFileSync(`/proc/${pid}/task/${pid}/children`, 'utf8').trim().split(' ').filter(Boolean).map(Number);
  } catch {
    return [];
  }
}

/** Writes down the processes this one has started: the daemon starts nothing but Claude Code. */
export function recordStarted(socketPath: string): void {
  const own = [process.pid, ...childrenOf(process.pid)].map(identityOf).filter((id) => id != null);
  if (own.length < 2) return;
  try {
    writeFileSync(recordOf(socketPath), own.join('\n'), { mode: 0o600 });
  } catch {
    // A full disk must not keep the session from opening.
  }
}

/** Ends what a daemon that is gone left running, and returns how many there were. One whose daemon lives is left alone. */
export async function endLeftBehind(socketPath: string): Promise<number> {
  let written: Identity[];
  try {
    written = readFileSync(recordOf(socketPath), 'utf8').split('\n');
  } catch {
    return 0;
  }
  const [daemon, ...started] = written;
  if (daemon == null || (runs(daemon) && pidOf(daemon) !== process.pid)) return 0;
  const left = started.filter(runs);
  for (const id of left) signal(id, 'SIGTERM');
  const deadline = Date.now() + LEAVE_MS;
  while (left.some(runs) && Date.now() < deadline) await new Promise((r) => setTimeout(r, 50));
  for (const id of left.filter(runs)) signal(id, 'SIGKILL');
  return left.length;
}

function signal(id: Identity, name: 'SIGTERM' | 'SIGKILL'): void {
  try {
    process.kill(pidOf(id), name);
  } catch {
    // It left by itself.
  }
}
