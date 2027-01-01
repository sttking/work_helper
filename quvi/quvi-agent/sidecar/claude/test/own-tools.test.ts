// boundary — the names in OWN_TOOLS are names the pinned Claude Code really offers a model, and a name turned off is offered no
// more. The CLI that comes with the SDK runs against a local stand-in model, so no login is needed; a version that renames one
// of these tools fails here.
// Rule: PCF-I14

import { mkdtempSync, rmSync } from 'node:fs';
import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { afterEach, beforeEach, expect, it } from 'vitest';
import { OWN_TOOLS, sessionOptions } from '../src/options.js';
import { claudeCli, type ClaudeCli } from './support/claude-cli.js';
import { SESSION_ID } from './support/scenario.js';

let dir: string;
let model: Server;
let cli: ClaudeCli;
let offered: string[][];

/** The tools whose schema waits for ToolSearch: the request names them in its text, one on a line. */
function deferred(body: { system?: unknown; messages?: unknown }): string[] {
  const texts: string[] = [];
  JSON.stringify([body.system, body.messages], (_key, v) => {
    if (typeof v === 'string') texts.push(v);
    return v;
  });
  return texts.flatMap((t) => t.split('\n')).filter((line) => /^[A-Z][A-Za-z]+$/.test(line));
}

beforeEach(async () => {
  dir = mkdtempSync(join(tmpdir(), 'qa-own-tools-'));
  cli = claudeCli();
  offered = [];
  model = createServer((req, res) => {
    let raw = '';
    req.on('data', (c) => (raw += c));
    req.on('end', () => {
      if (!req.url?.startsWith('/v1/messages') || req.url.includes('count_tokens')) {
        res.writeHead(404).end();
        return;
      }
      const body = JSON.parse(raw);
      if (body.tools?.length) offered.push([...body.tools.map((t: { name: string }) => t.name), ...deferred(body)]);
      const events = [
        { type: 'message_start', message: { id: 'm1', type: 'message', role: 'assistant', model: body.model, content: [], stop_reason: null, stop_sequence: null, usage: { input_tokens: 1, output_tokens: 1 } } },
        { type: 'content_block_start', index: 0, content_block: { type: 'text', text: '' } },
        { type: 'content_block_delta', index: 0, delta: { type: 'text_delta', text: 'ok' } },
        { type: 'content_block_stop', index: 0 },
        { type: 'message_delta', delta: { stop_reason: 'end_turn', stop_sequence: null }, usage: { output_tokens: 1 } },
        { type: 'message_stop' },
      ];
      res.writeHead(200, { 'content-type': 'text/event-stream' });
      res.end(events.map((e) => `event: ${e.type}\ndata: ${JSON.stringify(e)}\n\n`).join(''));
    });
  });
  await new Promise<void>((r) => model.listen(0, '127.0.0.1', r));
});

afterEach(async () => {
  model.close();
  await cli.gone();
  rmSync(dir, { recursive: true, force: true });
});

/** One turn: the names the request gave the model, and the tools the session itself says it has. */
async function turn(toolsOff: string[], sessionId: string, resume: boolean): Promise<{ named: string[]; has: string[] }> {
  offered = [];
  let has: string[] = [];
  const options = sessionOptions(
    { conversationId: 'c', sessionId, relayUrl: 'http://127.0.0.1:1/none', model: 'claude-sonnet-5-5', cwd: dir, toolsOff },
    resume,
    { PATH: process.env.PATH, HOME: dir, CLAUDE_CONFIG_DIR: dir },
    { canUseTool: undefined, onElicitation: undefined },
  );
  // The image's build runs the tests as root, where the CLI refuses to start with approvals off unless told it is in a sandbox.
  const env = {
    ...(options.env as Record<string, string>),
    IS_SANDBOX: '1',
    ANTHROPIC_BASE_URL: `http://127.0.0.1:${(model.address() as AddressInfo).port}`,
    ANTHROPIC_API_KEY: 'stand-in',
    CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
  };
  for await (const m of cli.query({ prompt: 'hi', options: { ...options, env } as never })) {
    if (m.type === 'system' && m.subtype === 'init') has = m.tools.map((name) => (name === 'Task' ? 'Agent' : name)); // the session's own word for it
    if (m.type === 'result') break;
  }
  return { named: offered.at(-1) ?? [], has };
}

const OWN = [...new Set(Object.values(OWN_TOOLS).flat())];
const ownIn = (names: string[]) => names.filter((name) => OWN.includes(name));

it('offers every tool of the table until its quring name is turned off, and then none of them', async () => {
  const all = await turn([], SESSION_ID, false);
  expect(all.named).toEqual(expect.arrayContaining(OWN));
  expect(all.has).toEqual(expect.arrayContaining(OWN));

  // The old record still names them, so on a resume what counts is what the session has.
  const resumed = await turn(Object.keys(OWN_TOOLS), SESSION_ID, true);
  expect(resumed.has).toContain('Read');
  expect(ownIn(resumed.has)).toEqual([]);

  const fresh = await turn(Object.keys(OWN_TOOLS), '7a1c9c0e-6b1f-4a8e-9a53-0f1e2d3c4b5a', false);
  expect(fresh.named).toContain('Read');
  expect(ownIn(fresh.named)).toEqual([]);
}, 60_000);

it('takes away the way to open an address and leaves the search when only FetchWeb is off', async () => {
  const off = await turn(['FetchWeb'], SESSION_ID, false);

  expect(off.has).toContain('WebSearch');
  expect(off.has).not.toContain('WebFetch');
}, 60_000);
