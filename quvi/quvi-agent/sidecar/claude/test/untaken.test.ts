// boundary — when the real Claude CLI says it took words that were sent into a running turn, against a model that runs here.
// The place those words have in the conversation rests on that, and an SDK upgrade could change it without a word.

import { existsSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { createSession, type QueryFn } from '../src/session.js';
import type { JsonObject } from '../src/wire.js';
import { claudeCli, type ClaudeCli } from './support/claude-cli.js';
import { SESSION_ID, TestConn } from './support/scenario.js';
import { scriptedModel, type Call, type Model } from './support/scripted-model.js';

let dir: string;
let model: Model | null = null;
let cli: ClaudeCli;

beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), 'qa-untaken-'));
  cli = claudeCli();
});

afterEach(async () => {
  model?.close();
  model = null;
  await cli.gone();
  rmSync(dir, { recursive: true, force: true });
});

/** The conversation as the wire tells it: turns, words, calls and their ends. */
function told(lines: JsonObject[]): string[] {
  return lines.flatMap((l) => {
    const item = l.item as Record<string, unknown> | undefined;
    if (l.type === 'turn.started' || l.type === 'turn.completed') return [`${l.type} ${l.turnId}`];
    if (l.type === 'item.completed' && item?.type === 'userMessage') return [`said ${item.text}`];
    if (item?.type === 'toolCall') return [`${l.type === 'item.started' ? 'call' : 'result'} ${item.name}`];
    return [];
  });
}

type Ask = (text: string) => Promise<unknown>;

/** Counts the messages the CLI says it has put in its queue. */
function queueOf(q: AsyncIterable<unknown>) {
  let queued = 0;
  const messages = q[Symbol.asyncIterator]();
  q[Symbol.asyncIterator] = async function* () {
    for (let m = await messages.next(); !m.done; m = await messages.next()) {
      const said = m.value as { type?: string; state?: string };
      if (said.type === 'command_lifecycle' && said.state === 'queued') queued += 1;
      yield m.value;
    }
  };
  return async (count: number) => {
    const deadline = Date.now() + 20_000;
    while (queued < count) {
      if (Date.now() > deadline) throw new Error(`the CLI queued ${queued} of ${count} messages`);
      await new Promise((wake) => setTimeout(wake, 5));
    }
  };
}

/** One conversation: `during` runs while the model holds its nth answer, `duringCall` while the CLI holds its nth tool call. */
async function converse(calls: Call[], turns: number, during: (n: number, say: Ask, withdraw: Ask) => Promise<unknown>,
  duringCall?: (n: number, withdraw: Ask, queued: (count: number) => Promise<void>) => Promise<unknown>,
  running?: (request: (op: string) => Promise<JsonObject>, say: Ask, lines: JsonObject[]) => Promise<unknown>) {
  const conn = new TestConn();
  const withdraw = async (text: string) => {
    const id = `w-${conn.lines.length}`;
    await session.handle(conn, JSON.stringify({ op: 'withdraw', id, text }));
    for (;;) {
      const reply = conn.lines.find((l) => l.id === id);
      if (reply) return reply.withdrawn;
      await new Promise((r) => setTimeout(r, 5));
    }
  };
  const say = (text: string) => session.handle(conn, JSON.stringify({ op: 'say', id: text, text }));
  const request = async (op: string) => {
    const id = `${op}-${conn.lines.length}`;
    await session.handle(conn, JSON.stringify({ op, id }));
    for (;;) {
      const reply = conn.lines.find((l) => l.id === id);
      if (reply) return reply;
      await new Promise((r) => setTimeout(r, 5));
    }
  };
  model = await scriptedModel(calls, async (n) => void (await during(n, say, withdraw)));
  const account = { ANTHROPIC_API_KEY: 'sk-ant-none', ANTHROPIC_BASE_URL: model.url, IS_SANDBOX: '1' };
  let held = 0;
  let queued: (count: number) => Promise<void> = async () => undefined;
  const hold = async () => {
    await duringCall?.(++held, withdraw, queued);
    return {};
  };
  const hooks = duringCall ? { hooks: { PreToolUse: [{ hooks: [hold] }] } } : {};
  const real: QueryFn = (params) => {
    const q = cli.query({ ...params, options: { ...params.options, ...hooks, env: { ...(params.options.env as object), ...account } } } as never);
    queued = queueOf(q);
    return q as never;
  };
  const session = createSession({
    query: real,
    env: { PATH: process.env.PATH ?? '', HOME: dir, CLAUDE_CONFIG_DIR: join(dir, 'config') },
    cwd: dir,
    newSessionId: () => SESSION_ID,
  });
  await session.handle(conn, JSON.stringify({ op: 'open', id: 'o', conversationId: 'conv-1', relay: { url: 'http://127.0.0.1:1/none' } }));
  try {
    await say('first');
    await running?.(request, say, conn.lines);
    const deadline = Date.now() + 25_000;
    while (conn.lines.filter((l) => l.type === 'turn.completed').length < turns && Date.now() < deadline) {
      await new Promise((r) => setTimeout(r, 20));
    }
    return { told: told(conn.lines), left: conn.lines.filter((l) => l.type === 'untaken').at(-1)?.texts };
  } finally {
    await session.handle(conn, JSON.stringify({ op: 'close', id: 'c' }));
  }
}

