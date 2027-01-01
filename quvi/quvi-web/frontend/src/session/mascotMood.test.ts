import { expect, test } from 'vitest';
import { mascotMood, type MascotSignals } from './mascotMood';

// refactor-safety: which mood each state of a conversation shows.

const quiet: MascotSignals = { running: false, thinking: false, tool: false, asking: false, failed: false, answered: false, typing: false };

test('a quiet conversation rests, and listens while the person writes', () => {
  expect(mascotMood(quiet)).toBe('idle');
  expect(mascotMood({ ...quiet, typing: true })).toBe('typing');
});

test('a running turn thinks, or works while a tool runs', () => {
  expect(mascotMood({ ...quiet, running: true, thinking: true })).toBe('thinking');
  expect(mascotMood({ ...quiet, running: true, tool: true })).toBe('working');
});

test('a card that waits for the person wins over a running turn and over a failure', () => {
  expect(mascotMood({ ...quiet, running: true, thinking: true, asking: true })).toBe('asking');
  expect(mascotMood({ ...quiet, failed: true, asking: true })).toBe('asking');
  expect(mascotMood({ ...quiet, running: true })).toBe('asking');
});

test('a failure shows once nothing runs, and is not hidden by words in the message box', () => {
  expect(mascotMood({ ...quiet, failed: true, typing: true })).toBe('failed');
  expect(mascotMood({ ...quiet, failed: true, running: true, thinking: true })).toBe('thinking');
});
