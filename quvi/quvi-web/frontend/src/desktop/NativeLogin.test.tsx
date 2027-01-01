import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { forgetToken } from '../auth/token';
import { NativeLogin } from './NativeLogin';

// invariant — the app's sign-in is handed only a code made for its own challenge, only to the app's address, and an address that
// is not the app's own form hands nothing over. A person who chose the identity provider in the app does not choose again here.
// Rule: SHL-C7

const CHALLENGE = 'A'.repeat(43);
const STATE = 'state-0123456789ab';
let fetched: { url: string; body: string }[] = [];
let answer = new Response(JSON.stringify({ code: 'qnl.code.sig' }), { status: 200 });
let assigned: string[] = [];
let token: () => Response;
let idpName: string | null;

function openedWith(search: string) {
  window.history.replaceState(null, '', `/native/login${search}`);
  render(<NativeLogin />);
}

beforeEach(() => {
  document.documentElement.lang = 'ko';
  fetched = [];
  assigned = [];
  forgetToken();
  idpName = 'Acme SSO';
  token = () => new Response(JSON.stringify({ accessToken: 't', expiresIn: 300 }), { status: 200 });
  answer = new Response(JSON.stringify({ code: 'qnl.code.sig' }), { status: 200 });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/auth/token') return token();
    if (url === '/api/auth/options') return new Response(JSON.stringify({ passwordLogin: true, signup: false, idpName }), { status: 200 });
    fetched.push({ url, body: String(init?.body ?? '') });
    return answer;
  }));
  Object.defineProperty(window, 'location', {
    configurable: true,
    value: { ...window.location, assign: (u: string) => assigned.push(u), get search() { return new URL(document.URL).search; }, pathname: '/native/login' },
  });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('asks for a code with the app\'s challenge and moves on to the app address with it and the app\'s state', async () => {
  openedWith(`?client=desktop&state=${STATE}&challenge=${CHALLENGE}`);
  await waitFor(() => expect(assigned.length).toBe(1));
  expect(fetched).toEqual([{ url: '/api/native/login-code', body: JSON.stringify({ challenge: CHALLENGE }) }]);
  expect(assigned[0]).toBe(`quring://auth?code=qnl.code.sig&state=${STATE}`);
  expect(screen.getByText('앱 열기').getAttribute('href')).toBe(assigned[0]);
});

test('an address that is not the app\'s form asks for nothing and says to start again from the app', async () => {
  openedWith(`?client=web&state=${STATE}&challenge=${CHALLENGE}`);
  await waitFor(() => expect(screen.getByText(/앱 로그인 주소가 올바르지 않습니다/)).toBeTruthy());
  expect(fetched).toEqual([]);
  expect(assigned).toEqual([]);
});

test('a refusal from the server hands nothing over and says so', async () => {
  answer = new Response('{}', { status: 400 });
  openedWith(`?client=desktop&state=${STATE}&challenge=${CHALLENGE}`);
  await waitFor(() => expect(screen.getByText('앱에 로그인을 넘기지 못했습니다')).toBeTruthy());
  expect(assigned).toEqual([]);
});

const HERE = `/native/login?client=desktop&state=${STATE}&challenge=${CHALLENGE}`;
const signedOut = () => {
  token = () => new Response('{}', { status: 401 });
  answer = new Response('{}', { status: 401 });
};

test('a browser with no sign-in goes straight to the provider chosen in the app, and comes back without asking for it again', async () => {
  signedOut();
  openedWith(`${HERE.slice('/native/login'.length)}&via=idp`);
  await waitFor(() => expect(assigned).toEqual([`/api/auth/idp/start?returnTo=${encodeURIComponent(HERE)}`]));
  expect(fetched).toEqual([]);
});

test('a browser signed in already hands the code over at once, whatever was chosen', async () => {
  openedWith(`${HERE.slice('/native/login'.length)}&via=idp`);
  await waitFor(() => expect(assigned).toEqual([`quring://auth?code=qnl.code.sig&state=${STATE}`]));
});

test.each([['nothing chosen', '', 'Acme SSO'], ['a provider the deployment no longer has', '&via=idp', null]])('%s: the sign-in page', async (_, via, name) => {
  signedOut();
  idpName = name;
  openedWith(`${HERE.slice('/native/login'.length)}${via}`);
  await waitFor(() => expect(assigned).toEqual([`/login?returnTo=${encodeURIComponent(HERE + via)}`]));
});
