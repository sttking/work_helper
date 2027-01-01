// Ported from web_quvi copy-fallback-failure-rejects.test.mjs.
// incident — 2026-10-29 (#2551): on a plain-HTTP deployment the copy swallowed execCommand's failure and showed "copied".
// Without navigator.clipboard the copy rejects when execCommand answers false, leaves no textarea behind, and the copy button
// shows the failure instead of the check.
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { copyText, useCopy } from './copy';

let execResult = false;

beforeEach(() => {
  // A page without a secure context has no navigator.clipboard.
  vi.stubGlobal('navigator', { ...navigator, clipboard: undefined });
  Object.defineProperty(document, 'execCommand', { configurable: true, value: vi.fn(() => execResult) });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  document.body.innerHTML = '';
});

test('when execCommand fails the copy rejects and leaves no textarea behind', async () => {
  execResult = false;
  await expect(copyText('x')).rejects.toThrow();
  expect(document.querySelector('textarea')).toBeNull();
});

test('when execCommand copies the copy resolves', async () => {
  execResult = true;
  await expect(copyText('x')).resolves.toBeUndefined();
  expect(document.querySelector('textarea')).toBeNull();
});

function CopyButton() {
  const [copied, copy] = useCopy();
  return <button type="button" data-copied={copied} onClick={() => copy('x')}>copy</button>;
}

test('the copy button shows the failure when the copy fails, and the check when it copies', async () => {
  execResult = false;
  render(<CopyButton />);
  await act(async () => { fireEvent.click(screen.getByText('copy')); });
  expect(screen.getByText('copy').dataset.copied).toBe('false');
  expect(screen.getByRole('alert').textContent).toContain('Could not copy');
  cleanup();
  document.body.innerHTML = '';

  execResult = true;
  render(<CopyButton />);
  await act(async () => { fireEvent.click(screen.getByText('copy')); });
  expect(screen.getByText('copy').dataset.copied).toBe('true');
  expect(screen.queryByRole('alert')).toBeNull();
});
