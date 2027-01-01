import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { setPersonalPrefs, prefsUnread } from '../personal/prefs';
import { draftOf, writeDraft } from '../session/chat/drafts';
import type { SettingsResponse } from '../settings/api';
import { resetSessionNews, setSessionNews } from './home';
import { MySettings } from './MySettings';

// invariant — the name on the sidebar's foot shows the person's settings as they are now, and changes none of them itself: a
// press on Change only begins the request in the conversation's input.

const applied = { language: 'en', theme: 'light', timeDisplay: 'absolute', clock: '24h', timeZone: 'Asia/Seoul', defaultChat: 'on' };
let answers: Record<string, unknown>;
let asked: { url: string; method: string }[];

beforeEach(() => {
  asked = [];
  answers = {
    '/api/settings': { settings: {}, applied },
    '/api/sessions/to-check': { items: [], quietHours: { from: Date.UTC(2027, 0, 4, 13), to: Date.UTC(2027, 0, 4, 23) } },
    '/api/llm/models': { models: [{ id: 'm1', name: 'model-a' }], mine: 'm1' },
    '/api/auth/account': { loginId: 'user1', name: 'user1', passwordSignIn: true, authenticator: { enabled: true, requiredByPolicy: false, recoveryCodesLeft: 8 }, adminActions: [] },
  };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    asked.push({ url, method: init?.method ?? 'GET' });
    return url in answers ? new Response(JSON.stringify(answers[url]), { status: 200 }) : new Response('{}', { status: 500 });
  }));
  setPersonalPrefs({ settings: {}, applied } as unknown as SettingsResponse);
  setSessionNews({ defaultChatId: 'c1', defaultChatUnread: false, workUnread: false });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  prefsUnread();
  resetSessionNews();
  writeDraft('c1', '');
  window.history.replaceState(null, '', '/');
});

const onAsk = vi.fn();
function opened() {
  render(<MySettings userId="user1" folded={false} onAsk={onAsk} />);
  fireEvent.click(screen.getByTestId('my-settings-toggle'));
}
const value = async (key: string) => (await screen.findByTestId(`my-settings-${key}`)).querySelector('dd')!.textContent;

test('a press on the name shows what is in force', async () => {
  opened();
  expect(await value('language')).toBe('English');
  expect(await value('time-zone')).toBe('Asia/Seoul');
  expect(await value('quiet-hours')).toMatch(/^\d\d:\d\d – \d\d:\d\d$/);
  expect(await value('model')).toBe('model-a');
  expect(await value('second-factor')).toBe('On');
});

test('Change begins the request in the conversation with the agent and writes nothing to the server', async () => {
  opened();
  fireEvent.click((await screen.findByTestId('my-settings-language')).querySelector('button')!);

  expect(draftOf('c1')).toBe('Change my screen language. To: ');
  expect(window.location.pathname).toBe('/session/c1');
  expect(onAsk).toHaveBeenCalled();
  expect(screen.getByTestId('my-settings').hidden).toBe(true);
  // The access token is fetched with a POST of its own.
  expect(asked.filter((a) => a.method !== 'GET' && a.url !== '/api/auth/token')).toEqual([]);
});

test('a setting that could not be read says so instead of passing for not chosen', async () => {
  delete answers['/api/llm/models'];
  delete answers['/api/sessions/to-check'];
  opened();
  expect(await value('model')).toBe('Could not be read');
  expect(await value('quiet-hours')).toBe('Could not be read');
  expect(await value('language')).toBe('English');
});

test('an account signed in through the IdP has no second factor row', async () => {
  answers['/api/auth/account'] = { ...(answers['/api/auth/account'] as object), passwordSignIn: false };
  opened();
  await screen.findByTestId('my-settings-language');
  expect(screen.queryByTestId('my-settings-second-factor')).toBeNull();
});

test('Escape and a press outside close it', () => {
  opened();
  const panel = screen.getByTestId('my-settings');
  expect(panel.hidden).toBe(false);
  fireEvent.keyDown(panel, { key: 'Escape' });
  expect(panel.hidden).toBe(true);

  fireEvent.click(screen.getByTestId('my-settings-toggle'));
  fireEvent.mouseDown(document.body);
  expect(panel.hidden).toBe(true);
});
