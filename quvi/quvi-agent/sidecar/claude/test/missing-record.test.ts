// incident — 2026-12-29: a conversation was handed the id of a record Claude Code had never written, and every turn of it failed
// with "No conversation found with session ID". The session now opens a new record and says so to the agent, which then gives it
// the conversation so far. The CLI that comes with the SDK runs against a local stand-in model, so no login is needed.
// Rule: AGH-A8, AGH-I39

import { mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { hasRecord } from '../src/record.js';
import { createSession, type QueryFn } from '../src/session.js';
import { claudeCli, type ClaudeCli } from './support/claude-cli.js';
import { SESSION_ID, TestConn } from './support/scenario.js';
import { scriptedModel, type Model } from './support/scripted-model.js';

let dir: string;
let cli: ClaudeCli;
let model: Model;

beforeEach(async () => {
  dir = mkdtempSync(join(tmpdir(), 'qa-record-'));
  cli = claudeCli();
  model = await scriptedModel([]);
});

afterEach(async () => {
  model.close();
  await cli.gone();
  rmSync(dir, { recursive: true, force: true });
});

/** A sidecar of its own, as after its container was replaced: opens on `record`, runs one turn and closes. */
async function oneTurn(record: string | undefined, text: string, has = hasRecord): Promise<{ opened: any; ended: any }> {
  const env = { PATH: process.env.PATH, HOME: dir, CLAUDE_CONFIG_DIR: dir };
  const onStandIn = { IS_SANDBOX: '1', ANTHROPIC_BASE_URL: model.url, ANTHROPIC_API_KEY: 'stand-in', CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1' };
  const query = (({ prompt, options }: any) =>
    cli.query({ prompt, options: { ...options, env: { ...options.env, ...onStandIn } } })) as unknown as QueryFn;
  const session = createSession({ query, env, cwd: dir, newSessionId: () => SESSION_ID, hasRecord: (id) => has(env, id) });
  const conn = new TestConn();
  const send = (o: object) => session.handle(conn, JSON.stringify(o));
  const line = (type: string) => conn.lines.find((l) => l.type === type) as any;
  await send({ op: 'open', id: 'o', conversationId: 'c', relay: { url: 'http://127.0.0.1:1/none' }, model: 'claude-sonnet-5-5', orchestratorSessionId: record });
  await send({ op: 'say', id: 's', text });
  const deadline = Date.now() + 30_000;
  while (line('turn.completed') == null && Date.now() < deadline) await new Promise((r) => setTimeout(r, 50));
  await send({ op: 'close', id: 'x' });
  await cli.gone();
  return { opened: line('opened'), ended: line('turn.completed') };
}

it('answers on a new record when the one it was named is not there, and says that it is missing', async () => {
  const { opened, ended } = await oneTurn(SESSION_ID, 'hello');

  expect(ended).toMatchObject({ status: 'completed' });
  expect(opened).toMatchObject({ orchestratorSessionId: SESSION_ID, recordMissing: true });
}, 60_000);

/** Two turns on one record, then the record as `change` leaves it, then a turn in a new container. */
async function thirdTurnAfter(change: (lines: string[], second: number) => string[]): Promise<{ opened: any; ended: any }> {
  await oneTurn(undefined, 'the code word is heron');
  await oneTurn(SESSION_ID, 'what is it?');
  const projects = join(dir, 'projects');
  const file = join(projects, readdirSync(projects)[0], `${SESSION_ID}.jsonl`);
  const lines = readFileSync(file, 'utf8').split('\n');
  const second = lines.findIndex((l) => l.includes('"type":"user"') && l.includes('what is it?'));
  expect(second).toBeGreaterThan(0);
  writeFileSync(file, change(lines, second).join('\n'));
  // A record found whole is not read again by the same process: the module is loaded anew, as in a new container.
  vi.resetModules();
  return oneTurn(SESSION_ID, 'and now?', (await import('../src/record.js')).hasRecord);
}

// invariant — a record whose beginning is gone is not gone on with as if it were whole.
it('answers on a new record when the one it was named is cut, and says so', async () => {
  const { opened, ended } = await thirdTurnAfter((lines, second) => lines.slice(second));

  expect(ended).toMatchObject({ status: 'completed' });
  expect(opened).toMatchObject({ orchestratorSessionId: SESSION_ID, recordMissing: true });
  expect(model.asked.at(-1)).not.toContain('what is it?');
}, 90_000);

// invariant — a whole record is never taken for a cut one: Claude leaves such a gap itself and still knows what came before it.
it('goes on with a record in which a later message names a parent that is not there', async () => {
  const { opened, ended } = await thirdTurnAfter((lines, second) => lines.map((l, i) =>
    i === second ? JSON.stringify({ ...JSON.parse(l), parentUuid: '00000000-0000-4000-8000-000000000000' }) : l));

  expect(ended).toMatchObject({ status: 'completed' });
  expect(opened).not.toHaveProperty('recordMissing');
  expect(model.asked.at(-1)).toContain('the code word is heron');
}, 90_000);

it('goes on with the record when it is there', async () => {
  const first = await oneTurn(undefined, 'the code word is heron');
  expect(first.opened).not.toHaveProperty('recordMissing');

  const { opened, ended } = await oneTurn(SESSION_ID, 'what is it?');

  expect(ended).toMatchObject({ status: 'completed' });
  expect(opened).not.toHaveProperty('recordMissing');
  expect(model.asked.at(-1)).toContain('the code word is heron');
}, 60_000);
