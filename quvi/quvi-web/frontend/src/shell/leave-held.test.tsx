// invariant — a move the person makes asks before it drops what a screen says it holds unsaved, once and before anything is sent; the
// browser asks for a reload.
// Rule: UX-I24
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeAll, beforeEach, expect, test, vi } from 'vitest';
import { askBeforeUnload, useHoldsUnsent } from '../desktop/unsent';
import { hold } from '../screen/places';
import { goBack, navigate, setLeaveGuard, swapOnLinkClick } from './router';
import { Shell } from './Shell';

const goToSignIn = vi.hoisted(() => vi.fn());
vi.mock('../auth/token', async (load) => ({ ...await load<object>(), goToSignIn }));

function Holder({ held }: { held: boolean }) { useHoldsUnsent(held, true); return <a href="/settings">settings</a>; }
const path = () => window.location.pathname;
const asked = () => screen.queryByRole('alertdialog');
const answer = async (name: string) => {
  fireEvent.click(screen.getByRole('button', { name }));
  await waitFor(() => expect(asked()).toBeNull());
};
const unload = () => {
  const e = new Event('beforeunload', { cancelable: true });
  window.dispatchEvent(e);
  return e.defaultPrevented;
};

beforeAll(askBeforeUnload);
beforeEach(() => { window.history.replaceState(null, '', '/messages/new'); });
afterEach(() => {
  cleanup();
  setLeaveGuard(null);
  vi.unstubAllGlobals();
});

test('a link, a move and a step back ask first, and only an agreed one goes', async () => {
  document.addEventListener('click', swapOnLinkClick);
  const back = vi.spyOn(window.history, 'back').mockImplementation(() => undefined);
  render(<Holder held />);
  fireEvent.click(screen.getByText('settings'));
  expect(path()).toBe('/messages/new');
  await answer('Stay');
  expect(path()).toBe('/messages/new');
  expect(goBack()).toBe(false);
  await answer('Stay');
  expect(back).not.toHaveBeenCalled();
  expect(navigate('/apps')).toBe(false);
  await answer('Discard and continue');
  expect(path()).toBe('/apps');
  back.mockRestore();
  document.removeEventListener('click', swapOnLinkClick);
});

test('nothing held, the same screen under another query, and a screen moving on by itself are not asked about', () => {
  const { rerender } = render(<Holder held={false} />);
  expect(navigate('/messages/new?a=1')).toBe(true);
  rerender(<Holder held />);
  expect(navigate('/messages/new?a=2')).toBe(true);
  expect(navigate('/messages/r1', true)).toBe(true);
  expect(path()).toBe('/messages/r1');
});

test('a move the voice made and the person agreed to is not asked about again', async () => {
  render(<Holder held />);
  expect(hold(() => navigate('/apps'))).toEqual({ kind: 'asks' });
  await answer('Discard and continue');
  expect(asked()).toBeNull();
  expect(path()).toBe('/apps');
});

test('the browser asks before a reload only while something is held', () => {
  const { rerender } = render(<Holder held />);
  expect(unload()).toBe(true);
  rerender(<Holder held={false} />);
  expect(unload()).toBe(false);
});

test('signing out asks before the server is told, and the browser does not ask again', async () => {
  const sent: string[] = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    sent.push(url);
    return new Response(JSON.stringify(url === '/api/sessions' ? { items: [] } : {}), { status: 200 });
  }));
  render(<Shell path="/messages/new" title="" apps={[]}><Holder held /></Shell>);
  fireEvent.click(screen.getByTestId('sign-out'));
  await answer('Stay');
  expect(sent).not.toContain('/api/auth/logout');
  fireEvent.click(screen.getByTestId('sign-out'));
  await act(() => answer('Discard and continue'));
  await waitFor(() => expect(goToSignIn).toHaveBeenCalledWith(true));
  expect(sent).toContain('/api/auth/logout');
  expect(unload()).toBe(false);
});
