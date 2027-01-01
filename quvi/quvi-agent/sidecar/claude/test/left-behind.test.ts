// incident 2026-12-30: the processes that hold a session were ended by a signal in the middle of a turn. The real Claude CLI
// finishes the turn it is in when its input ends, so it worked on unseen beside the one that resumed the conversation, and a
// pull request was opened twice. Real processes and the real CLI, against a model that runs here.

import { spawn, type ChildProcessWithoutNullStreams } from 'node:child_process';
import { mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { scriptedModel, type Model } from './support/scripted-model.js';

const HERE = dirname(fileURLToPath(import.meta.url));

let dir: string;
let model: Model;
const started: number[] = [];

beforeEach(async () => {
  dir = mkdtempSync(join(tmpdir(), 'qa-left-'));
  // Not a shell command: the image these run in has no bash.
  const step = (n: number) => ({ name: 'Write', input: { file_path: join(dir, 'work', `step-${n}`), content: 'done' } });
  mkdirSync(join(dir, 'work'));
  // The time an answer takes is the time a test has to end a process in the middle of the turn.
  model = await scriptedModel([step(1), step(2), step(3), step(4)], () => sleep(1_000));
});

afterEach(async () => {
  for (const pid of started.splice(0)) if (runs(pid)) process.kill(pid, 'SIGKILL');
  model.close();
  await sleep(200);
  rmSync(dir, { recursive: true, force: true, maxRetries: 5 });
});

const sleep = (ms: number) => new Promise<void>((r) => setTimeout(r, ms));
const steps = () => readdirSync(join(dir, 'work')).sort();

function runs(pid: number): boolean {
  try {
    return !/\) Z /.test(readFileSync(`/proc/${pid}/stat`, 'utf8'));
  } catch {
    return false;
  }
}

function childOf(pid: number): number {
  const child = Number(readFileSync(`/proc/${pid}/task/${pid}/children`, 'utf8').trim().split(' ')[0]);
  started.push(child);
  return child;
}

async function until(cond: () => boolean): Promise<void> {
  const deadline = Date.now() + 20_000;
  while (!cond()) {
    if (Date.now() > deadline) throw new Error('did not happen');
    await sleep(20);
  }
}

function attach(): { child: ChildProcessWithoutNullStreams; out: () => string; send(o: object): void } {
  const child = spawn(process.execPath, [join(HERE, '..', 'dist', 'attach.js')], {
    env: {
      PATH: process.env.PATH ?? '',
      HOME: dir,
      CLAUDE_CONFIG_DIR: join(dir, 'config'),
      QUVI_SIDECAR_SOCKET: join(dir, 'c.sock'),
      QUVI_SIDECAR_CWD: dir,
      QUVI_SIDECAR_QUERY_MODULE: join(HERE, 'support', 'real-query.mjs'),
      QUVI_SIDECAR_TEST_MODEL: model.url,
    },
  });
  started.push(child.pid as number);
  let out = '';
  child.stdout.on('data', (c) => (out += c));
  child.stderr.on('data', (c) => (out += c));
  return { child, out: () => out, send: (o) => void child.stdin.write(JSON.stringify(o) + '\n') };
}

const open = { op: 'open', id: 'o', conversationId: 'c', relay: { url: 'http://127.0.0.1:1/none' } };

/** A turn whose first step is done and whose second is on its way. */
async function inATurn() {
  const channel = attach();
  channel.send(open);
  channel.send({ op: 'say', id: 's', text: 'go' });
  await until(() => steps().length === 1 && model.asked.length === 2);
  const daemon = childOf(channel.child.pid as number);
  return { channel, daemon, cli: childOf(daemon) };
}

it.each(['SIGTERM', 'SIGKILL'] as const)('a daemon ended by %s leaves no Claude working once the channel has ended', async (signal) => {
  const { channel, daemon, cli } = await inATurn();
  const ended = new Promise((r) => channel.child.on('close', r));
  process.kill(daemon, signal);
  await ended;
  expect(channel.out()).toContain(`its end: ${signal}`);
  expect(runs(cli)).toBe(false);
  await sleep(2_500);
  expect(steps()).toEqual(['step-1']);
  expect(model.asked.length).toBe(2);
}, 40_000);

it('a signal to the channel and the daemon at once ends the Claude too', async () => {
  const { channel, daemon, cli } = await inATurn();
  process.kill(channel.child.pid as number, 'SIGTERM');
  process.kill(daemon, 'SIGTERM');
  await until(() => !runs(daemon));
  expect(runs(cli)).toBe(false);
  await sleep(2_500);
  expect(steps()).toEqual(['step-1']);
}, 40_000);

it('a new daemon ends what one killed together with its channel left, before a session can be opened', async () => {
  const { channel, daemon, cli } = await inATurn();
  process.kill(channel.child.pid as number, 'SIGKILL');
  process.kill(daemon, 'SIGKILL');
  expect(runs(cli)).toBe(true);
  const next = attach();
  next.send(open);
  await until(() => next.out().includes('"opened"'));
  expect(runs(cli)).toBe(false);
  next.send({ op: 'close', id: 'c' });
  await until(() => next.out().includes('"closed"'));
}, 40_000);

it('a channel that alone is ended leaves the turn running', async () => {
  const { channel, cli } = await inATurn();
  const ended = new Promise((r) => channel.child.on('close', r));
  channel.child.kill('SIGTERM');
  await ended;
  await until(() => steps().length === 3);
  expect(runs(cli)).toBe(true);
}, 40_000);
