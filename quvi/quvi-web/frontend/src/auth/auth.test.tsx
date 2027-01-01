import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { ConsentScreen } from './ConsentScreen';
import { sessionClock } from '../personal/sessionClock';
import { SignInScreen, returnTarget } from './SignInScreen';
import { authFetch, forgetToken } from './token';

const assign = vi.fn();
let routes: Record<string, (init?: RequestInit) => Response>;
let calls: { url: string; init?: RequestInit }[];

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

beforeEach(() => {
  calls = [];
  routes = {};
  forgetToken();
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/', search: '' });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, init });
    const route = Object.keys(routes).find((r) => url.startsWith(r));
    return route ? routes[route](init) : json({}, 404);
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  assign.mockReset();
});

test('a sign-in returns only to a path on this origin', () => {
  expect(returnTarget('?returnTo=%2Fsession%2Fc1')).toBe('/session/c1');
  expect(returnTarget('?returnTo=%2F%2Fevil.example')).toBe('/');
  expect(returnTarget('?returnTo=https%3A%2F%2Fevil.example')).toBe('/');
  expect(returnTarget('')).toBe('/');
});

test('a password, then the second factor, then the screen the person came from', async () => {
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/login', search: '?returnTo=%2Fsession%2Fc9' });
  routes['/api/auth/options'] = () => json({ passwordLogin: true, signup: false, idpName: 'Acme SSO' });
  routes['/api/auth/login'] = () => json({ status: 'secondFactor', ticket: 't-1' });
  routes['/api/auth/second-factor'] = (init) =>
    JSON.parse(String(init?.body)).code === '123456' ? json({ status: 'signedIn' }) : json({ code: 'auth.invalidSecondFactor' }, 401);
  render(<SignInScreen />);

  expect((await screen.findByTestId('idp')).getAttribute('href')).toBe('/api/auth/idp/start?returnTo=%2Fsession%2Fc9');
  fireEvent.change(screen.getByLabelText('ID'), { target: { value: 'ada' } });
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'secret-pw' } });
  fireEvent.submit(screen.getByTestId('form-password'));
  await screen.findByTestId('auth-secondFactor');

  fireEvent.change(screen.getByLabelText('Verification code or recovery code'), { target: { value: '000000' } });
  fireEvent.submit(screen.getByTestId('form-secondFactor'));
  expect((await screen.findByRole('alert')).textContent).toBe('The verification code is not valid.');

  fireEvent.change(screen.getByLabelText('Verification code or recovery code'), { target: { value: '123456' } });
  fireEvent.submit(screen.getByTestId('form-secondFactor'));
  await waitFor(() => expect(assign).toHaveBeenCalledWith('/session/c9'));
  expect(JSON.parse(String(calls.find((c) => c.url === '/api/auth/second-factor')?.init?.body)).ticket).toBe('t-1');
});

test('the agent is called with the access token the sign-in session gives, and a lost session goes to sign in', async () => {
  routes['/api/auth/token'] = () => json({ accessToken: 'tok-1', expiresIn: 300 });
  routes['/api/sessions'] = (init) =>
    new Headers(init?.headers).get('Authorization') === 'Bearer tok-1' ? json({ items: [] }) : json({}, 401);

  expect((await authFetch('/api/sessions')).status).toBe(200);
  expect(assign).not.toHaveBeenCalled();

  routes['/api/sessions'] = () => json({ code: 'auth.required' }, 401);
  routes['/api/auth/token'] = () => json({ code: 'auth.required' }, 401);
  expect((await authFetch('/api/sessions')).status).toBe(401);
  expect(assign).toHaveBeenCalledWith('/login?returnTo=%2F');
});

test('consent goes back to the client only through the address the agent gives', async () => {
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/oauth/authorize', search: '?client_id=c1&state=s' });
  routes['/api/oauth/authorize/request'] = () => json({ clientName: 'Desk client', redirectUri: 'http://127.0.0.1:7/cb', resource: 'https://data.example/mcp' });
  routes['/api/auth/account'] = () => json({ loginId: 'ada', name: 'Ada' });
  routes['/api/oauth/authorize/decision'] = (init) => {
    const body = JSON.parse(String(init?.body));
    return json({ location: body.approve ? 'http://127.0.0.1:7/cb?code=x&state=s' : 'http://127.0.0.1:7/cb?error=access_denied' });
  };
  render(<ConsentScreen />);

  expect(await screen.findByText('Desk client wants to use QUVI')).toBeTruthy();
  expect(screen.getByText('It will act as this account. It sees the same data and can do the same things this account can in QUVI.')).toBeTruthy();
  expect(screen.getByText('Returns to: http://127.0.0.1:7/cb')).toBeTruthy();
  fireEvent.click(screen.getByText('Allow'));
  await waitFor(() => expect(assign).toHaveBeenCalledWith('http://127.0.0.1:7/cb?code=x&state=s'));
  expect(JSON.parse(String(calls.find((c) => c.url.startsWith('/api/oauth/authorize/decision'))?.init?.body)).params)
    .toEqual({ client_id: 'c1', state: 's' });
});

