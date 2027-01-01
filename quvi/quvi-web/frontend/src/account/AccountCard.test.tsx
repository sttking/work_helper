// invariant — what only the person can do is a card in the conversation whose form goes with the sign-in session (never the
// access token), and only a successful call of the card tool draws one.
// Rule: PID-I30
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { t } from '../i18n';
import { endFind, find } from '../screen/find';
import { drawsAll } from '../screen/find.fixture';
import type { ToolCallEntry } from '../session/types';
import { AccountCard, accountItemOf } from './AccountCard';

let calls: { url: string; body?: unknown; auth: string | null }[] = [];
let account: Record<string, unknown>;

beforeEach(() => {
  calls = [];
  account = {
    loginId: 'ada', name: 'Ada', passwordSignIn: true, authenticator: { enabled: false, requiredByPolicy: false, recoveryCodesLeft: 0 },
    adminActions: [], universeIds: [7, 8], defaultUniverseId: 7,
  };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    const body = typeof init.body === 'string' ? JSON.parse(init.body) : undefined;
    calls.push({ url, body, auth: new Headers(init.headers).get('Authorization') });
    if (url === '/api/auth/account/default-universe') {
      account = { ...account, defaultUniverseId: (body as { universeId: number }).universeId };
      return new Response(null, { status: 204 });
    }
    return new Response(JSON.stringify(url === '/api/auth/account' ? account : {}), { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const call = (over: Partial<ToolCallEntry>): ToolCallEntry =>
  ({ type: 'toolCall', id: 't1', name: 'OpenAccountCard', state: 'ok', input: '{"item":"password"}', ...over });

test('a card is drawn only for a successful call of the card tool with a known item', () => {
  expect(accountItemOf(call({}))).toBe('password');
  expect(accountItemOf(call({ name: 'mcp__relay__OpenAccountCard' }))).toBe('password');
  expect(accountItemOf(call({ state: 'run' }))).toBeNull();
  expect(accountItemOf(call({ state: 'fail' }))).toBeNull();
  expect(accountItemOf(call({ name: 'ReadSettings' }))).toBeNull();
  expect(accountItemOf(call({ input: '{"item":"other"}' }))).toBeNull();
});

test('the default Universe is chosen on the card with the sign-in session', async () => {
  render(<AccountCard item="default-universe" />);
  const field = await screen.findByTestId('settings-universe') as HTMLSelectElement;
  fireEvent.change(field, { target: { value: '8' } });
  await waitFor(() => expect(calls.some((c) => c.url === '/api/auth/account/default-universe')).toBe(true));
  const sent = calls.find((c) => c.url === '/api/auth/account/default-universe')!;
  expect(sent.body).toEqual({ universeId: 8 });
  expect(sent.auth).toBeNull();
});

test('an account that cannot be read is not said to be unsaved', async () => {
  vi.stubGlobal('fetch', vi.fn(async () => new Response('{"code":"http.500"}', { status: 500 })));
  render(<AccountCard item="password" />);
  expect(await screen.findByText((text) => text.includes(t('settings.error.load')))).toBeTruthy();
  expect(screen.queryByText((text) => text.includes(t('settings.error.other')))).toBeNull();
});

test('an account of the sign-in provider is told it has no password here', async () => {
  account = { ...account, passwordSignIn: false };
  render(<AccountCard item="password" />);
  await screen.findByTestId('account-card-password');
  await waitFor(() => expect(calls.length).toBeGreaterThan(0));
  expect(screen.queryByTestId('password-toggle')).toBeNull();
});

// Rule: QAP-C39
test('neither the recovery codes nor the key of the second factor is found on the screen or told beside a find', async () => {
  drawsAll();
  const plain = globalThis.fetch;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/auth/second-factor/enroll') return new Response(JSON.stringify({ secret: 'JBSWY3DP', otpauthUri: 'otpauth://totp/x?secret=JBSWY3DP', ticket: 't-2' }));
    if (url === '/api/auth/second-factor/enroll/confirm') return new Response(JSON.stringify({ status: 'signedIn', recoveryCodes: ['aaaa-1111', 'bbbb-2222'] }));
    return plain(url, init);
  }));
  render(<main><AccountCard item="second-factor" /></main>);
  fireEvent.click(await screen.findByTestId('factor-toggle'));
  fireEvent.click(await screen.findByTestId('factor-start'));
  await screen.findByTestId('enroll-secret');
  expect((await find('JBSWY3DP')).kind).toBe('none');
  fireEvent.change(screen.getByTestId('factor-code-enroll'), { target: { value: '123456' } });
  fireEvent.submit(screen.getByTestId('factor-code-enroll').closest('form')!);
  await screen.findByTestId('recovery-codes');
  expect((await find('aaaa-1111')).kind).toBe('none');
  const beside = await find(t('settings.secondFactor.codesTitle'));
  expect(beside.kind === 'ok' && beside.found.line).toBe(t('settings.secondFactor.codesTitle'));
  await endFind();
});
