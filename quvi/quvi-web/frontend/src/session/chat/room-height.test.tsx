import { cleanup, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { MessagesScreen } from '../../messages/MessagesScreen';
import { detail, roomServer, type RoomServer } from '../../messages/testRooms';
import { SessionScreen } from '../SessionScreen';
import { forgetScreenTexts } from './screenText';

// invariant — the message box stands at one height in a conversation with an agent and in a room: what stands under it in the
// conversation takes the same room in the room, unseen, whichever Universe's words those are.

const WORDS: Record<string, string> = { '/api/screen-text?universeId=2': 'Check the ledger.\nThen ask the finance team.', '/api/screen-text': 'The default words.' };
let server: RoomServer;

beforeEach(() => {
  forgetScreenTexts();
  server = roomServer();
  server.detail = detail();
  server.answer = (path) => {
    if (path === '/api/sessions/c1') return Response.json({ universeId: 2 });
    if (path in WORDS) return Response.json({ texts: { footnote: { en: WORDS[path] } } });
    if (path.startsWith('/api/custom-context')) {
      return Response.json({ personalEnabled: true, personalLoads: true, personal: [{ id: '1', owner: 'PERSON', kind: 'MEMORY', name: 'my-rule', on: true }] });
    }
    return undefined;
  };
});
afterEach(() => { cleanup(); vi.unstubAllGlobals(); });

const footnote = () => document.querySelector<HTMLElement>('.question-footnote')!;
const context = () => document.querySelector<HTMLElement>('.my-context-status');
const openRoom = async () => {
  render(<MessagesScreen path="/messages/r1" me="ada" />);
  await screen.findByRole('heading', { name: 'Plans' });
};

test('a room opened first keeps one line for my context before it is read, and shows no offer to add one', async () => {
  const answer = server.answer!;
  server.answer = (path) => (path.startsWith('/api/custom-context') ? Response.json({ personalEnabled: true, personalLoads: true }) : answer(path));
  await openRoom();
  expect(context()?.dataset.blank).toBe('true');
  await waitFor(() => expect(footnote().textContent).toBe('The default words.'));
  expect(context()?.dataset.blank).toBe('true');
  expect(screen.queryByTestId('my-context-status')).toBeNull();
});

test('a room opened first keeps the room of the default words and of my context, without showing them', async () => {
  await openRoom();
  await waitFor(() => expect(footnote().textContent).toBe('The default words.'));
  await waitFor(() => expect(context()?.textContent).toContain('my-rule'));
  expect(footnote().dataset.blank).toBe('true');
  expect(context()!.dataset.blank).toBe('true');
});

test('a room keeps what the conversation showed, and the conversation opened again keeps it until its own is read', async () => {
  const { unmount } = render(<SessionScreen id="c1" />);
  await waitFor(() => expect(footnote().textContent).toBe(WORDS['/api/screen-text?universeId=2']));
  await screen.findByTestId('my-context-status');
  expect(footnote().dataset.blank).toBeUndefined();
  unmount();

  await openRoom();
  expect(footnote().textContent).toBe(WORDS['/api/screen-text?universeId=2']);
  expect(footnote().dataset.blank).toBe('true');
  expect(context()?.textContent).toContain('my-rule');
  cleanup();

  render(<SessionScreen id="c1" />);
  expect(footnote().textContent).toBe(WORDS['/api/screen-text?universeId=2']);
  expect(context()?.textContent).toContain('my-rule');
  await waitFor(() => expect(footnote().dataset.blank).toBeUndefined());
  expect(await screen.findByTestId('my-context-status')).toBeTruthy();
});
