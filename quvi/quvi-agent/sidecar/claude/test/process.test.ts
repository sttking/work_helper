// invariant — the session lives in a process of its own and the agent's side is a bridge on standard input and output: the
// bridge can die with its agent and a new one attaches to the session where it was left. Real processes, real socket (a file).

import { spawn, type ChildProcessWithoutNullStreams } from 'node:child_process';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { CLI_SWITCHES } from '../src/options.js';

const HERE = dirname(fileURLToPath(import.meta.url));
const ATTACH = join(HERE, '..', 'dist', 'attach.js');
const FAKE_QUERY = join(HERE, 'support', 'fake-query.mjs');
const RELAY = 'http://127.0.0.1:8020/mcp-relay';

let dir: string;
let socket: string;
const bridges: Bridge[] = [];

class Bridge {
  readonly child: ChildProcessWithoutNullStreams;
  readonly lines: any[] = [];
  readonly stderr: string[] = [];
  private buf = '';

  constructor(env: Record<string, string> = {}) {
    this.child = spawn(process.execPath, [ATTACH], {
      env: {
        PATH: process.env.PATH ?? '',
        QUVI_SIDECAR_SOCKET: socket,
        QUVI_SIDECAR_QUERY_MODULE: FAKE_QUERY,
        ...env,
      },
    });
    this.child.stdout.setEncoding('utf8');
    this.child.stdout.on('data', (chunk: string) => {
      this.buf += chunk;
      for (let nl = this.buf.indexOf('\n'); nl >= 0; nl = this.buf.indexOf('\n')) {
        this.lines.push(JSON.parse(this.buf.slice(0, nl)));
        this.buf = this.buf.slice(nl + 1);
      }
    });
    this.child.stderr.on('data', (c) => this.stderr.push(String(c)));
    bridges.push(this);
  }

  send(obj: object): void {
    this.child.stdin.write(JSON.stringify(obj) + '\n');
  }

  async until(cond: (lines: any[]) => boolean, ms = 15_000): Promise<void> {
    const deadline = Date.now() + ms;
    while (!cond(this.lines)) {
      if (Date.now() > deadline) throw new Error('did not happen; got ' + JSON.stringify(this.lines));
      await new Promise((r) => setTimeout(r, 20));
    }
  }

  kill(): void {
    this.child.kill('SIGKILL');
  }
}

const open = (id: string, extra: object = {}) => ({ op: 'open', id, conversationId: 'conv-1', relay: { url: RELAY }, ...extra });

beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), 'qa-sidecar-'));
  socket = join(dir, 'c.sock');
});

afterEach(async () => {
  for (const b of bridges.splice(0)) b.kill();
  // The daemon is detached, so it is ended the way the agent ends it: with the session's close.
  if (existsSync(socket)) {
    const last = new Bridge();
    last.send(open('x'));
    last.send({ op: 'close', id: 'y' });
    await last.until((l) => l.some((x) => x.type === 'closed')).catch(() => undefined);
    last.kill();
  }
  rmSync(dir, { recursive: true, force: true });
});

