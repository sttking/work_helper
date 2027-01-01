// invariant — while image attachment is closed to the turn's person, no image of the workspace reaches the model by a way of
// Claude Code's own: its file reading (images, PDFs, notebooks), a command that prints an image, a file mentioned in the words.
// The CLI that comes with the SDK runs against a local stand-in model, so a version that shows one another way fails here.
// Rule: SBX-I9

import { existsSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { NOT_SHOWN } from '../src/images.js';
import { createSession, type QueryFn } from '../src/session.js';
import { claudeCli } from './support/claude-cli.js';
import { SESSION_ID, TestConn } from './support/scenario.js';
import { scriptedModel, type Call } from './support/scripted-model.js';

const PNG = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg==';
const PDF = `%PDF-1.4
1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj
2 0 obj<</Type/Pages/Kids[3 0 R]/Count 1>>endobj
3 0 obj<</Type/Page/Parent 2 0 R/MediaBox[0 0 100 100]>>endobj
trailer<</Root 1 0 R>>
%%EOF`;
const NOTEBOOK = {
  nbformat: 4,
  nbformat_minor: 5,
  metadata: { language_info: { name: 'python' } },
  cells: [
    {
      cell_type: 'code',
      id: 'x',
      execution_count: 1,
      metadata: {},
      source: ['draw_the_chart()'],
      outputs: [{ output_type: 'display_data', metadata: {}, data: { 'image/png': PNG } }],
    },
  ],
};

// The image's build stage has no shell the CLI takes, so there a command cannot print an image.
const SHELL = ['/bin/bash', '/bin/zsh'].some((path) => existsSync(path));

let dir: string;

beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), 'qa-images-'));
  for (const name of ['scan.png', 'unnamed']) writeFileSync(join(dir, name), Buffer.from(PNG, 'base64'));
  writeFileSync(join(dir, 'scan.pdf'), PDF);
  writeFileSync(join(dir, 'chart.ipynb'), JSON.stringify(NOTEBOOK));
  writeFileSync(join(dir, 'notes.txt'), 'plain words');
});

afterEach(() => rmSync(dir, { recursive: true, force: true }));

/** The images and documents in what the model was sent, by media type. */
function shown(body: string): string[] {
  const found: string[] = [];
  JSON.stringify(JSON.parse(body).messages, (_key, v) => {
    if (v?.type === 'image' || v?.type === 'document') found.push(v.source?.media_type);
    return v;
  });
  return found;
}

/** One turn of these words and calls: every request the model got. */
async function turn(toolsOff: string[], text: string, calls: Call[]): Promise<string[]> {
  const cli = claudeCli();
  const model = await scriptedModel([...calls, null]);
  // The image's build runs the tests as root, where the CLI refuses to start with approvals off unless told it is in a sandbox.
  const account = { IS_SANDBOX: '1', ANTHROPIC_API_KEY: 'sk-ant-none', ANTHROPIC_BASE_URL: model.url };
  const query = ((p) =>
    cli.query({ ...p, options: { ...p.options, env: { ...(p.options.env as object), ...account } } } as never) as never) as QueryFn;
  const conn = new TestConn();
  const held = createSession({
    query,
    env: { PATH: process.env.PATH ?? '', HOME: dir, CLAUDE_CONFIG_DIR: join(dir, 'config') },
    cwd: dir,
    newSessionId: () => SESSION_ID,
  });
  const send = (o: object) => held.handle(conn, JSON.stringify(o));
  try {
    await send({ op: 'open', id: 'o', conversationId: 'conv-1', relay: { url: 'http://127.0.0.1:1/none' } });
    await send({ op: 'refreshTurnCredentials', id: 'r', token: 'qrt1.turn', toolsOff });
    await send({ op: 'say', id: 's', text });
    const deadline = Date.now() + 40_000;
    while (!conn.lines.some((l) => l.type === 'turn.completed') && Date.now() < deadline) await new Promise((r) => setTimeout(r, 20));
    expect(conn.lines.find((l) => l.type === 'turn.completed')).toMatchObject({ status: 'completed' });
    // The person's own words stand in the conversation as they were said.
    expect(conn.lines.find((l) => (l.item as { type?: string })?.type === 'userMessage')).toMatchObject({ item: { text } });
    return model.asked;
  } finally {
    await send({ op: 'close', id: 'c' });
    model.close();
    await cli.gone();
  }
}

const read = (name: string, more: object = {}): Call => ({ name: 'Read', input: { file_path: join(dir, name), ...more } });
const everyWay = (): Call[] => [
  read('scan.png'),
  read('unnamed'),
  read('scan.pdf'),
  read('chart.ipynb'),
  ...(SHELL ? [{ name: 'Bash', input: { command: `printf 'data:image/png;base64,'; base64 -w0 ${join(dir, 'scan.png')}` } }] : []),
];
const MENTIONS = 'look at @scan.png and\n@"unnamed"';

it('shows an image by every one of these ways while images are open', async () => {
  const asked = await turn([], MENTIONS, everyWay());

  expect(shown(asked[0])).toEqual(['image/png', 'image/png']);
  const all = shown(asked.at(-1)!);
  expect(all.filter((type) => type === 'image/png')).toHaveLength(2 + 3 + (SHELL ? 1 : 0));
  expect(all).toContain('application/pdf');
}, 60_000);

it('shows none of them while images are closed, says why, and still reads what is text', async () => {
  const asked = await turn(['view'], MENTIONS, [...everyWay(), read('scan.pdf', { pages: '1' }), read('notes.txt')]);

  const last = asked.at(-1)!;
  expect(asked).toHaveLength(SHELL ? 8 : 7);
  expect(asked.flatMap(shown)).toEqual([]);
  expect(last).not.toContain(PNG.slice(0, 40));
  expect(last).toContain(NOT_SHOWN.slice(0, 60));
  expect(last).toContain('draw_the_chart()');
  expect(last).toContain('plain words');
}, 60_000);
