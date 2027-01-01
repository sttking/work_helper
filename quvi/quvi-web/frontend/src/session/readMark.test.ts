import { describe, expect, test } from 'vitest';
import { withRead } from './readMark';
import type { SessionSummary } from './types';

// invariant — a person's read mark on a conversation only moves forward, and an answer later than the mark is unread.

function row(id: string, extra: Partial<SessionSummary> = {}): SessionSummary {
  return { id, title: id, state: 'idle', updatedAt: 1, ...extra };
}

describe('the read mark on a row', () => {
  test('never goes backwards, and a later answer than the mark stays unread', () => {
    const r = row('a', { answeredAt: 50, readAt: 40, unread: true });
    expect(withRead(r, 30)).toBe(r);
    expect(withRead(r, 50)).toMatchObject({ readAt: 50, unread: false });
    expect(withRead(row('a', { answeredAt: 70, readAt: 40, unread: true }), 60)).toMatchObject({ readAt: 60, unread: true });
  });

  test('without the answer time a mark reads the row', () => {
    expect(withRead(row('a', { unread: true }), 10)).toMatchObject({ readAt: 10, unread: false });
  });
});
