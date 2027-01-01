// The shared wire examples, read the way the agent's tests read them — one file, one scenario, steps in order:
//   {"in": …}      the agent sends this request
//   {"inRaw": "…"} the agent sends this line as it is
//   {"out": …}     the sidecar answers with this line
//   {"claude": …}  Claude says this (the sidecar's test replays it; the agent's test skips it)
//   {"expect": …}  what the fake Claude must have seen
//   {"reconnect": true}  the agent goes away; the next `in` is a new agent attaching

import { readFileSync, readdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { expect, vi } from 'vitest';
import { createSession, type Conn } from '../../src/session.js';
import type { JsonObject } from '../../src/wire.js';
import { FakeClaude } from './fake-claude.js';

export const SESSION_ID = '5d0c9c0e-6b1f-4a8e-9a53-0f1e2d3c4b5a';

const DIR = join(dirname(fileURLToPath(import.meta.url)), '..', '..', '..', '..', '..', 'contracts', 'fixtures', 'orchestrator-wire', 'scenarios');

export type Step = Record<string, any>;

export function scenarioNames(): string[] {
  return readdirSync(DIR)
    .filter((f) => f.endsWith('.ndjson'))
    .map((f) => f.slice(0, -'.ndjson'.length))
    .sort();
}

export function readScenario(name: string): Step[] {
  return readFileSync(join(DIR, `${name}.ndjson`), 'utf8')
    .split('\n')
    .filter((l) => l.trim() !== '')
    .map((l) => JSON.parse(l));
}

/** A connection that keeps what it was written, and lets a test wait for the next line. */
export class TestConn implements Conn {
  readonly lines: JsonObject[] = [];
  ended = false;
  private waiting: ((o: JsonObject) => void) | null = null;

  write(obj: JsonObject): void {
    // What goes over the wire is text; a test sees it as the other side would.
    const line = JSON.parse(JSON.stringify(obj)) as JsonObject;
    if (this.waiting) {
      const w = this.waiting;
      this.waiting = null;
      w(line);
    } else {
      this.lines.push(line);
    }
  }

  end(): void {
    this.ended = true;
  }

  next(ms = 3000): Promise<JsonObject> {
    const ready = this.lines.shift();
    if (ready) return Promise.resolve(ready);
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => reject(new Error('no line arrived')), ms);
      this.waiting = (o) => {
        clearTimeout(timer);
        resolve(o);
      };
    });
  }
}

/** The fake clock the examples' `startedAt`·`endedAt` come from: each reading is one millisecond after the last. */
export function steppingClock(): () => number {
  let t = 1790000000000;
  return () => t++;
}

export async function runScenario(steps: Step[], fake = new FakeClaude()): Promise<{ fake: FakeClaude; logs: string[]; conns: TestConn[] }> {
  const logs: string[] = [];
  let added = 0;
  const session = createSession({
    query: fake.query,
    env: {},
    cwd: '/work/space',
    newSessionId: () => SESSION_ID,
    newLife: () => 'life-1',
    newMessageId: () => `added-${++added}`,
    now: steppingClock(),
    log: (l) => logs.push(l),
  });
  let conn = new TestConn();
  const conns = [conn];
  let lastPush: Promise<void> | null = null;
  let lastWasAsk = false;
  for (const [n, step] of steps.entries()) {
    const at = `step ${n + 1} ${JSON.stringify(step).slice(0, 120)}`;
    if ('in' in step || 'inRaw' in step) {
      if (lastPush && !lastWasAsk) await lastPush;
      await session.handle(conn, 'in' in step ? JSON.stringify(step.in) : step.inRaw);
    } else if ('out' in step) {
      const got = await conn.next().catch((e) => {
        throw new Error(`${at}: ${e.message}`);
      });
      expect(got, at).toEqual(step.out);
    } else if ('claude' in step) {
      lastPush = fake.push(step.claude);
      lastWasAsk = 'ask' in step.claude;
    } else if ('expect' in step) {
      if (lastPush && !lastWasAsk) await lastPush;
      const e = step.expect;
      if (e.permission) await vi.waitFor(() => expect(fake.permissions[fake.permissions.length - 1], at).toMatchObject(e.permission));
      if (e.interrupted) expect(fake.interrupts, at).toBeGreaterThan(0);
      if (e.query) expect(fake.last.options, at).toMatchObject(e.query);
    } else if ('reconnect' in step) {
      if (lastPush && !lastWasAsk) await lastPush;
      session.detach(conn);
      conn = new TestConn();
      conns.push(conn);
    } else {
      throw new Error(`${at}: a step this reader does not know`);
    }
  }
  if (lastPush && !lastWasAsk) await lastPush;
  expect(conn.lines, 'lines no step expected').toEqual([]);
  return { fake, logs, conns };
}