const bash = (command: string): Call => ({ name: 'Bash', input: { command, description: 'x' } });

it('stands right before the first request the model saw it in, each of several in the order sent', async () => {
  const words = ['added-words', 'more-words'];
  const conversation = await converse([bash('echo one'), bash('echo two'), null], 1, async (n, say) => {
    if (n !== 1) return;
    for (const text of words) await say(text);
  }, async (n, _withdraw, queued) => {
    // Sent is not yet read: until the CLI has them in its queue, both calls can end and the words open a turn of their own.
    if (n === 1) await queued(words.length);
  });
  const { told } = conversation;
  expect(told.filter((l) => l !== 'said added-words' && l !== 'said more-words')).toEqual([
    'turn.started t1', 'said first', 'call Bash', 'result Bash', 'call Bash', 'result Bash', 'turn.completed t1',
  ]);
  expect(told.filter((l) => words.includes(l.slice('said '.length)))).toEqual(['said added-words', 'said more-words']);
  // How soon the CLI reads the words is its own; the request that first carries them says after how many calls that was.
  for (const text of words) {
    const at = told.indexOf(`said ${text}`);
    const seen = model!.asked.findIndex((body) => body.includes(text));
    expect(seen).toBeGreaterThan(0);
    expect(told.slice(0, at).filter((l) => l === 'result Bash')).toHaveLength(seen);
    expect(told.slice(0, at).filter((l) => l === 'call Bash')).toHaveLength(seen);
  }
  expect(conversation.left).toEqual([]);
}, 60_000);

it('opens the next turn with what came as the last answer was being written', async () => {
  const conversation = await converse([null, null], 2, async (n, say) => (n === 1 ? say('added-words') : undefined));
  expect(conversation.told).toEqual([
    'turn.started t1', 'said first', 'turn.completed t1', 'turn.started t2', 'said added-words', 'turn.completed t2',
  ]);
  expect(conversation.left).toEqual([]);
}, 60_000);

