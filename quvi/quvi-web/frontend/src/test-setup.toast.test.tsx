// Purpose: incident — 2026-12-28: every test passed, yet the image build failed with "window is not defined": a toast stands six seconds on
// a timer in a root of its own, and on a loaded machine it left between a file's end and jsdom's, drawing once more; React's work for that
// draw read a window that was gone.
import { aroundAll, expect, test, vi } from 'vitest';
import { showAlert } from './components/Toast';

const LEFT_MS = 20;
let drawn = 0;

// Wraps the setup file's own afterAll, which runs after any afterAll written here.
aroundAll(async (runSuite) => {
  await runSuite();
  expect(document.querySelectorAll('.toast')).toHaveLength(0);
  const watch = new MutationObserver((changes) => { drawn += changes.length; });
  watch.observe(document, { childList: true, subtree: true, attributes: true });
  await new Promise((done) => { setTimeout(done, 400); });
  watch.disconnect();
  expect(drawn).toBe(0);
});

test('a toast still standing or sliding out when the last test ends is gone, and draws nothing more, once the file has ended', async () => {
  showAlert('Saved', 'info', LEFT_MS);
  await vi.waitFor(() => expect(document.querySelector('.toast--removing')).not.toBeNull());
  showAlert('Saved again', 'info', LEFT_MS);
  expect(document.querySelectorAll('.toast')).toHaveLength(2);
});
