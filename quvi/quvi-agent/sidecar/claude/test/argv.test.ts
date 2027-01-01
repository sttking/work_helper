// invariant — neither the relay's turn token nor the instructions, which carry the person's Memory, is an argument of the
// Claude CLI. The SDK turns every MCP server in the options into `--mcp-config <json>` on the command line, so the token
// goes on the live session over the control channel; the appended system prompt goes on standard input.
// The real SDK spawns a stand-in executable that keeps its arguments and what it is sent on standard input.

import { chmodSync, existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { query } from '@anthropic-ai/claude-agent-sdk';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { createSession, type QueryFn } from '../src/session.js';
import { SESSION_ID, TestConn } from './support/scenario.js';

let dir: string;

beforeEach(() => {
  dir = mkdtempSync(join(tmpdir(), 'qa-argv-'));
  writeFileSync(join(dir, 'claude'), `#!/bin/sh\necho $$ > "${dir}/pid"\nprintf '%s\\n' "$@" > "${dir}/argv"\nexec cat > "${dir}/stdin"\n`);
  chmodSync(join(dir, 'claude'), 0o755);
});

afterEach(() => {
  if (existsSync(join(dir, 'pid'))) {
    try {
      process.kill(Number(readFileSync(join(dir, 'pid'), 'utf8')));
    } catch {
      // already gone
    }
  }
  rmSync(dir, { recursive: true, force: true });
});

describe('the Claude CLI the sidecar spawns', () => {
  it('has the turn token and the instructions in no argument, and is sent both on standard input', async () => {
    const session = createSession({
      query: query as unknown as QueryFn,
      env: { PATH: process.env.PATH ?? '', QUVI_CLAUDE_BIN: join(dir, 'claude') },
      cwd: dir,
      newSessionId: () => SESSION_ID,
    });
    const conn = new TestConn();
    const send = (o: object) => session.handle(conn, JSON.stringify(o));
    await send({ op: 'open', id: 'o', conversationId: 'conv-1', relay: { url: 'http://127.0.0.1:8020/mcp-relay' } });
    const instructions = `${'Memory line.\n'.repeat(1_000)}MEMORY-SECRET`;
    await send({ op: 'refreshTurnCredentials', id: 'r', token: 'qrt1.TURN-SECRET', instructions });
    // The turn waits on the stand-in's answer to the relay's control request, which never comes.
    void send({ op: 'say', id: 's', text: 'hi' });
    const stdin = () => (existsSync(join(dir, 'stdin')) ? readFileSync(join(dir, 'stdin'), 'utf8') : '');
    const deadline = Date.now() + 10_000;
    while (!stdin().includes('TURN-SECRET') && Date.now() < deadline) await new Promise((r) => setTimeout(r, 20));

    const argv = readFileSync(join(dir, 'argv'), 'utf8');
    expect(argv).toContain('--strict-mcp-config');
    expect(argv).not.toContain('TURN-SECRET');
    expect(argv).not.toContain('Authorization');
    expect(stdin()).toContain('TURN-SECRET');
    expect(argv).not.toContain('MEMORY-SECRET');
    expect(argv).not.toContain('Memory line.');
    // Whole, as the JSON string the control request carries.
    expect(stdin()).toContain(JSON.stringify(instructions));
  });
});
