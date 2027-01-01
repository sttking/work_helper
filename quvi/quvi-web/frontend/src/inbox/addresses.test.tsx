import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../App';
import { returnTarget } from '../auth/SignInScreen';
import { signInPath } from '../auth/token';
import { isScreenPath } from '../shell/router';
import { door, question, resetDoor, stubFetch } from './testDoor';

// boundary — the Inbox's two addresses are the ones an Issue's notification and sent mail carry: /admin/inbox/answer and
// /admin/inbox/<id> are screens of this page (the list /admin/inbox is not), they open their screens, and a signed-out visitor
// returns to the exact address, query included, after signing in.
// Rule: SHL-C2

beforeEach(() => {
  resetDoor();
  stubFetch();
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test.each([
  ['/admin/inbox/answer', true],
  ['/admin/inbox/answer/', true],
  ['/admin/inbox/42', true],
  ['/admin/inbox', false],
  ['/admin/inbox/abc', false],
  ['/admin/inbox/42/extra', false],
  ['/admin/issues/42', false],
])('%s is a screen path of the shell: %s', (path, screenPath) => {
  expect(isScreenPath(path)).toBe(screenPath);
});

test('/admin/inbox/answer opens the queue of open Questions', async () => {
  door.issues = [question(7)];
  window.history.replaceState(null, '', '/admin/inbox/answer');
  render(<App />);
  expect(await screen.findByTestId('iq-card')).toBeTruthy();
  expect(document.title).toBe('Inbox · QUVI');
});

test('/admin/inbox/<id> opens that Issue', async () => {
  door.issues = [question(42)];
  window.history.replaceState(null, '', '/admin/inbox/42');
  render(<App />);
  expect((await screen.findByRole('heading', { level: 1 })).textContent).toBe('#42Question title 42');
  expect(door.calls[0].arguments).toEqual({ id: 42 });
});

test('a visitor who is signed out returns to the exact Issue address, query included', () => {
  window.history.replaceState(null, '', '/admin/inbox/42?x=1');
  const toLogin = signInPath();
  expect(toLogin).toBe('/login?returnTo=%2Fadmin%2Finbox%2F42%3Fx%3D1');
  expect(returnTarget(toLogin.slice('/login'.length))).toBe('/admin/inbox/42?x=1');
  window.history.replaceState(null, '', '/admin/inbox/answer');
  expect(returnTarget(signInPath().slice('/login'.length))).toBe('/admin/inbox/answer');
});