test('consent names the account it is given by, and another one can sign in without losing the request', async () => {
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/oauth/authorize', search: '?client_id=c1' });
  routes['/api/oauth/authorize/request'] = () => json({ clientName: 'Desk client', redirectUri: 'http://127.0.0.1:7/cb', resource: 'https://data.example/mcp' });
  routes['/api/auth/account'] = () => json({ loginId: 'ada', name: 'Ada Kim' });
  routes['/api/auth/logout'] = () => json({}, 503);
  // The clock is one per document: really ending it here would leave the later tests signed out.
  const tellOtherTabs = vi.spyOn(sessionClock, 'markSignedOut').mockImplementation(() => {});
  render(<ConsentScreen />);

  const account = await screen.findByTestId('consent-account');
  expect(account.textContent).toContain('ada');
  expect(account.textContent).toContain('Ada Kim');
  fireEvent.click(screen.getByTestId('consent-switch'));
  expect((await screen.findByRole('alert')).textContent).toBe('Could not sign out. Try again in a moment.');
  expect(assign).not.toHaveBeenCalled();
  expect(tellOtherTabs).not.toHaveBeenCalled();

  routes['/api/auth/logout'] = () => json({});
  fireEvent.click(screen.getByTestId('consent-switch'));
  await waitFor(() => expect(assign).toHaveBeenCalledWith('/login?returnTo=%2Foauth%2Fauthorize%3Fclient_id%3Dc1&logout=1'));
  expect(tellOtherTabs).toHaveBeenCalledTimes(1);
  expect(calls.some((c) => c.url.startsWith('/api/oauth/authorize/decision'))).toBe(false);
  tellOtherTabs.mockRestore();
});

test('consent asked before signing in sends the person to sign in and back', async () => {
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/oauth/authorize', search: '?client_id=c1' });
  routes['/api/oauth/authorize/request'] = () => json({ code: 'auth.required' }, 401);
  render(<ConsentScreen />);

  await waitFor(() => expect(assign).toHaveBeenCalledWith('/login?returnTo=%2Foauth%2Fauthorize%3Fclient_id%3Dc1'));
});

test('an unknown reason in the address is not drawn — only a known code becomes words', async () => {
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/login', search: '?error=Call%20000-0000' });
  routes['/api/auth/options'] = () => json({ passwordLogin: true, signup: false });
  render(<SignInScreen />);
  expect((await screen.findByRole('alert')).textContent).toBe('An error occurred on the authentication server. Try again in a moment.');
  cleanup();

  vi.stubGlobal('location', { ...window.location, assign, pathname: '/login', search: '?error=auth.accountUnavailable' });
  render(<SignInScreen />);
  expect((await screen.findByRole('alert')).textContent).toBe('This account has expired or been revoked. Contact your administrator.');
  cleanup();

  vi.stubGlobal('location', { ...window.location, assign, pathname: '/login', search: '?error=auth.idpDomainNotAllowed' });
  render(<SignInScreen />);
  expect((await screen.findByRole('alert')).textContent).toContain('Sign in with your company account');
});

test('the sign-in links to signup only where signup is open, and a closed /signup is the sign-in', async () => {
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/login', search: '?returnTo=%2Fsession%2Fc2' });
  routes['/api/auth/options'] = () => json({ passwordLogin: true, signup: true });
  render(<SignInScreen />);
  expect((await screen.findByTestId('signup-link')).getAttribute('href')).toBe('/signup?returnTo=%2Fsession%2Fc2');
  cleanup();

  routes['/api/auth/options'] = () => json({ passwordLogin: true, signup: false });
  render(<SignInScreen start="signup" />);
  await screen.findByTestId('auth-password');
  expect(screen.queryByTestId('signup-link')).toBeNull();
});