// incident — 2026-12-26: asked to cancel words it had read but not queued yet, the CLI answered that it cancelled nothing and then
// dropped them, so words their person was told were sent reached nobody.
it('words withdrawn at once, or while a tool runs, never reach the model, and words it has taken are not withdrawn', async () => {
  const answers: unknown[] = [];
  const conversation = await converse([bash('echo one'), bash('echo two'), null], 1, async (n, say, withdraw) => {
    if (n === 1) {
      await say('at-once');
      answers.push(await withdraw('at-once'));
      await say('kept-words');
      await say('during-the-tool');
    }
    if (n === 3) answers.push(await withdraw('kept-words'));
  }, async (n, withdraw) => {
    // The call is held, not slept through: where the tests run in CI there is no shell, and a command fails at once.
    if (n === 1) answers.push(await withdraw('during-the-tool'));
  });
  expect(answers).toEqual([true, true, false]);
  expect(conversation.told.filter((l) => l.startsWith('said'))).toEqual(['said first', 'said kept-words']);
  expect(model!.asked.some((body) => body.includes('at-once') || body.includes('during-the-tool'))).toBe(false);
  expect(model!.asked.at(-1)).toContain('kept-words');
  expect(conversation.left).toEqual([]);
}, 60_000);

it('words withdrawn as the last answer is being written open no turn', async () => {
  const answers: unknown[] = [];
  const conversation = await converse([null, null], 1, async (n, say, withdraw) => {
    if (n !== 1) return;
    await say('added-words');
    answers.push(await withdraw('added-words'));
  });
  await new Promise((r) => setTimeout(r, 500));
  expect(answers).toEqual([true]);
  expect(conversation.told).toEqual(['turn.started t1', 'said first', 'turn.completed t1']);
  expect(model!.asked).toHaveLength(1);
}, 60_000);

const until = async (ready: () => boolean) => {
  const deadline = Date.now() + 20_000;
  while (!ready()) {
    if (Date.now() > deadline) throw new Error('it did not come to that');
    await new Promise((r) => setTimeout(r, 5));
  }
};

it('stopped while it writes, the words that waited open one turn together, in the order sent', async () => {
  let stop!: () => Promise<unknown>;
  const conversation = await converse([null, null], 2, async (n, say) => {
    if (n !== 1) return;
    await say('added-words');
    await say('more-words');
    await stop();
  }, undefined, async (request) => void (stop = () => request('interrupt')));
  expect(conversation.told).toEqual([
    'turn.started t1', 'said first', 'turn.completed t1', 'turn.started t2', 'said added-words', 'said more-words', 'turn.completed t2',
  ]);
  expect(model!.asked).toHaveLength(2);
  expect(conversation.left).toEqual([]);
}, 60_000);

// Where the tests run in CI there is no shell and the command fails at once; the sub-agent's test below runs there.
it.skipIf(!existsSync('/bin/bash'))('a shell command goes on in the background, and the turn that waited for it takes the words', async () => {
  const conversation = await converse([bash('sleep 30'), null], 1, async () => undefined, undefined, async (request, say, lines) => {
    await until(() => lines.some((l) => l.type === 'item.started' && (l.item as JsonObject).type === 'toolCall'));
    await say('added-words');
    expect((await request('yield')).yielded).toBe(true);
  });
  expect(conversation.told).toEqual([
    'turn.started t1', 'said first', 'call Bash', 'result Bash', 'said added-words', 'turn.completed t1',
  ]);
  expect(model!.asked.at(-1)).toContain('added-words');
}, 60_000);

it('a sub-agent goes on in the background, and the turn that waited for it takes the words', async () => {
  let release!: () => void;
  const held = new Promise<void>((r) => (release = r));
  const agent: Call = { name: 'Agent', input: { description: 'x', prompt: 'look-around', subagent_type: 'general-purpose', run_in_background: false } };
  let working = false;
  const conversation = await converse([agent, null, null], 1, async (n) => {
    // The second request is the sub-agent's own: held, so that it still works when it is moved.
    if (n !== 2) return;
    working = true;
    await held;
  }, undefined, async (request, say) => {
    await until(() => working);
    await say('added-words');
    expect((await request('yield')).yielded).toBe(true);
  }).finally(() => release());
  expect(conversation.told).toEqual([
    'turn.started t1', 'said first', 'call Agent', 'result Agent', 'said added-words', 'turn.completed t1',
  ]);
  expect(model!.asked.at(-1)).toContain('added-words');
}, 60_000);
