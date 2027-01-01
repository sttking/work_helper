import { expect, test } from 'vitest';
import type { TimePrefs } from '../time';
import { isMessagesPath, roomIdOf, roomPath } from './paths';
import { rowTime } from './when';

// boundary — the day a message stands under is the person's own zone's, not the browser's; and the word `new` is a place to make a
// room, never a room.

const at = (iso: string) => new Date(iso).getTime();

test('today shows the clock, then yesterday, then the day, the year only when it is another', () => {
  const prefs = { language: 'en', timeZone: 'Asia/Seoul', clock: '24h', timeDisplay: 'absolute' } as unknown as TimePrefs;
  const now = at('2026-06-10T01:00:00+09:00');
  expect(rowTime(at('2026-06-10T00:10:00+09:00'), prefs, now)).toMatch(/00:10/);
  expect(rowTime(at('2026-06-09T23:50:00+09:00'), prefs, now)).toBe('Yesterday');
  expect(rowTime(at('2026-06-01T12:00:00+09:00'), prefs, now)).not.toMatch(/2026/);
  expect(rowTime(at('2025-06-01T12:00:00+09:00'), prefs, now)).toMatch(/2025/);
});

test('an address names a room, the list, or the place to make one', () => {
  expect(roomIdOf('/messages/r-1')).toBe('r-1');
  expect(roomIdOf('/messages/new')).toBeNull();
  expect(roomIdOf('/messages')).toBeNull();
  expect(roomPath('a/b', 'm 1')).toBe('/messages/a%2Fb?at=m%201');
  expect(isMessagesPath('/messages/new')).toBe(true);
  expect(isMessagesPath('/messages-x')).toBe(false);
});
