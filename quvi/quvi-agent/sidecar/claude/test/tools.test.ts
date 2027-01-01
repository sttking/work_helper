// boundary — which of its own tools the real Claude CLI gives a session, against a model that runs here.
// The CLI brings new tools switched on, so an SDK upgrade fails here until each new one is put in KEPT or in TOOLS_OFF.
// Tools the claude.ai account's server switches on do not show on a login that is not real: the last test, opt-in, sees those.

import { existsSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { TOOLS_OFF } from '../src/options.js';
import { createSession, type QueryFn } from '../src/session.js';
import { claudeCli, type ClaudeCli } from './support/claude-cli.js';
import { SESSION_ID, TestConn } from './support/scenario.js';
import { scriptedModel, type Model } from './support/scripted-model.js';

const KEPT = [
  'AskUserQuestion', 'Bash', 'Edit', 'EnterWorktree', 'ExitWorktree', 'ListAgents', 'Monitor', 'NotebookEdit', 'Read',
  'ReportFindings', 'SendMessage', 'Skill', 'Task', 'TaskStop', 'TodoWrite', 'ToolSearch', 'WebFetch', 'WebSearch',
  'Workflow', 'Write',
];

let dir: string;
let model: Model | null = null;
let cli: ClaudeCli;

beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), 'qa-tools-'));
  cli = claudeCli();
});

afterEach(async () => {
  model?.close();
  model = null;
  await cli.gone();
  rmSync(dir, { recursive: true, force: true });
});

interface Own {
  tools: string[];
  skills: string[];
  /** The plan items the turns gave. */
  plans: unknown[];
}

/** Runs one turn per text on the sidecar's own session and returns the tools and skills the CLI said it has. */
async function ownOf(account: Record<string, string>, texts: string[]): Promise<Own> {
  let own: Own = { tools: [], skills: [], plans: [] };
  const real: QueryFn = (params) => {
    // The image's build runs the tests as root, where the CLI refuses to start with approvals off unless told it is in a sandbox.
    const env = { ...(params.options.env as Record<string, string>), IS_SANDBOX: '1', ...account };
    const q = cli.query({ ...params, options: { ...params.options, env } } as never) as any;
    const messages = q[Symbol.asyncIterator].bind(q);
    q[Symbol.asyncIterator] = async function* () {
      for await (const m of { [Symbol.asyncIterator]: messages }) {
        if (m.type === 'system' && m.subtype === 'init') own = { ...own, tools: m.tools, skills: m.skills };
        yield m;
      }
    };
    return q;
  };
  const session = createSession({
    query: real,
    env: { PATH: process.env.PATH ?? '', HOME: dir, CLAUDE_CONFIG_DIR: join(dir, 'config') },
    cwd: dir,
    newSessionId: () => SESSION_ID,
  });
  const conn = new TestConn();
  const send = (o: object) => session.handle(conn, JSON.stringify(o));
  await send({ op: 'open', id: 'o', conversationId: 'conv-1', relay: { url: 'http://127.0.0.1:1/none' } });
  const ended = () => conn.lines.filter((l) => l.type === 'turn.completed');
  try {
    for (const [i, text] of texts.entries()) {
      await send({ op: 'say', id: `s${i}`, text });
      const deadline = Date.now() + 25_000;
      while (ended().length <= i && Date.now() < deadline) await new Promise((r) => setTimeout(r, 20));
      // Compared whole, so that a turn that failed says why.
      expect(ended()[i]).toEqual({ type: 'turn.completed', turnId: `t${i + 1}`, status: 'completed' });
    }
  } finally {
    await send({ op: 'close', id: 'c' });
  }
  const items = conn.lines.map((l) => l.item as { type?: string } | undefined);
  return { ...own, plans: items.filter((i) => i?.type === 'plan') };
}

function expectDecided({ tools, skills }: Own): void {
  expect(tools).toContain('Write');
  expect(tools.filter((t) => TOOLS_OFF.includes(t))).toEqual([]);
  expect(tools.filter((t) => !KEPT.includes(t))).toEqual([]);
  // Its text tells the model to call the scheduling tools that are off.
  expect(skills).toContain('code-review');
  expect(skills).not.toContain('loop');
}

describe('the own tools of a Claude session', () => {
  it.each([
    ['a key', { ANTHROPIC_API_KEY: 'sk-ant-none' }],
    ['a claude.ai login', { CLAUDE_CODE_OAUTH_TOKEN: 'sk-ant-oat01-none' }],
  ])('are the ones decided on, and a call for plan mode stops no write in that turn or the next, on %s', async (_, account) => {
    const write = (name: string) => ({ name: 'Write', input: { file_path: join(dir, name), content: 'x' } });
    model = await scriptedModel([{ name: 'EnterPlanMode', input: {} }, write('first.txt'), null, write('second.txt'), null]);
    const own = await ownOf({ ...account, ANTHROPIC_BASE_URL: model.url }, ['one', 'two']);
    expectDecided(own);
    expect(existsSync(join(dir, 'first.txt'))).toBe(true);
    expect(existsSync(join(dir, 'second.txt'))).toBe(true);
  }, 60_000);

  it('include one to keep a plan with, and what it is given is the turn\'s plan', async () => {
    const todos = [
      { content: 'Read', activeForm: 'Reading', status: 'completed' },
      { content: 'Write', activeForm: 'Writing', status: 'in_progress' },
    ];
    model = await scriptedModel([{ name: 'TodoWrite', input: { todos } }, null]);
    const { plans } = await ownOf({ ANTHROPIC_API_KEY: 'sk-ant-none', ANTHROPIC_BASE_URL: model.url }, ['one']);
    expect(plans).toEqual([
      { type: 'plan', id: 'plan', todos: [{ content: 'Read', status: 'completed' }, { content: 'Write', status: 'in_progress' }] },
    ]);
  }, 60_000);

  const configDir = process.env.QUVI_REAL_CLAUDE_CONFIG_DIR;
  it.skipIf(!configDir)('are the ones decided on, on a real login', async () => {
    expectDecided(await ownOf({ CLAUDE_CONFIG_DIR: configDir as string }, ['Reply with the single word: ok']));
  }, 60_000);
});