describe('the sidecar as processes', () => {
  it('answers on standard output what it is asked on standard input', async () => {
    const b = new Bridge({ FAKE_STEP_MS: '5' });
    b.send(open('r1'));
    b.send({ op: 'say', id: 'r2', text: 'hello' });
    await b.until((l) => l.some((x) => x.type === 'turn.completed'));
    expect(b.lines.map((l) => l.type)).toEqual([
      'opened',
      'said',
      'turn.started',
      'item.completed',
      'item.started',
      'item.delta',
      'item.delta',
      'item.delta',
      'item.completed',
      'usage',
      'turn.completed',
    ]);
    b.send({ op: 'close', id: 'r3' });
    await b.until((l) => l.some((x) => x.type === 'closed'));
  });

  it('keeps the session when its agent dies mid-turn, and a new agent finds it where it was', async () => {
    const first = new Bridge({ FAKE_STEP_MS: '300' });
    first.send(open('r1'));
    first.send({ op: 'say', id: 'r2', text: 'write it' });
    await first.until((l) => l.some((x) => x.type === 'item.delta'));
    const sessionId = first.lines.find((l) => l.type === 'opened').orchestratorSessionId;
    const before = first.lines.filter((l) => l.type === 'item.delta').length;
    first.kill(); // the agent's process is gone; so is its bridge

    await new Promise((r) => setTimeout(r, 1200)); // the turn goes on with nobody attached

    const second = new Bridge();
    second.send(open('r1', { orchestratorSessionId: sessionId }));
    await second.until((l) => l.some((x) => x.type === 'turn.completed'));
    expect(second.lines[0]).toMatchObject({ type: 'opened', orchestratorSessionId: sessionId, attached: true });
    const deltas = [...first.lines, ...second.lines].filter((l) => l.type === 'item.delta').map((l) => l.text).join('');
    expect(deltas).toBe('one two three');
    expect(before).toBeLessThan(3);
    second.send({ op: 'status', id: 'r3' });
    await second.until((l) => l.some((x) => x.type === 'status'));
    expect(second.lines.find((l) => l.type === 'status')).toMatchObject({ state: 'idle', orchestratorSessionId: sessionId });
  });

  it('gives the next agent all that the one killed mid-turn had not confirmed, each event once', async () => {
    const first = new Bridge({ FAKE_STEP_MS: '200' });
    first.send(open('r1', { numbered: true, ownerEpoch: 1 }));
    first.send({ op: 'say', id: 'r2', text: 'write it' });
    await first.until((l) => l.filter((x) => x.type === 'item.delta').length === 2);
    const { life, orchestratorSessionId } = first.lines.find((l) => l.type === 'opened');
    // It wrote all but the last event down, and was killed before it could.
    const told = first.lines.filter((l) => l.seq != null);
    const written = told.slice(0, -1);
    const afterSeq = written[written.length - 1].seq;
    first.send({ op: 'ack', id: 'r3', seq: afterSeq });
    await first.until((l) => l.some((x) => x.type === 'acked'));
    first.kill();
    await new Promise((r) => setTimeout(r, 300));

    const second = new Bridge();
    second.send(open('r1', { orchestratorSessionId, numbered: true, ownerEpoch: 2, life, afterSeq }));
    await second.until((l) => l.some((x) => x.type === 'turn.completed'));
    const all = [...written, ...second.lines.filter((l) => l.seq != null)];
    expect(all.map((l) => l.seq)).toEqual(all.map((_, i) => i + 1));
    expect(all.filter((l) => l.type === 'item.delta').map((l) => l.text).join('')).toBe('one two three');
    expect(second.lines.some((l) => l.type === 'gap')).toBe(false);
  });

  // incident 2026-12-28: a session's channel ended in the middle of a turn and nothing said why.
  it.each(['SIGKILL', 'SIGTERM'] as const)('says how its daemon ended when it was ended by %s, and nothing of the conversation', async (signal) => {
    const b = new Bridge({ FAKE_STEP_MS: '300' });
    const left = new Promise<number | null>((r) => b.child.on('close', (code) => r(code)));
    b.send(open('r1'));
    b.send({ op: 'say', id: 'r2', text: 'SAID-BY-THE-PERSON' });
    await b.until((l) => l.some((x) => x.type === 'item.delta'));
    process.kill(daemonOf(b), signal);

    expect(await left).toBe(0);
    expect(b.stderr.join('')).toMatch(
      new RegExp(`^\\[session-channel\\] the session daemon closed the connection; its end: ${signal}; out-of-memory kills meanwhile: (\\d+|unknown)\\n$`),
    );

    // The next channel starts a daemon of its own on the same socket.
    const next = new Bridge();
    next.send(open('r1', { orchestratorSessionId: 'a-record' }));
    await next.until((l) => l.some((x) => x.type === 'opened'));
    expect(next.lines[0]).toMatchObject({ attached: false, orchestratorSessionId: 'a-record' });
  });

  it('is told when the channel itself is ended by a signal, and the session goes on', async () => {
    const b = new Bridge();
    const left = new Promise((r) => b.child.on('close', r));
    b.send(open('r1'));
    await b.until((l) => l.some((x) => x.type === 'opened'));
    b.child.kill('SIGTERM');
    await left;
    expect(b.stderr.join('')).toBe('[session-channel] the channel got SIGTERM\n');
    const next = new Bridge();
    next.send(open('r1', { orchestratorSessionId: b.lines[0].orchestratorSessionId }));
    await next.until((l) => l.some((x) => x.type === 'opened'));
    expect(next.lines[0]).toMatchObject({ attached: true });
  });

  it('says beside its socket that background work runs, for as long as it does', async () => {
    const note = join(dir, 'c.work');
    const b = new Bridge({ FAKE_STEP_MS: '5' });
    const turns = (n: number) => b.until((l) => l.filter((x) => x.type === 'turn.completed').length === n);
    b.send(open('r1'));
    b.send({ op: 'say', id: 'r2', text: 'work' });
    await turns(1);
    expect(readFileSync(`/proc/${readFileSync(note, 'utf8').trim()}/cmdline`, 'utf8').split('\0')[1]).toMatch(/\/daemon\.js$/);
    b.send({ op: 'say', id: 'r3', text: 'work done' });
    await turns(2);
    expect(existsSync(note)).toBe(false);
  });

  it('is left by its daemon when the session is closed', async () => {
    const b = new Bridge();
    b.send(open('r1'));
    b.send({ op: 'close', id: 'r2' });
    await b.until((l) => l.some((x) => x.type === 'closed'));
    for (let i = 0; i < 50 && existsSync(socket); i++) await new Promise((r) => setTimeout(r, 100));
    expect(existsSync(socket)).toBe(false);
  });

  it('puts neither a key nor the turn token in the CLI environment, the arguments or the log, whatever it was started with', async () => {
    const b = new Bridge({
      FAKE_STEP_MS: '5',
      ANTHROPIC_API_KEY: 'sk-ant-LEAK',
      OPENAI_API_KEY: 'sk-openai-LEAK',
      QUVI_TOKEN: 'human-LEAK',
      CLAUDE_CONFIG_DIR: join(dir, 'claude-config'),
    });
    b.send(open('r1'));
    b.send({ op: 'refreshTurnCredentials', id: 'r2', token: 'qrt1.TURN-SECRET' });
    b.send({ op: 'say', id: 'r3', text: 'hello' });
    await b.until((l) => l.some((x) => x.type === 'turn.completed'));

    const seen = JSON.parse(readFileSync(`${socket}.options.json`, 'utf8'));
    expect(Object.keys(seen.env).sort()).toEqual([...Object.keys(CLI_SWITCHES), 'CLAUDE_CONFIG_DIR', 'PATH'].sort());
    // The turn token reaches Claude as the relay's header on the live session, nowhere else.
    expect(JSON.stringify(seen)).not.toContain('TURN-SECRET');
    const relay = JSON.parse(readFileSync(`${socket}.mcp.json`, 'utf8'));
    expect(relay.relay.headers.Authorization).toBe('Bearer qrt1.TURN-SECRET');

    const log = readFileSync(join(dir, 'c.log'), 'utf8');
    const everything = [log, b.stderr.join(''), JSON.stringify(b.lines)].join('\n');
    for (const secret of ['sk-ant-LEAK', 'sk-openai-LEAK', 'human-LEAK', 'TURN-SECRET']) expect(everything).not.toContain(secret);
    const pids = spawnedArgs();
    for (const secret of ['sk-ant-LEAK', 'human-LEAK', 'TURN-SECRET']) expect(pids).not.toContain(secret);
  });

  // incident 2026-12-24 (#12352): the environment is filtered twice on its way to the CLI — once for the daemon, once for the CLI — and
  // the list that names the shell's variables did not survive the first, so `ssh`, the mirror and the profile's variables were gone.
  it('carries what the container and its image give the shell all the way to the CLI', async () => {
    const b = new Bridge({
      FAKE_STEP_MS: '5',
      QUVI_SHELL_ENV: 'QUVI_REMOTE_URL,QUVI_REMOTE_TOKEN,GOPROXY',
      QUVI_REMOTE_URL: 'http://door:8032',
      QUVI_REMOTE_TOKEN: 'conversation',
      GOPROXY: 'http://mirror/go',
      QUVI_IMAGE_SHELL_ENV: 'TOOL_HOST,TOOL_TOKEN',
      TOOL_HOST: 'tools.example',
      TOOL_TOKEN: 'any',
      UNLISTED: 'no',
    });
    b.send(open('r1'));
    b.send({ op: 'say', id: 'r2', text: 'hello' });
    await b.until((l) => l.some((x) => x.type === 'turn.completed'));

    const { PATH, ...given } = JSON.parse(readFileSync(`${socket}.options.json`, 'utf8')).env;
    expect(given).toEqual({
      ...CLI_SWITCHES,
      QUVI_REMOTE_URL: 'http://door:8032',
      QUVI_REMOTE_TOKEN: 'conversation',
      GOPROXY: 'http://mirror/go',
      TOOL_HOST: 'tools.example',
      TOOL_TOKEN: 'any',
    });
  });
});

/** The daemon a bridge started: its only child. */
function daemonOf(b: Bridge): number {
  return Number(readFileSync(`/proc/${b.child.pid}/task/${b.child.pid}/children`, 'utf8').trim().split(' ')[0]);
}

/** The command lines of the processes this test started — what `ps` would show. */
function spawnedArgs(): string {
  return bridges.map((b) => (b.child.spawnargs ?? []).join(' ')).join('\n');
}
