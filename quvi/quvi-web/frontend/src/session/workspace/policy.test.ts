// invariant — the spots of the workspace stand as the agent resolved them for this person (their Universe's floors); the screen
// does not resolve a floor itself, and where the answer cannot be read every spot stays shut.
// Rule: CW-I13
import { afterEach, beforeEach, expect, test, vi } from 'vitest';

let answer: () => Response;
let asked: string[];
let release: (res: Response) => void;

beforeEach(() => {
  vi.resetModules();
  asked = [];
  vi.doMock('../../auth/token', () => ({ authFetch: vi.fn(async (url: string) => { asked.push(url); return answer(); }) }));
});
afterEach(() => {
  vi.doUnmock('../../auth/token');
});

async function load() {
  const state = await import('./state');
  const policy = await import('./policy');
  return { ChatState: state.ChatState, load: policy.loadSurfacePolicy };
}

test('each spot stands as the agent said for this person, one spot open and another shut', async () => {
  answer = () => new Response(JSON.stringify({ surfaces: { sqlEditor: true, sqlSteps: false, resultExport: true, imageAttachment: false } }), { status: 200 });
  const { ChatState, load: loadPolicy } = await load();

  await loadPolicy('c1');

  expect(asked).toEqual(['/api/chat-surfaces?sessionId=c1']);
  expect(ChatState.policy).toEqual({ sqlEditor: true, sqlSteps: false, resultExport: true });
});

test('a conversation opened later wins over a slower answer of the one before it', async () => {
  const slow = new Promise<Response>((resolve) => { release = resolve; });
  const { ChatState, load: loadPolicy } = await load();
  answer = () => slow as unknown as Response;
  const first = loadPolicy('c1');
  answer = () => new Response(JSON.stringify({ surfaces: { sqlEditor: false, sqlSteps: false, resultExport: false } }), { status: 200 });
  await loadPolicy('c2');
  release(new Response(JSON.stringify({ surfaces: { sqlEditor: true, sqlSteps: true, resultExport: true } }), { status: 200 }));
  await first;

  expect(ChatState.policy).toEqual({ sqlEditor: false, sqlSteps: false, resultExport: false });
});

test('an answer that cannot be read leaves every spot shut', async () => {
  answer = () => new Response('{}', { status: 500 });
  const { ChatState, load: loadPolicy } = await load();

  await loadPolicy('c1');

  expect(ChatState.policy).toEqual({ sqlEditor: false, sqlSteps: false, resultExport: false });
});
