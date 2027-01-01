import { cleanup, configure, getConfig } from '@testing-library/react';
import { unstable_IdlePriority, unstable_scheduleCallback } from 'scheduler';
import { afterAll } from 'vitest';
import { takeDownNow } from './components/takeDown';
import { SETTLING } from './session/settling';
import { setStreamTransport } from './stream/socket';

// A test's stream is SSE unless it says otherwise — no test reaches for a socket or the deployment's config on its own.
setStreamTransport('sse');

// A card takes no press for a moment after it came up; a test that is not about that presses at once.
SETTLING.ms = 0;

// The image build runs this suite beside other builds, where a screen can take longer than the 1 s findBy* and waitFor wait by default.
// Below vitest's testTimeout, so a wait that fails still says what it waited for. vi.waitFor does not read this — use waitFor.
configure({ asyncUtilTimeout: 10_000 });

// A query that finds nothing prints the whole page into its error, and findBy* and waitFor ask again at every change of the page: on a big
// screen most of a wait goes into words nobody reads, more the busier the machine. So the page is printed when the words are read.
const { getElementError } = getConfig();
configure({
  getElementError: (message, container) => {
    const error = new Error();
    error.name = 'TestingLibraryElementError';
    let words: string | undefined;
    Object.defineProperty(error, 'message', {
      configurable: true,
      get: () => words ??= getElementError(message, container).message,
      set: (to: string) => { words = to; },
    });
    return error;
  },
});

// Dialogs and toasts leave on timers in roots of their own, which cleanup() does not reach. Left to fire, one can draw in the very turn
// jsdom's window goes, and the effects React then schedules read a window that is gone — so finish it here, then let React do all it has scheduled.
// It works in slices of 5 ms, several of them on a loaded machine; a callback of the lowest priority comes after the last.
afterAll(async () => {
  if (typeof window === 'undefined') return;
  cleanup();
  takeDownNow();
  await new Promise<void>((resolve) => { unstable_scheduleCallback(unstable_IdlePriority, () => resolve()); });
});
