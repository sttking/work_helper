// invariant — the chat screen answers the shell's shortcuts with their default keys: Alt+N a new conversation, `/` the
// work pane's search. A key with no Ctrl, Alt or ⌘ is not a shortcut while text is being typed.
import { cleanup, fireEvent, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SEARCH_WORK, useShellShortcuts } from './shortcuts';

function Screen() {
  useShellShortcuts();
  return <textarea aria-label="Message" />;
}

let heard: string[];
const hear = (e: Event) => heard.push(e.type);

beforeEach(() => {
  heard = [];
  window.history.replaceState(null, '', '/session/abc');
  window.addEventListener(SEARCH_WORK, hear);
});
afterEach(() => {
  cleanup();
  window.removeEventListener(SEARCH_WORK, hear);
});

test('Alt+N opens a new conversation, read by key position so a Mac Option+N works too', () => {
  const { getByLabelText } = render(<Screen />);
  fireEvent.keyDown(getByLabelText('Message'), { key: '˜', code: 'KeyN', altKey: true });
  expect(window.location.pathname).toBe('/new');
});

test('/ asks the shell for the work pane\'s search, but not while typing', () => {
  const { getByLabelText } = render(<Screen />);
  fireEvent.keyDown(getByLabelText('Message'), { key: '/', code: 'Slash' });
  expect(heard).toEqual([]);
  fireEvent.keyDown(document.body, { key: '/', code: 'Slash' });
  expect(heard).toEqual([SEARCH_WORK]);
});

test('an IME composition never fires one', () => {
  render(<Screen />);
  fireEvent.keyDown(document.body, { key: '/', code: 'Slash', isComposing: true });
  fireEvent.keyDown(document.body, { key: 'n', code: 'KeyN', altKey: true, isComposing: true });
  expect(heard).toEqual([]);
  expect(window.location.pathname).toBe('/session/abc');
  vi.restoreAllMocks();
});
