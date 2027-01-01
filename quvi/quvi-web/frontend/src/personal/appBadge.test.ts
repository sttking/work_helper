// Purpose: refactor-safety — 작업 표시줄 아이콘의 수는 🔔 의 안 읽은 수를 따르고, 0 이면 걷히며, Badging API 가 없거나 거절하는 브라우저에서는 아무 일도 없다.
import { expect, test, vi } from 'vitest';
import { setAppBadge } from './appBadge';

test('안 읽은 수가 있으면 그 수를, 없으면 지운다', () => {
  const nav = { setAppBadge: vi.fn(async () => undefined), clearAppBadge: vi.fn(async () => undefined) };
  setAppBadge(3, nav);
  expect(nav.setAppBadge).toHaveBeenCalledWith(3);
  setAppBadge(0, nav);
  expect(nav.clearAppBadge).toHaveBeenCalledTimes(1);
});

test('Badging API 가 없거나 거절하면 던지지 않는다', async () => {
  expect(() => setAppBadge(2, {})).not.toThrow();
  const refusing = { setAppBadge: vi.fn(async () => { throw new Error('denied'); }) };
  expect(() => setAppBadge(2, refusing)).not.toThrow();
  await Promise.resolve();
});
