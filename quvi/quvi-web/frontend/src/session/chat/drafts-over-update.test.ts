import { afterEach, beforeEach, expect, test, vi } from 'vitest';

// invariant — text not sent comes back after the desktop app restarted into a new version, and is taken only once.
// Rule: SHL-C16

let give: () => Record<string, string> = () => ({});
beforeEach(() => {
  vi.resetModules();
  const kept = [{ '': '새 대화에 쓰던 글', 'c-1': '이 대화에 쓰던 글' }];
  (window as { quringNative?: unknown }).quringNative = {
    version: '1.0.0',
    update: { drafts: { take: () => kept.shift() ?? {}, give: (ask: typeof give) => { give = ask; } } },
  };
});
afterEach(() => { delete (window as { quringNative?: unknown }).quringNative; });

test('a page takes what stood before the restart, and gives what stands now', async () => {
  const { draftOf, keepDraft, NEW_CONVERSATION } = await import('./drafts');
  expect([draftOf('c-1'), draftOf(NEW_CONVERSATION)]).toEqual(['이 대화에 쓰던 글', '새 대화에 쓰던 글']);
  keepDraft('c-1', '');
  keepDraft('c-2', '다음 질문');
  expect(give()).toEqual({ '': '새 대화에 쓰던 글', 'c-2': '다음 질문' });
  vi.resetModules();
  expect((await import('./drafts')).draftOf('c-1')).toBe('');
});

test('an app from before it is left alone', async () => {
  (window as { quringNative?: unknown }).quringNative = { version: '0.6.0', update: {} };
  expect((await import('./drafts')).draftOf('c-1')).toBe('');
});
