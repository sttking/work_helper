/** The sign-in steps and the consent screen's calls. Errors carry the agent's `code`; the screen picks the words. */

export class AuthError extends Error {
  constructor(readonly code: string, readonly location?: string) {
    super(code);
  }
}

export type StepStatus = 'signedIn' | 'secondFactor' | 'enrollSecondFactor' | 'changePassword';
export interface Step {
  status: StepStatus;
  ticket?: string;
  recoveryCodes?: string[];
}
export interface Options {
  passwordLogin: boolean;
  signup: boolean;
  idpName?: string;
}
export interface Enrollment {
  secret: string;
  otpauthUri: string;
  ticket: string;
}
export interface ConsentRequest {
  clientName: string;
  redirectUri: string;
  resource: string;
}

async function call<T>(path: string, body?: unknown, method = 'POST'): Promise<T> {
  const res = await fetch(path, {
    method,
    headers: body === undefined ? undefined : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  const json = (text === '' ? {} : JSON.parse(text)) as Record<string, unknown>;
  if (!res.ok) {
    throw new AuthError(typeof json.code === 'string' ? json.code : `http.${res.status}`,
      typeof json.location === 'string' ? json.location : undefined);
  }
  return json as T;
}

/** Where a page goes to sign in at the deployment's identity provider; `returnTo` is a path on this origin. */
export const idpStart = (returnTo: string) => `/api/auth/idp/start?returnTo=${encodeURIComponent(returnTo)}`;

export const options = () => call<Options>('/api/auth/options', undefined, 'GET');
export const login = (loginId: string, password: string) => call<Step>('/api/auth/login', { loginId, password });
export const secondFactor = (ticket: string, code: string) => call<Step>('/api/auth/second-factor', { ticket, code });
export const beginEnrollment = (ticket?: string) => call<Enrollment>('/api/auth/second-factor/enroll', { ticket });
export const confirmEnrollment = (ticket: string, code: string) =>
  call<Step>('/api/auth/second-factor/enroll/confirm', { ticket, code });
export const changePassword = (ticket: string, password: string) => call<Step>('/api/auth/password', { ticket, password });
/**
 * Sends the sign-out once. True when the agent received it — whatever it answered; false when it never got there (no
 * connection, or the front's 502–504), and the sign-in session is still alive.
 */
export async function logout(): Promise<boolean> {
  try {
    const res = await fetch('/api/auth/logout', { method: 'POST' });
    return res.status < 502 || res.status > 504;
  } catch {
    return false;
  }
}
export const signup = (signupCode: string, loginId: string, name: string, password: string) =>
  call<unknown>('/api/auth/signup', { signupCode, loginId, name, password });

export interface SignedIn {
  loginId: string;
  name: string | null;
}

/** The account signed in to this browser, for the consent screen to name; null when it cannot be read. */
export async function signedInAccount(): Promise<SignedIn | null> {
  try {
    const me = await call<{ loginId?: unknown; name?: unknown }>('/api/auth/account', undefined, 'GET');
    if (typeof me.loginId !== 'string') return null;
    const name = typeof me.name === 'string' ? me.name.trim() : '';
    return { loginId: me.loginId, name: name === '' || name === me.loginId ? null : name };
  } catch {
    return null;
  }
}

export function consentRequest(params: URLSearchParams): Promise<ConsentRequest> {
  return call<ConsentRequest>(`/api/oauth/authorize/request?${params.toString()}`, undefined, 'GET');
}

export function decide(approve: boolean, params: URLSearchParams): Promise<{ location: string }> {
  return call('/api/oauth/authorize/decision', { approve, params: Object.fromEntries(params.entries()) });
}
