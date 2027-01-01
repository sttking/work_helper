import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { returnTarget, SignInScreen } from '../auth/SignInScreen';
import { forgetToken, signInPath } from '../auth/token';
import { SecretCardScreen } from './SecretCardScreen';

// invariant — a signed-out person who opens the link goes through sign-in and comes back to the very same address, the card
// token in its query included, and never to a place off this origin.

const PAGE = '/quvi-bot/secret-card';
const TOKEN = 'eyJqIjoiMSJ9.tag_-x';
const HERE = `${PAGE}?card=${TOKEN}`;
const assign = vi.fn();

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

beforeEach(() => {
  forgetToken();
  vi.stubGlobal('location', { ...window.location, assign, pathname: PAGE, search: `?card=${TOKEN}` });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  assign.mockReset();
});

test('the sign-in address carries this page\'s path and query, and the sign-in screen sends the person back to exactly it', () => {
  expect(signInPath()).toBe(`/login?returnTo=${encodeURIComponent(HERE)}`);
  expect(returnTarget(new URL(signInPath(), 'http://x').search)).toBe(HERE);
});

test('a link met before signing in goes to sign in and shows no refusal, then comes back with the token after the password step', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => json({ code: 'auth.required' }, 401)));
  render(<SecretCardScreen />);
  await waitFor(() => expect(assign).toHaveBeenCalledWith(`/login?returnTo=${encodeURIComponent(HERE)}`));
  // No refusal sentence flashes under the redirect.
  expect(screen.queryByRole('status')?.textContent ?? '').not.toMatch(/cannot be opened|already answered/);
  cleanup();

  const login = assign.mock.calls[0][0] as string;
  assign.mockReset();
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/login', search: login.slice('/login'.length) });
  vi.stubGlobal('fetch', vi.fn(async (url: string) => (url === '/api/auth/options'
    ? json({ passwordLogin: true, signup: false, idpName: 'Acme SSO' })
    : json({ status: 'signedIn' }))));
  render(<SignInScreen />);
  // The single-sign-on link and the password step both come back to the same address.
  expect((await screen.findByTestId('idp')).getAttribute('href')).toBe(`/api/auth/idp/start?returnTo=${encodeURIComponent(HERE)}`);
  fireEvent.change(screen.getByLabelText('ID'), { target: { value: 'ada' } });
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'secret-pw' } });
  fireEvent.submit(screen.getByTestId('form-password'));
  await waitFor(() => expect(assign).toHaveBeenCalledWith(HERE));
});

test('a return address off this origin is dropped even when it carries a card query', () => {
  for (const to of ['//evil.example/quvi-bot/secret-card?card=x', 'https://evil.example/quvi-bot/secret-card?card=x', '/\\evil.example?card=x']) {
    expect(returnTarget(`?returnTo=${encodeURIComponent(to)}`), to).toBe('/');
  }
});
