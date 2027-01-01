import { afterEach, expect, test } from 'vitest';
import { inQuietHours, setQuietHours } from './quietHours';

// invariant — a screen is quiet from the start of the hours the server gave until just before their end, and again the next
// day if it has not read since; with none given it never is.
// Rule: CVL-I18

const HOUR = 3_600_000;

afterEach(() => setQuietHours(null));

test('quiet from the start until the end, and the day after', () => {
  expect(inQuietHours(0)).toBe(false);
  setQuietHours({ from: 100 * HOUR, to: 110 * HOUR });
  expect(inQuietHours(100 * HOUR - 1)).toBe(false);
  expect(inQuietHours(100 * HOUR)).toBe(true);
  expect(inQuietHours(110 * HOUR - 1)).toBe(true);
  expect(inQuietHours(110 * HOUR)).toBe(false);
  expect(inQuietHours(125 * HOUR)).toBe(true);
  expect(inQuietHours(135 * HOUR)).toBe(false);
});
