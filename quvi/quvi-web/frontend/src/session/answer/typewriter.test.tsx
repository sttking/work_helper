// Ported from web_quvi chat-stream-typewriter-catch-up.test.mjs.
// property — the typewriter does not stay behind the stream: a stream of 400+ characters a second at 60fps never leaves more
// than half a second's worth (210 characters) untyped, and once it stops the rest is typed within a second. No frame cuts a
// surrogate pair.
import { act, renderHook } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { useTypewriter } from './typewriter';

const FRAME_MS = 1000 / 60;
const LONE_SURROGATE = /[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/;
let now = 0;
let pending: FrameRequestCallback | null = null;

beforeEach(() => {
  now = 0;
  pending = null;
  vi.spyOn(performance, 'now').mockImplementation(() => now);
  vi.stubGlobal('requestAnimationFrame', (cb: FrameRequestCallback) => { pending = cb; return 1; });
  vi.stubGlobal('cancelAnimationFrame', () => { pending = null; });
});
afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

function tick() {
  now += FRAME_MS;
  const cb = pending;
  pending = null;
  if (cb) act(() => cb(now));
}

function stream() {
  return renderHook(({ text, live }) => useTypewriter(text, live), { initialProps: { text: '', live: true } });
}

test('a 400-characters-a-second stream does not pile up, and once it stops the rest is typed soon', () => {
  const view = stream();
  const perFrame = 'abcdefg';
  let sent = '';
  let maxBacklog = 0;
  for (let i = 0; i < 180; i++) {
    sent += perFrame;
    view.rerender({ text: sent, live: true });
    tick();
    maxBacklog = Math.max(maxBacklog, sent.length - view.result.current.length);
  }
  // Counted by time alone it fell more than 740 characters behind in these three seconds.
  expect(maxBacklog).toBeLessThanOrEqual(210);

  let frames = 0;
  while (view.result.current.length < sent.length && frames < 1000) {
    tick();
    frames++;
  }
  expect(view.result.current).toBe(sent);
  expect(frames).toBeLessThanOrEqual(60);
});

test('no frame cuts a surrogate pair', () => {
  const text = 'a😀'.repeat(400);
  const view = stream();
  view.rerender({ text, live: true });
  let frames = 0;
  while (view.result.current.length < text.length && frames < 1000) {
    tick();
    frames++;
    expect(view.result.current).not.toMatch(LONE_SURROGATE);
  }
  expect(view.result.current).toBe(text);
});

test('a settled answer stands whole at once', () => {
  const view = stream();
  view.rerender({ text: 'partial', live: true });
  view.rerender({ text: 'the whole answer', live: false });
  expect(view.result.current).toBe('the whole answer');
});