test('signup holds the button until the values would pass, then signs the new account in through the same steps', async () => {
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/signup', search: '?code=INV-1',
    href: 'http://localhost:3000/signup?code=INV-1' });
  routes['/api/auth/options'] = () => json({ passwordLogin: true, signup: true });
  routes['/api/auth/signup'] = () => new Response(null, { status: 204 });
  routes['/api/auth/login'] = () => json({ status: 'signedIn' });
  const replace = vi.spyOn(window.history, 'replaceState');
  render(<SignInScreen start="signup" />);

  // The invite link's code fills the field and leaves the address.
  expect((screen.getByLabelText('Signup Code') as HTMLInputElement).value).toBe('INV-1');
  expect(screen.getByText('Filled in with the code from your invite link')).toBeTruthy();
  expect(replace).toHaveBeenCalledWith(null, '', '/signup');

  const submit = screen.getByTestId('signup-submit') as HTMLButtonElement;
  fireEvent.change(screen.getByLabelText('ID'), { target: { value: 'ad!' } });
  expect(screen.getByText('Only letters, digits and . _ - @ can be used')).toBeTruthy();
  fireEvent.change(screen.getByLabelText('ID'), { target: { value: 'ada@acme' } });
  expect(screen.getByText('This format can be used')).toBeTruthy();
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'short' } });
  expect(screen.getByText('Must be at least 8 characters (now 5)')).toBeTruthy();
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'Secret-pw1' } });
  fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'Secret-pw2' } });
  expect(screen.getByText('The passwords do not match')).toBeTruthy();
  expect(submit.disabled).toBe(true);
  fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'Secret-pw1' } });
  expect(submit.disabled).toBe(false);

  fireEvent.click(submit);
  await waitFor(() => expect(assign).toHaveBeenCalledWith('/'));
  // An empty name is the id, as on web_quvi; quring asks for one.
  expect(JSON.parse(String(calls.find((c) => c.url === '/api/auth/signup')?.init?.body)))
    .toEqual({ signupCode: 'INV-1', loginId: 'ada@acme', name: 'ada@acme', password: 'Secret-pw1' });
  expect(JSON.parse(String(calls.find((c) => c.url === '/api/auth/login')?.init?.body)))
    .toEqual({ loginId: 'ada@acme', password: 'Secret-pw1' });
});

test('an account made but not signed in goes to the sign-in with the reason, not back to the form', async () => {
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/signup', search: '' });
  routes['/api/auth/options'] = () => json({ passwordLogin: true, signup: true });
  routes['/api/auth/signup'] = () => new Response(null, { status: 204 });
  routes['/api/auth/login'] = () => json({ code: 'auth.paused' }, 429);
  render(<SignInScreen start="signup" />);

  fireEvent.change(screen.getByLabelText('Signup Code'), { target: { value: 'INV-2' } });
  fireEvent.change(screen.getByLabelText('ID'), { target: { value: 'bob' } });
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'secret-pw' } });
  fireEvent.change(screen.getByLabelText('Confirm password'), { target: { value: 'secret-pw' } });
  fireEvent.click(screen.getByTestId('signup-submit'));

  await screen.findByTestId('auth-password');
  expect(screen.getByRole('alert').textContent).toBe('Your account was created. Please log in.');
});

test('recovery codes after enrolment lead to the forced password change when one follows, not out', async () => {
  vi.stubGlobal('location', { ...window.location, assign, pathname: '/login', search: '' });
  routes['/api/auth/options'] = () => json({ passwordLogin: true, signup: false });
  routes['/api/auth/login'] = () => json({ status: 'enrollSecondFactor', ticket: 't-1' });
  routes['/api/auth/second-factor/enroll/confirm'] = () =>
    json({ status: 'changePassword', ticket: 't-3', recoveryCodes: ['aaaa-1111', 'bbbb-2222'] });
  routes['/api/auth/second-factor/enroll'] = () => json({ secret: 'JBSWY3DP', otpauthUri: 'otpauth://totp/x?secret=JBSWY3DP', ticket: 't-2' });
  routes['/api/auth/password'] = (init) =>
    JSON.parse(String(init?.body)).ticket === 't-3' ? json({ status: 'signedIn' }) : json({ code: 'auth.ticketExpired' }, 400);
  render(<SignInScreen />);

  fireEvent.change(await screen.findByLabelText('ID'), { target: { value: 'ada' } });
  fireEvent.change(screen.getByLabelText('Password'), { target: { value: 'secret-pw' } });
  fireEvent.submit(screen.getByTestId('form-password'));
  expect((await screen.findByTestId('enroll-secret')).textContent).toBe('JBSWY3DP');

  fireEvent.change(screen.getByLabelText('Verification code or recovery code'), { target: { value: '123456' } });
  fireEvent.submit(screen.getByTestId('form-enroll'));
  expect((await screen.findByTestId('recovery-codes')).textContent).toBe('aaaa-1111bbbb-2222');
  fireEvent.click(screen.getByText('I saved them. Continue'));

  await screen.findByTestId('auth-changePassword');
  fireEvent.change(screen.getByLabelText('New password (8+ characters)'), { target: { value: 'new-secret-1' } });
  fireEvent.change(screen.getByLabelText('Confirm new password'), { target: { value: 'new-secret-2' } });
  fireEvent.submit(screen.getByTestId('form-changePassword'));
  expect((await screen.findByRole('alert')).textContent).toBe('The new passwords do not match.');
  expect(calls.some((c) => c.url === '/api/auth/password')).toBe(false);

  fireEvent.change(screen.getByLabelText('Confirm new password'), { target: { value: 'new-secret-1' } });
  fireEvent.submit(screen.getByTestId('form-changePassword'));
  await waitFor(() => expect(assign).toHaveBeenCalledWith('/'));
});
