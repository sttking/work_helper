// Purpose: invariant — the desktop app restarts on the person's words only, once they heard that it does; where no version waits nothing is done.
// Rule: SHL-C29
import { afterEach, beforeEach, expect, it, vi } from 'vitest';

type Tell = (version: string | null) => void;
let tell: Tell;
const restart = vi.fn();
const inApp = (onWaiting: (cb: Tell) => void) => { (window as { quringNative?: unknown }).quringNative = { update: { onWaiting, restart } }; };
// What the app told is kept for the page.
const fresh = async () => new (await import('./appUpdate')).AppUpdate();

beforeEach(() => {
  vi.resetModules();
  inApp((cb) => { tell = cb; cb('2.0.0'); });
});
afterEach(() => {
  delete (window as { quringNative?: unknown }).quringNative;
  vi.clearAllMocks();
});

it('restarts after it was said, once for each time it is asked for', async () => {
  const update = await fresh();
  update.spokenTo();
  expect(update.run()).toMatchObject({ outcome: 'ok', result: { restarts: true, version: '2.0.0' } });
  expect(restart).not.toHaveBeenCalled();
  expect(update.idle('answered')).toBe(true);
  expect(update.idle('answered')).toBe(false);
  expect(restart).toHaveBeenCalledTimes(1);
  expect(update.run()).toMatchObject({ outcome: 'not-offered', result: { restarts: false } });
});

it('does not restart when the person says something else first, or when nothing was said of it', async () => {
  const update = await fresh();
  update.spokenTo();
  update.run();
  update.spokenTo();
  expect(update.idle('answered')).toBe(false);
  update.run();
  expect(update.idle('nothing')).toBe(false);
  expect(update.idle('answered')).toBe(false);
  expect(restart).not.toHaveBeenCalled();
});

it('says so when no version waits, in a browser, and in a window that is not told', async () => {
  const update = await fresh();
  update.spokenTo();
  update.run();
  tell(null);
  update.spokenTo();
  expect(update.run()).toMatchObject({ outcome: 'none', result: { restarts: false } });

  vi.resetModules();
  inApp(() => undefined);
  const further = await fresh();
  further.spokenTo();
  expect(further.run()).toMatchObject({ outcome: 'not-offered' });

  delete (window as { quringNative?: unknown }).quringNative;
  further.spokenTo();
  expect(further.run()).toMatchObject({ outcome: 'none' });
  expect(further.idle('answered')).toBe(false);
  expect(restart).not.toHaveBeenCalled();
});
