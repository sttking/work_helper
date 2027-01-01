// Purpose: incident — 2026-12-24: every test passed, yet the image build failed with "window is not defined": a confirm dialog closed by
// a file's last test was still fading when the file ended, and its timer unmounted it as jsdom's window went away.
import { fireEvent } from '@testing-library/react';
import { aroundAll, expect, test } from 'vitest';
import { confirmDialog } from './components/ConfirmDialog';

const dialogs = () => document.querySelectorAll('.confirm-dialog').length;

// Wraps the setup file's own afterAll, which runs after any afterAll written here.
aroundAll(async (runSuite) => {
  await runSuite();
  expect(dialogs()).toBe(0);
});

test('a dialog the last test closed is still fading when that test ends, and is gone once the file has ended', async () => {
  const answer = confirmDialog('Delete it?');
  fireEvent.click(document.querySelector('.confirm-dialog__confirm')!);
  expect(await answer).toBe(true);
  expect(dialogs()).toBe(1);
});
