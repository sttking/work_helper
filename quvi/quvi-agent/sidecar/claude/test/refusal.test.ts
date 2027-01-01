// incident — 2026-12-28, #12787: a command that ended in `rm -rf` of the working directory's parent was refused without a
// reason, and the model blamed another part of it. The CLI that comes with the SDK runs against a local stand-in model.

import { existsSync, mkdirSync, mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { expect, it } from 'vitest';
import { createSession, type QueryFn } from '../src/session.js';
import { claudeCli } from './support/claude-cli.js';
import { FakeClaude } from './support/fake-claude.js';
import { SESSION_ID, TestConn } from './support/scenario.js';
import { scriptedModel } from './support/scripted-model.js';

async function until(done: () => boolean, ms: number): Promise<void> {
  const deadline = Date.now() + ms;
  while (!done() && Date.now() < deadline) await new Promise((r) => setTimeout(r, 10));
  expect(done()).toBe(true);
}

function session(query: QueryFn, dir: string, cwd = dir) {
  const logs: string[] = [];
  const conn = new TestConn();
  const held = createSession({
    query,
    env: { PATH: process.env.PATH ?? '', HOME: dir, CLAUDE_CONFIG_DIR: join(dir, 'config') },
    cwd,
    newSessionId: () => SESSION_ID,
    log: (l) => logs.push(l),
  });
  const send = (o: object) => held.handle(conn, JSON.stringify(o));
  const start = async () => {
    await send({ op: 'open', id: 'o', conversationId: 'conv-1', relay: { url: 'http://127.0.0.1:1/none' } });
    await send({ op: 'say', id: 's', text: 'go' });
  };
  return { logs, conn, send, start };
}

it('a removal of the working directory’s parent does not run, alone or as one part, and is told and counted as the same', async () => {
  const dir = mkdtempSync(join(tmpdir(), 'qa-refusal-'));
  const src = join(dir, 'src');
  const repo = join(src, 'repo');
  mkdirSync(repo, { recursive: true });
  const cli = claudeCli();
  // The session starts in the directory: a `cd` first would need a shell the CLI takes, and the image's build stage has none.
  const model = await scriptedModel([
    { name: 'Bash', input: { command: `rm -rf ${src}` } },
    { name: 'Bash', input: { command: `touch ${join(repo, 'first')} && rm -rf ${src}` } },
    null,
  ]);
  // The image's build runs the tests as root, where the CLI refuses to start with approvals off unless told it is in a sandbox.
  const account = { IS_SANDBOX: '1', ANTHROPIC_API_KEY: 'sk-ant-none', ANTHROPIC_BASE_URL: model.url };
  const { logs, conn, send, start } = session(
    (p) => cli.query({ ...p, options: { ...p.options, env: { ...(p.options.env as object), ...account } } } as never) as never,
    dir,
    repo,
  );
  try {
    await start();
    await until(() => conn.lines.some((l) => l.type === 'turn.completed'), 25_000);

    expect(existsSync(src)).toBe(true);
    expect(existsSync(join(repo, 'first'))).toBe(false);
    const failed = conn.lines.map((l) => l.item as Record<string, unknown> | undefined).filter((i) => i?.state === 'failed');
    expect(failed).toHaveLength(2);
    for (const call of failed) {
      expect(call?.result).toContain(`working directory or its ancestor: ${src}`);
      expect(call?.result).toContain('the other parts did not run either');
    }
    const refused = { type: 'refused', tool: 'Bash', reason: 'removal' };
    expect(conn.lines.filter((l) => l.type === 'refused')).toEqual([refused, refused]);
    expect(logs.filter((l) => l === 'permission request for Bash refused (removal)')).toHaveLength(2);
    expect(logs.join('\n')).not.toContain(src);
  } finally {
    await send({ op: 'close', id: 'c' });
    model.close();
    await cli.gone();
    rmSync(dir, { recursive: true, force: true });
  }
}, 60_000);

it('a call refused for another reason is counted apart, and one without a reason says that the cause is not known', async () => {
  const fake = new FakeClaude();
  const { conn, start } = session(fake.query, '/work/space');
  await start();
  void fake.push({ ask: { tool: 'Write', toolUseID: 'w0', input: { file_path: '/work/b' }, why: { decisionReason: 'A rule asks', blockedPath: '/work/b' } } });
  void fake.push({ ask: { tool: 'Write', toolUseID: 'w1', input: { file_path: '/work/a' } } });
  await until(() => fake.permissions.length === 2, 3_000);

  expect(fake.permissions[0]?.message).toContain('Its reason: A rule asks\nPath: /work/b\n');
  expect(conn.lines.at(-2)).toEqual({ type: 'refused', tool: 'Write', reason: 'other' });
  expect(fake.permissions[1]).toMatchObject({ behavior: 'deny', message: expect.stringContaining('the cause is not known') });
  expect(conn.lines.at(-1)).toEqual({ type: 'refused', tool: 'Write', reason: 'unknown' });
});
