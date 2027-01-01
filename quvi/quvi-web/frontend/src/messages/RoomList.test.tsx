import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { shownNow } from '../screen/hands';
import { wordsInView } from '../screen/words';
import type { Room } from './api';
import { MessagesScreen } from './MessagesScreen';
import { roomServer, type RoomServer } from './testRooms';

// boundary — the list of rooms: who said the last words is said in a room of several and left out in a 1:1, one's own words say
// so, a room is unread for words or for an answer one asked for, and what was found leads to the room at those words.
// Rule: MSG-C1, MSG-I2, MSG-I17, MSG-I19

let server: RoomServer;
beforeEach(() => {
  server = roomServer();
  window.history.replaceState(null, '', '/messages');
});
afterEach(() => {
  cleanup();
  document.body.innerHTML = '';
  vi.unstubAllGlobals();
});

const room = (id: string, over: Partial<Room>): Room => ({ id, kind: 'direct', name: id, people: 2, updatedAt: 1, unread: 0, agentsRead: true, ...over });
const line = (id: string) => screen.getByTestId(`room-${id}`).querySelector('.room-row__last')!.textContent;
const list = async (rooms: Room[]) => {
  server.rooms = rooms;
  render(<MessagesScreen path="/messages" />);
  if (rooms.length > 0) await screen.findByTestId(`room-${rooms[0].id}`);
};

test('the last words say who said them where that is not plain, and what stands for words that are not there', async () => {
  await list([
    room('direct', { last: { authorName: 'Bob', text: 'hello', at: 5 } }),
    room('mine', { last: { authorName: 'Ada', mine: true, text: 'done', at: 5 } }),
    room('group', { kind: 'group', people: 4, last: { authorName: 'Bob', text: 'hello', at: 5 } }),
    room('answer', { last: { authorName: 'Quring', agent: true, mine: true, text: 'the answer', at: 5 } }),
    room('recalled', { last: { authorName: 'Bob', recalled: true, at: 5 } }),
    room('files', { kind: 'notice', people: 9, last: { authorName: 'Bob', files: 2, at: 5 } }),
    room('empty', { kind: 'group', people: 3 }),
  ]);

  expect(line('direct')).toBe('hello');
  expect(line('mine')).toBe('You: done');
  expect(line('group')).toBe('Bob: hello');
  expect(line('answer')).toBe('Quring: the answer');
  expect(line('recalled')).toBe('This message was recalled');
  expect(line('files')).toBe('Bob: 2 file(s)');
  expect(line('empty')).toBe('No messages yet');
  expect(screen.getByTestId('room-group').textContent).toContain('4 people');
  expect(screen.getByTestId('room-direct').textContent).not.toContain('people');
});

test('a room is unread for words and for the answer one asked for, and for nothing else', async () => {
  await list([room('words', { unread: 2 }), room('answer', { answered: true }), room('read', {})]);

  expect(screen.getAllByRole('img', { name: 'Unread' }).map((dot) => dot.closest('a')!.dataset.testid).sort()).toEqual(['room-answer', 'room-words']);
});

test.each([
  [{ direct: 7, group: 7, notice: 7 }, 'Messages disappear 7 days after they are sent'],
  [{ direct: 7, notice: 30 }, 'Messages disappear this long after they are sent · 1:1 7 days, notice 30 days'],
  [{ direct: 0 }, null],
  [undefined, null],
])('how long messages stay is said only while it is set: %o', async (keepDays, said) => {
  server.keepDays = keepDays;
  await list([room('a', {})]);
  expect(screen.queryByTestId('rooms-keep')?.textContent ?? null).toBe(said);
});

test('a found message shows its room, not its writer, and opens the room at that message', async () => {
  server.answer = (path) => (path.startsWith('/api/rooms/find?q=stock') ? Response.json({
    rooms: [], messages: [{ roomId: 'd1', roomName: 'Bob', roomKind: 'direct', roomPersonId: 'bob', agentsRead: true,
      message: { id: 'm9', type: 'message', authorId: 'ada', authorName: 'Ada', mine: true, text: 'the stock list', at: 5 } }],
  }) : undefined);
  await list([room('a', {})]);
  fireEvent.change(screen.getByTestId('rooms-find'), { target: { value: ' stock ' } });

  const row = await screen.findByTestId('found-m9');
  expect(row.querySelector('.avatar')?.textContent).toBe('B');
  expect(row.textContent).toContain('You: the stock list');
  expect(row.getAttribute('href')).toBe('/messages/d1?at=m9');
  expect(screen.queryByTestId('room-a')).toBeNull();
});

test('one person or several are picked by name and open the room the server answers', async () => {
  server.answer = (path, init) => {
    if (path.startsWith('/api/rooms/people?q=')) return Response.json({ people: [{ id: 'bob', name: 'Bob' }, { id: 'bora', name: 'Bora' }] });
    if (path === '/api/rooms' && init?.method === 'POST') {
      server.posted.push({ path, body: JSON.parse(String(init.body)) });
      return Response.json({ id: 'made' });
    }
    return undefined;
  };
  window.history.replaceState(null, '', '/messages/new');
  render(<MessagesScreen path="/messages/new" />);
  const make = screen.getByTestId<HTMLButtonElement>('make-room');
  expect(make.disabled).toBe(true);

  for (const name of ['Bob', 'Bora']) {
    fireEvent.change(screen.getByRole('combobox'), { target: { value: 'bo' } });
    fireEvent.mouseDown(await screen.findByRole('option', { name: new RegExp(name) }));
  }
  fireEvent.click(make);

  await waitFor(() => expect(window.location.pathname).toBe('/messages/made'));
  expect(server.posted).toEqual([{ path: '/api/rooms', body: { people: ['bob', 'bora'] } }]);
  expect(screen.queryByTestId('as-notice'), 'only who manages notice rooms may make one').toBeNull();
});

test('whoever works the screen beside the person is told of no row of a room closed to agents', async () => {
  server.rooms = [room('open', { last: { authorName: 'Bob', text: 'lunch at noon', at: 5 } }),
    room('closed', { name: 'Pay review', agentsRead: false, last: { authorName: 'Cleo', text: 'the raise is off', at: 5 } })];
  render(<main><MessagesScreen path="/messages" /></main>);
  expect((await screen.findByTestId('room-closed')).textContent).toContain('the raise is off');

  const told = JSON.stringify([shownNow(), wordsInView()]);
  expect(told).toContain('lunch at noon');
  expect(told).not.toMatch(/Pay review|raise/);
});
