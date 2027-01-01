// Purpose: incident — 2026-12-28: a test that waits on a long conversation ran out of its time on the loaded build machine, in two builds
// running: nearly half of its work was printing the whole page into errors that the next look threw away.
import { screen, waitFor } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';

afterEach(() => { document.body.innerHTML = ''; });

test('a wait prints the page only when it has failed, and then says what it looked for and what stood there', async () => {
  document.body.innerHTML = '<p>standing here</p>';
  const read = vi.spyOn(document.querySelector('p')!, 'attributes', 'get');
  const printed: number[] = [];
  const failed = await waitFor(() => {
    printed.push(read.mock.calls.length);
    // A wait looks again when the page changes, whatever the clock says: a machine that stood still for half a second looked twice in all.
    if (printed.length < 4) document.body.append(document.createElement('i'));
    screen.getByText('not here');
  }, { timeout: 500, interval: 20 }).catch((e: Error) => e);
  expect(printed.length).toBeGreaterThan(2);
  expect(printed.every((times) => times === 0)).toBe(true);
  expect((failed as Error).name).toBe('TestingLibraryElementError');
  expect((failed as Error).message).toContain('Unable to find an element with the text: not here');
  expect((failed as Error).message).toContain('standing here');
  expect(read).toHaveBeenCalled();
});
