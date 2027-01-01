import { beforeEach, expect, test, vi } from 'vitest';
import { type DictateBridge, type DictateEvent, keyOf, listenFor } from './dictateElsewhere';
import { unsent } from './unsent';

// invariant — the page answers each dictation the app begins exactly once, says when a part of it is missing, and never answers one
// that was thrown away; the microphone is let go in every case.
// Rule: SHL-C27

const mic = vi.hoisted(() => ({ stop: vi.fn(async () => {}), drop: vi.fn(), denied: false, hear: (_s: Int16Array) => {} }));
const written = vi.hoisted(() => ({ text: '안녕하세요', fails: false }));
vi.mock('./dictationMic', () => {
  class MicDenied extends Error {}
  return { MicDenied, openMic: async (onSound: (s: Int16Array) => void) => { mic.hear = onSound; if (mic.denied) throw new MicDenied(); return mic; } };
});
vi.mock('./transcribe', async (real) => {
  const all = await real<typeof import('./transcribe')>();
  return { ...all, transcribe: async () => { if (written.fails) throw new all.DictationRefused('받아쓰지 못했습니다.', true); return written.text; } };
});

let tell: (e: DictateEvent) => void;
const said = vi.fn();
const settle = () => new Promise((r) => setTimeout(r, 30));

function begin(seconds = Infinity) {
  const bridge: DictateBridge = { key() {}, on: (cb) => { tell = cb; }, level() {}, text: said };
  listenFor(bridge, async () => seconds);
  tell({ what: 'start' });
}
/** Two seconds of a tone: something to be written down. */
const speak = () => mic.hear(Int16Array.from({ length: 32_000 }, (_, i) => Math.sin(i / 5) * 12_000));

beforeEach(() => {
  vi.clearAllMocks();
  mic.denied = false;
  written.fails = false;
});

test('what was said is answered once, and the page holds the app from a restart until then', async () => {
  begin();
  await settle();
  expect(unsent()).toBe(true);
  speak();
  tell({ what: 'finish' });
  await settle();
  expect(said.mock.calls).toEqual([[{ text: '안녕하세요' }]]);
  expect(mic.stop).toHaveBeenCalledOnce();
  expect(unsent()).toBe(false);
});

test('a part that was not written down is said', async () => {
  begin();
  await settle();
  written.fails = true;
  speak();
  tell({ what: 'finish' });
  await settle();
  expect(said.mock.calls).toEqual([[{ text: '', why: '받아쓰지 못했습니다.' }]]);
});

test('thrown away, it is not answered', async () => {
  begin();
  await settle();
  speak();
  tell({ what: 'finish' });
  tell({ what: 'cancel' });
  await settle();
  expect(said).not.toHaveBeenCalled();
  expect(mic.drop).toHaveBeenCalled();
  expect(unsent()).toBe(false);
});

test('without a microphone or a model the app is told why', async () => {
  mic.denied = true;
  begin();
  await settle();
  mic.denied = false;
  begin(0);
  await settle();
  expect(said.mock.calls.map(([s]) => [s.text, s.why.length > 0])).toEqual([['', true], ['', true]]);
  expect(mic.drop).toHaveBeenCalledOnce();
});

test('a key is one no person types with', () => {
  const keys = { ctrlKey: false, altKey: false, shiftKey: false, metaKey: false };
  expect(keyOf({ ...keys, code: 'KeyD', ctrlKey: true, altKey: true })).toBe('Ctrl+Alt+D');
  expect(keyOf({ ...keys, code: 'F9' })).toBe('F9');
  expect(keyOf({ ...keys, code: 'KeyD', shiftKey: true })).toBeNull();
  expect(keyOf({ ...keys, code: 'ControlLeft', ctrlKey: true })).toBeNull();
});
