// Purpose: incident — 2026-12-28: every test passed, yet the image build failed with "window is not defined": React runs its scheduled
// work in slices of 5 ms, a loaded machine needed more than one for what the last test left, and the setup waited for one slice only.
import { useEffect } from 'react';
import { createRoot } from 'react-dom/client';
import { aroundAll, expect, test } from 'vitest';

const LEFT = 20;
let ran = 0;

// Wraps the setup file's own afterAll, which runs after any afterAll written here.
aroundAll(async (runSuite) => {
  await runSuite();
  expect(ran).toBe(LEFT);
});

// Each takes longer than a slice, as on a loaded machine.
function Slow() {
  useEffect(() => {
    const until = performance.now() + 6;
    while (performance.now() < until);
    ran++;
  }, []);
  return null;
}

test('what React still has to do when the last test ends is done once the file has ended', () => {
  const acting = globalThis as { IS_REACT_ACT_ENVIRONMENT?: boolean };
  // Drawn as a dialog's own root is, outside act.
  acting.IS_REACT_ACT_ENVIRONMENT = false;
  for (let i = 0; i < LEFT; i++) createRoot(document.createElement('div')).render(<Slow />);
  expect(ran).toBe(0);
});
