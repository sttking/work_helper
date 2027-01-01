// An opt-in check against the real Claude CLI: it runs only when QUVI_REAL_CLAUDE_CONFIG_DIR names a logged-in
// configuration directory, and is never part of what CI needs.

import { spawn } from 'node:child_process';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';

const configDir = process.env.QUVI_REAL_CLAUDE_CONFIG_DIR;
const ATTACH = join(dirname(fileURLToPath(import.meta.url)), '..', 'dist', 'attach.js');

describe.skipIf(!configDir)('the sidecar on the real Claude CLI', () => {
  it('runs one turn to its end', async () => {
    const dir = mkdtempSync(join(tmpdir(), 'qa-real-'));
    const socket = join(dir, 'c.sock');
    const child = spawn(process.execPath, [ATTACH], {
      env: { PATH: process.env.PATH ?? '', HOME: process.env.HOME ?? '', QUVI_SIDECAR_SOCKET: socket, CLAUDE_CONFIG_DIR: configDir as string },
    });
    const lines: any[] = [];
    let buf = '';
    child.stdout.setEncoding('utf8');
    child.stdout.on('data', (c: string) => {
      buf += c;
      for (let nl = buf.indexOf('\n'); nl >= 0; nl = buf.indexOf('\n')) {
        lines.push(JSON.parse(buf.slice(0, nl)));
        buf = buf.slice(nl + 1);
      }
    });
    const send = (o: object) => child.stdin.write(JSON.stringify(o) + '\n');
    try {
      send({ op: 'open', id: 'r1', conversationId: 'real-1', relay: { url: 'http://127.0.0.1:1/none' }, model: process.env.QUVI_REAL_CLAUDE_MODEL ?? 'default' });
      send({ op: 'say', id: 'r2', text: 'Reply with the single word: ok' });
      const deadline = Date.now() + 120_000;
      while (!lines.some((l) => l.type === 'turn.completed') && Date.now() < deadline) await new Promise((r) => setTimeout(r, 200));
      expect(lines.find((l) => l.type === 'turn.completed')).toMatchObject({ status: 'completed' });
      expect(lines.some((l) => l.type === 'item.completed' && l.item?.type === 'agentMessage')).toBe(true);
    } finally {
      send({ op: 'close', id: 'r3' });
      await new Promise((r) => setTimeout(r, 1000));
      child.kill('SIGKILL');
      rmSync(dir, { recursive: true, force: true });
    }
  }, 150_000);
});
