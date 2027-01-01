// invariant — what was said to the voice stands in the person's conversation: one row for one stretch of talk, whole each time it grew, and nothing
// of it is lost to a server that did not answer.
// Rule: QAP-C21
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { Kept } from './kept';
import type { Line } from './said';

const api = vi.hoisted(() => ({
  keep: vi.fn(),
  ApiError: class extends Error { constructor(readonly status: number) { super(String(status)); } },
}));
vi.mock('../session/api', () => ({ keepVoiceTalk: api.keep, ApiError: api.ApiError }));

let chat: string;
let gone: ReturnType<typeof vi.fn<(id: string) => void>>;
let kept: Kept;
const said = (text: string, by: Line['by'] = 'person'): Line => ({ by, text, at: Date.now() });
const sent = () => api.keep.mock.calls.map(([at, id, lines]) => ({ at, id, texts: (lines as { text: string }[]).map((l) => l.text) }));

beforeEach(() => {
  vi.useFakeTimers();
  api.keep.mockReset().mockResolvedValue(undefined);
  chat = 'c1';
  gone = vi.fn();
  kept = new Kept({ conversation: async () => chat, gone });
});
afterEach(() => vi.useRealTimers());

it('writes one stretch of talk into one row, whole each time', async () => {
  const first = said('Sales of');
  kept.put(first);
  first.text = 'Sales of May?';
  kept.put(first);
  await vi.advanceTimersByTimeAsync(1_500);
  kept.put(said('Fifty.', 'you'));
  await vi.advanceTimersByTimeAsync(1_500);
  expect(sent().map((s) => s.texts)).toEqual([['Sales of May?'], ['Sales of May?', 'Fifty.']]);
  expect(new Set(sent().map((s) => s.id)).size).toBe(1);
  expect(api.keep.mock.calls[1][2].map((l: { by: string }) => l.by)).toEqual(['person', 'voice']);
});

it('begins another row after a long silence, and when the row has grown long', async () => {
  kept.put(said('a'));
  vi.advanceTimersByTime(11 * 60_000);
  kept.put(said('b'.repeat(9_000)));
  kept.put(said('c'));
  await kept.save();
  expect(new Set(sent().map((s) => s.id)).size).toBe(3);
});

it('keeps what the voice says first only once the person says something, each time it is turned on', async () => {
  kept.begin();
  kept.put(said('I am listening.', 'you'));
  await vi.advanceTimersByTimeAsync(20_000);
  await kept.save(true);
  expect(api.keep).not.toHaveBeenCalled();
  kept.put(said('Sales?'));
  await kept.save();
  expect(sent().map((s) => s.texts)).toEqual([['I am listening.', 'Sales?']]);
  kept.begin();
  kept.put(said('I am listening again.', 'you'));
  await kept.save(true);
  expect(api.keep).toHaveBeenCalledTimes(1);
});

it('sends again what the server did not take, with what was said since', async () => {
  api.keep.mockRejectedValueOnce(new TypeError('offline'));
  kept.put(said('a'));
  await kept.save();
  kept.put(said('b'));
  await vi.advanceTimersByTimeAsync(10_000);
  expect(sent().at(-1)!.texts).toEqual(['a', 'b']);
});

it('goes on in another conversation when the one it stood in was deleted, without what was deleted there', async () => {
  kept.put(said('a'));
  await kept.save();
  api.keep.mockRejectedValueOnce(new api.ApiError(404));
  kept.put(said('b'));
  await kept.save();
  expect(gone).toHaveBeenCalledWith('c1');
  chat = 'c2';
  kept.put(said('c'));
  await kept.save();
  expect(sent().at(-1)).toMatchObject({ at: 'c2', texts: ['c'] });
});
