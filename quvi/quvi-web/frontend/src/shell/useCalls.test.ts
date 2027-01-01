import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { answerCall, type Reach, type Screen } from './useCalls';

// invariant — one call to a person rings on one screen at most, on none while they look at the conversation, and a screen
// that cannot ring never takes the call from one that can.

let settled: string | null;
let posted: string[];

beforeEach(() => {
  settled = null;
  posted = [];
  vi.stubGlobal('fetch', vi.fn(async (_url: string, init?: RequestInit) => {
    const { outcome } = JSON.parse(String(init?.body)) as { outcome: string };
    posted.push(outcome);
    const won = settled === null && outcome !== 'off';
    if (won) settled = outcome;
    return new Response(JSON.stringify({ ring: won && outcome === 'rang' }));
  }));
});
afterEach(() => { vi.unstubAllGlobals(); });

const call = { id: 'c1', sessionId: 's1', at: 1 };
const wait = (ms: number) => new Promise<void>((done) => { setTimeout(done, ms / 20); });

function screenOf(...reaches: Reach[]) {
  const rang: Reach[] = [];
  const mark = vi.fn();
  const it: Screen = {
    reach: () => (reaches.length > 1 ? reaches.shift()! : reaches[0]),
    ring: (_call, reach) => { rang.push(reach); },
    mark,
  };
  return { rang, mark, screen: () => it };
}

test('of two screens that could ring, one does', async () => {
  const a = screenOf('notify');
  const b = screenOf('here');
  await Promise.all([answerCall(call, a.screen, wait), answerCall(call, b.screen, wait)]);

  expect(a.rang.length + b.rang.length).toBe(1);
});

test('a screen that shows the conversation keeps the others quiet, even one that heard of the call first', async () => {
  const away = screenOf('notify');
  const looking = screenOf('watching');
  await Promise.all([answerCall(call, away.screen, wait), answerCall(call, looking.screen, wait)]);

  expect(settled).toBe('watching');
  expect(away.rang).toEqual([]);
  expect(looking.mark).not.toHaveBeenCalled();
});

test('a screen that cannot ring says so, marks its title and leaves the call to another', async () => {
  const off = screenOf('none');
  await answerCall(call, off.screen, wait);
  expect(posted).toEqual(['off']);
  expect(off.mark).toHaveBeenCalledOnce();
  expect(off.rang).toEqual([]);

  const able = screenOf('notify');
  await answerCall(call, able.screen, wait);
  expect(able.rang).toEqual(['notify']);
});

test('a person who opens the conversation while the screen holds back is not rung', async () => {
  const back = screenOf('notify', 'watching');
  await answerCall(call, back.screen, wait);

  expect(posted).toEqual(['watching']);
  expect(back.rang).toEqual([]);
});
