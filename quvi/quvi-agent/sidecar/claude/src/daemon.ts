// The process that holds the session. It listens on a Unix socket (a file, not a network port) and lives on when the agent
// that started it goes away — the next agent attaches through `attach.js` and finds the session where it was left.
//
// Started by `attach.js` when no one listens on the socket; nothing starts it by hand.
//
// The socket is the owner's (mode 0600 in a directory only the owner enters). Whatever can reach it can do what the
// session's own account can already do, no more: the credentials are the lease the daemon started with and the turn token
// the agent hands over, and the person is not named anywhere in it.

import { chmodSync, existsSync, readFileSync, rmSync, unlinkSync, writeFileSync } from 'node:fs';
import { connect, createServer, type Socket } from 'node:net';
import { randomUUID } from 'node:crypto';
import { createInterface } from 'node:readline';
import { pathToFileURL } from 'node:url';
import { leftOut } from './env.js';
import { endLeftBehind, recordStarted } from './left-behind.js';
import { hasRecord } from './record.js';
import { createSession, type Conn, type QueryFn } from './session.js';

const socketPath = process.env.QUVI_SIDECAR_SOCKET;
if (!socketPath) {
  process.stderr.write('QUVI_SIDECAR_SOCKET is required\n');
  process.exit(2);
}

const log = (line: string) => process.stderr.write(`${new Date().toISOString()} [claude-sidecar] ${line}\n`);

/** The SDK's `query`; a test names another module that exports one. */
async function loadQuery(): Promise<QueryFn> {
  const custom = process.env.QUVI_SIDECAR_QUERY_MODULE;
  const mod = custom ? await import(pathToFileURL(custom).href) : await import('@anthropic-ai/claude-agent-sdk');
  return mod.query as QueryFn;
}

/** The container's own count (cgroup v2). */
function oomKills(): number | null {
  try {
    const m = /^oom_kill (\d+)$/m.exec(readFileSync('/sys/fs/cgroup/memory.events', 'utf8'));
    return m ? Number(m[1]) : null;
  } catch {
    return null;
  }
}

/**
 * Says beside the socket that background work runs here: a sub-agent has no process of its own, and the agent looks for this
 * before it replaces the container. The pid is in it because a daemon that is killed leaves the file.
 */
function noteWork(tasks: number): void {
  const file = socketPath!.replace(/\.sock$/, '') + '.work';
  try {
    if (tasks > 0) writeFileSync(file, `${process.pid}\n`, { mode: 0o600 });
    else rmSync(file, { force: true });
  } catch (e) {
    log(`could not note the background work: ${e instanceof Error ? e.message : String(e)}`);
  }
}

const skipped = leftOut(process.env);
if (skipped.length > 0) log(`not passed on to the session: ${skipped.join(', ')}`);

const claude = await loadQuery();

const session = createSession({
  query: (params) => {
    const opened = claude(params);
    recordStarted(socketPath);
    return opened;
  },
  env: process.env,
  cwd: process.env.QUVI_SIDECAR_CWD || process.cwd(),
  newSessionId: randomUUID,
  log,
  oomKills,
  onBackground: noteWork,
  hasRecord: (sessionId) => hasRecord(process.env, sessionId),
});

function alive(): Promise<boolean> {
  return new Promise((resolve) => {
    const s = connect(socketPath as string);
    s.once('connect', () => {
      s.destroy();
      resolve(true);
    });
    s.once('error', () => resolve(false));
  });
}

const server = createServer((socket: Socket) => {
  socket.setEncoding('utf8');
  const conn: Conn = {
    write: (obj) => {
      if (!socket.destroyed) socket.write(JSON.stringify(obj) + '\n');
    },
    end: () => socket.end(),
  };
  socket.on('error', () => undefined);
  socket.on('close', () => session.detach(conn));
  const lines = createInterface({ input: socket, crlfDelay: Infinity });
  // readline re-emits its input's errors on itself: a write after the agent's side went away (EPIPE) would otherwise be an
  // unhandled 'error' that ends the daemon and the session with it (#11807). The socket's close detaches the connection.
  lines.on('error', () => undefined);
  lines.on('line', (line) => {
    if (line.trim() === '') return;
    void session.handle(conn, line).then((done) => {
      if (done === 'exit') {
        server.close();
        setTimeout(() => process.exit(0), 100);
      }
    });
  });
});

server.on('error', async (e: NodeJS.ErrnoException) => {
  if (e.code === 'EADDRINUSE') {
    if (await alive()) process.exit(0); // another attach started one first
    unlinkSync(socketPath as string);
    server.listen(socketPath as string);
    return;
  }
  log(`listen failed: ${e.message}`);
  process.exit(1);
});

// Told to end by a signal, the daemon takes its Claude along: left to itself, that one would finish the turn (left-behind.ts).
for (const sig of ['SIGTERM', 'SIGINT', 'SIGHUP'] as const) {
  process.once(sig, async () => {
    log(`got ${sig}, ending the claude session`);
    // Again while there is one: words that came in meanwhile may have opened the next.
    while ((await endLeftBehind(socketPath)) > 0);
    process.kill(process.pid, sig);
  });
}

if (existsSync(socketPath) && !(await alive())) unlinkSync(socketPath);
// Before anyone can open a session here: two of them would work on one record.
const left = await endLeftBehind(socketPath);
if (left > 0) log(`ended ${left} claude process(es) an earlier daemon left running`);
server.listen(socketPath, () => {
  chmodSync(socketPath as string, 0o600);
  log('listening');
});

// A daemon nobody attaches to and nothing runs in leaves on its own.
const idleMs = Number(process.env.QUVI_SIDECAR_IDLE_MS || 2 * 60 * 60 * 1000);
let quietSince = Date.now();
setInterval(() => {
  if (!session.quiet) {
    quietSince = Date.now();
    return;
  }
  if (Date.now() - quietSince >= idleMs) {
    log('idle, leaving');
    server.close();
    process.exit(0);
  }
}, Math.max(1_000, Math.min(idleMs, 60_000))).unref();
