// invariant — Agent settings holds only the models and the Claude and Codex accounts, and a person who may change neither is
// sent to the conversation.
// Rule: QRG-I8
import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SettingsScreen } from './SettingsScreen';

beforeEach(() => {
  window.history.replaceState(null, '', '/settings');
  vi.stubGlobal('fetch', vi.fn(async () => new Response('{}', { status: 403 })));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

test('every admin action gets no more than the two tabs', () => {
  render(<SettingsScreen actions={['llm.configure', 'claudeAccounts.manage', 'branding.configure', 'idp.configure', 'mcpServers.manage']} />);
  expect(screen.getAllByRole('tab').map((tab) => tab.getAttribute('data-testid'))).toEqual(['settings-tab-llm', 'settings-tab-claudeAccounts']);
});

test('the title stands once, and one permission alone gets its panel with no tabs', () => {
  render(<SettingsScreen actions={['claudeAccounts.manage']} />);
  expect(screen.getAllByRole('heading', { level: 1 }).map((h) => h.textContent)).toEqual(['Agent settings']);
  expect(screen.queryByRole('tab')).toBeNull();
  expect(screen.getByTestId('settings-claude-accounts')).toBeTruthy();
});

test('the address opens the accounts tab', () => {
  window.history.replaceState(null, '', '/settings#claudeAccounts');
  render(<SettingsScreen actions={['llm.configure', 'claudeAccounts.manage']} />);
  expect(screen.getByTestId('settings-tab-claudeAccounts').getAttribute('aria-selected')).toBe('true');
  expect(screen.getByTestId('settings-claude-accounts')).toBeTruthy();
});

test('without either permission there is nothing to set here', () => {
  render(<SettingsScreen actions={['branding.configure']} />);
  expect(screen.getByTestId('settings-none')).toBeTruthy();
  expect(screen.queryByRole('tab')).toBeNull();
});
