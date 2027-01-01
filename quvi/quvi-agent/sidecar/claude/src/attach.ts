// What the agent starts: the sidecar as the agent sees it, a process that reads requests on its standard input and answers
// on its standard output. It carries the lines to the daemon that holds the session (starting it if none is running) and
// the daemon's lines back. When the agent goes away — its standard input ends, or this process is killed — only the
// connection closes: the session lives on in the daemon.

import { spawn, type ChildProcess } from 'node:child_process';
import { chmodSync, mkdirSync, openSync, readFileSync } from 'node:fs';
import { connect, type Socket } from 'node:net';
import { dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { daemonEnv } from './env.js';
import { endLeftBehind } from './left-behind.js';

const socketPath = process.env.QUVI_SIDECAR_SOCKET;
if (!socketPath) {
  process.stderr.write('QUVI_SIDECAR_SOCKET is required\n');
  process.exit(2);
}
const sock: string = socketPath;

/** Why the channel ended, for the agent's log: it keeps only lines that begin this way. Never a word of the conversation. */
const tell = (why: string) => process.stderr.write(`[session-channel] ${why}\n`);

/** Kills the container's memory ceiling has made so far (cgroup v2); null when it does not say. */
function oomKills(): number | null {
  try {
    const m = /^oom_kill (\d+)$/m.exec(readFileSync('/sys/fs/cgroup/memory.events', 'utf8'));
    return m ? Number(m[1]) : null;
  } catch {
    return null;
  }
}
const oomKillsBefore = oomKills();

/** How long the daemon gets to start — node and the SDK load in it. arbitrary. */
const SPAWN_WAIT_MS = 20_000;

function tryConnect(): Promise<Socket | null> {
  return new Promise((resolve) => {
    const s = connect(sock);
    s.once('connect', () => resolve(s));
    s.once('error', () => resolve(null));
  });
}

/**
 * The daemon starts on the environment the lease needs, the shell's names and the sidecar's own (`daemonEnv`), and nothing
 * else of this process's: it is started from the agent's side and must not carry what the agent happens to hold.
 */
function spawnDaemon(): ChildProcess {
  mkdirSync(dirname(sock), { recursive: true, mode: 0o700 });
  chmodSync(dirname(sock), 0o700);
  const log = openSync(sock.replace(/\.sock$/, '') + '.log', 'a', 0o600);
  const daemon = fileURLToPath(new URL('./daemon.js', import.meta.url));
  const child = spawn(process.execPath, [daemon], { env: daemonEnv(process.env), detached: true, stdio: ['ignore', log, log] });
  child.unref();
  return child;
}

/** How the daemon ended. Only the process that started it is told. */
let daemonEnd: Promise<string> | null = null;
/** The socket closes a moment before the daemon's end is known. arbitrary. */
const END_WAIT_MS = 500;

let socket = await tryConnect();
if (socket == null) {
  const started = spawnDaemon();
  daemonEnd = new Promise((resolve) => started.once('exit', (code, signal) => resolve(signal ?? `exit code ${code}`)));
  const deadline = Date.now() + SPAWN_WAIT_MS;
  while (socket == null && Date.now() < deadline) {
    await new Promise((r) => setTimeout(r, 100));
    socket = await tryConnect();
  }
}
if (socket == null) {
  process.stdout.write(JSON.stringify({ type: 'error', code: 'sidecar_not_started', message: 'the session daemon did not start' }) + '\n');
  process.exit(1);
}
const daemon: Socket = socket;

process.stdin.pipe(daemon, { end: false });
daemon.pipe(process.stdout, { end: false });
// The agent's side ended, or this process was told to: let go of the connection, not of the session.
let letGo = false;
function release(): void {
  letGo = true;
  daemon.destroy();
}
process.stdin.on('end', release);
for (const sig of ['SIGTERM', 'SIGINT', 'SIGHUP'] as const) {
  process.on(sig, () => {
    tell(`the channel got ${sig}`);
    release();
  });
}
let failed = false;
daemon.on('error', () => {
  failed = true;
});
daemon.on('close', () => void leave());

async function leave(): Promise<void> {
  if (!letGo) {
    const how =
      daemonEnd == null
        ? 'unknown, an earlier channel started it'
        : await Promise.race([daemonEnd, new Promise<string>((r) => setTimeout(() => r('still running'), END_WAIT_MS))]);
    const killed = oomKillsBefore == null ? null : (oomKills() ?? oomKillsBefore) - oomKillsBefore;
    tell(`the session daemon closed the connection; its end: ${how}; out-of-memory kills meanwhile: ${killed ?? 'unknown'}`);
    // Before the agent hears that the turn is over: a daemon that was killed could not end its Claude itself.
    const left = await endLeftBehind(sock);
    if (left > 0) tell(`ended ${left} claude process(es) the daemon left running`);
  }
  // Whatever the daemon had written is out before this process ends.
  process.stdout.write('', () => process.exit(failed ? 1 : 0));
}
