import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { act as onScreen } from '../screen/hands';
import { copy } from '../screen/copies';
import { screenNow } from '../screen/situation';
import { wordsInView } from '../screen/words';
import { fieldsTold } from '../voice/fields';
import { lostOnLeaving } from '../desktop/unsent';
import { readableScripts } from '../host/readable';
import { issuedCards } from '../session/issued';
import { pngBytes } from '../session/testPictures';
import { MessagesScreen } from './MessagesScreen';
import { changed, detail, roomServer, said, wait, type RoomServer } from './testRooms';

// boundary — one room on the screen: what each person may do there follows the server's answer, what was said is changed only by
// the one who said it, a send that failed gives the words back and is not said twice, and an agent's turn stands under the
// message that called it, for the caller alone until shared.
// Rule: CNM-I26, MSG-I1, MSG-I7, MSG-I9, MSG-I11, MSG-I17, MSG-I19, MSG-I20, MSG-I21, MSG-I22, MSG-I23, MSG-I24, QAP-C27

let server: RoomServer;
beforeEach(() => {
  server = roomServer();
  server.detail = detail();
  window.history.replaceState(null, '', '/messages/r1');
});
afterEach(() => {
  cleanup();
  issuedCards.reset();
  document.body.innerHTML = '';
  window.localStorage.clear();
  vi.unstubAllGlobals();
});

async function open() {
  render(<MessagesScreen path="/messages/r1" me="ada" />);
  await screen.findByRole('heading', { name: server.detail!.name });
}
const row = (id: string) => document.querySelector<HTMLElement>(`[data-message-id="${id}"]`)!;
const box = () => document.getElementById('questionInput') as HTMLTextAreaElement;
const write = (text: string) => {
  fireEvent.change(box(), { target: { value: text } });
  fireEvent.click(screen.getByTestId('send'));
};
const menu = async (name: RegExp) => {
  fireEvent.click(document.querySelector('.chat-pane-header .menu button')!);
  return screen.findByRole('menuitem', { name });
};
const confirm = async () => {
  await waitFor(() => expect(document.querySelector('.confirm-dialog__confirm')).toBeTruthy());
  fireEvent.click(document.querySelector('.confirm-dialog__confirm')!);
};

test('own words count who has not read them, and carry editing and recalling; others\' and those that called an agent do not', async () => {
  server.messages = [said('m1', 'Bob', 'lunch?'), said('m2', 'Ada', 'sure', { unreadBy: 2 }), said('m3', 'Ada', '@Quring where?', { workflowId: 't1' }),
    said('m4', 'Ada', '', { recalled: true })];
  await open();

  expect(within(row('m2')).getByTestId('unread-by').textContent).toBe('2');
  expect(within(row('m2')).getByTestId('recall-message')).toBeTruthy();
  for (const id of ['m1', 'm3', 'm4']) {
    expect(within(row(id)).queryByTestId('edit-message')).toBeNull();
    expect(within(row(id)).queryByTestId('recall-message')).toBeNull();
    expect(within(row(id)).queryByTestId('unread-by')).toBeNull();
  }
  expect(row('m4').textContent).toContain('This message was recalled');
});

test('an edit is sent as it was left, and a recall only after it is confirmed', async () => {
  server.messages = [said('m1', 'Ada', 'at noon')];
  await open();
  fireEvent.click(screen.getByTestId('edit-message'));
  const editor = screen.getByRole('textbox', { name: 'Edit' });
  fireEvent.change(editor, { target: { value: 'at one' } });
  fireEvent.click(screen.getByRole('button', { name: 'Save' }));
  await waitFor(() => expect(server.posted).toContainEqual({ path: '/api/rooms/r1/messages/m1/edit', body: { text: 'at one' } }));

  fireEvent.click(screen.getByTestId('recall-message'));
  expect(server.posted.some((p) => p.path.endsWith('/recall'))).toBe(false);
  await confirm();
  await waitFor(() => expect(server.posted.some((p) => p.path === '/api/rooms/r1/messages/m1/recall')).toBe(true));
});

test('the menu only adds a reaction, while the chip under the bubble toggles it', async () => {
  server.messages = [said('m1', 'Bob', 'lunch?', { reactions: [{ emoji: 'fire', count: 1, mine: true, people: [{ id: 'ada', name: 'Ada' }] }] })];
  await open();
  fireEvent.contextMenu(row('m1').querySelector('.message-agent-content')!);
  fireEvent.click(within(document.querySelector<HTMLElement>('.ctx-menu')!).getByRole('button', { name: '👍' }));
  await waitFor(() => expect(server.posted).toContainEqual({ path: '/api/rooms/r1/messages/m1/reactions', body: { emoji: 'thumbsup', add: true } }));
  fireEvent.click(within(row('m1')).getByRole('button', { name: /🔥 1/ }));
  await waitFor(() => expect(server.posted).toContainEqual({ path: '/api/rooms/r1/messages/m1/reactions', body: { emoji: 'fire' } }));
});

test('words that come one after another from one person show the face once, and a new day starts again', async () => {
  server.messages = [said('m1', 'Bob', 'one'), said('m2', 'Bob', 'two'), said('m3', 'Cleo', 'three'), said('m1500', 'Cleo', 'next day')];
  await open();

  expect(['m1', 'm2', 'm3', 'm1500'].map((id) => within(row(id)).queryByTestId('author')?.textContent ?? null)).toEqual(['Bob', null, 'Cleo', 'Cleo']);
  expect(document.querySelectorAll('.said-mark')).toHaveLength(2);
});

test('looking at the room reads it up to its last message, once, and again when more comes', async () => {
  const told: unknown[] = [];
  const listen = (e: Event) => told.push((e as CustomEvent).detail);
  window.addEventListener('quvi:session-read', listen);
  server.messages = [said('m1', 'Bob', 'one')];
  await open();
  await changed();
  const reads = () => server.posted.filter((p) => p.path === '/api/rooms/r1/read').map((p) => p.body);
  expect(reads()).toEqual([{ messageId: 'm1' }]);

  server.messages = [...server.messages, said('m2', 'Bob', 'two')];
  await changed();
  expect(reads()).toEqual([{ messageId: 'm1' }, { messageId: 'm2' }]);
  expect(told).toHaveLength(2);
  window.removeEventListener('quvi:session-read', listen);
});

test('a message that did not go comes back to the box, and sending it again carries the same request id', async () => {
  const sent: { text: string; clientRequestId: string }[] = [];
  let up = false;
  server.answer = (path, init) => {
    if (path !== '/api/rooms/r1/messages' || init?.method !== 'POST') return undefined;
    sent.push(JSON.parse(String(init.body)));
    return up ? Response.json({ messageId: 'm1' }) : Response.json({ code: 'internal' }, { status: 500 });
  };
  await open();
  write('hello');
  await waitFor(() => expect(box().value).toBe('hello'));

  up = true;
  fireEvent.click(screen.getByTestId('send'));
  await waitFor(() => expect(sent).toHaveLength(2));
  expect(sent[0].text).toBe('hello');
  expect(sent[1].clientRequestId).toBe(sent[0].clientRequestId);

  await waitFor(() => expect(box().value).toBe(''));
  write('hello');
  await waitFor(() => expect(sent).toHaveLength(3));
  expect(sent[2].clientRequestId, 'the same words said on purpose are a new message').not.toBe(sent[0].clientRequestId);
});

test('a message that did not go comes back with whom it tagged', async () => {
  await open();
  let gone = false;
  server.answer = (path, init) => (path === '/api/rooms/r1/messages' && init?.method === 'POST' && !gone
    ? (gone = true, Response.json({ code: 'session.busy' }, { status: 409 })) : undefined);
  fireEvent.change(box(), { target: { value: '@Bob' } });
  fireEvent.keyDown(box(), { key: 'Enter' });
  write(`${box().value}look`);
  await waitFor(() => expect(gone).toBe(true));
  await waitFor(() => expect(box().value).toBe('@Bob look'));

  fireEvent.click(screen.getByTestId('send'));
  await waitFor(() => expect(server.posted.find((p) => p.path === '/api/rooms/r1/messages')?.body).toMatchObject({ text: '[@Bob](person:bob) look' }));
});

test('who may only read a notice room is told so where the box would be, and it is neither left nor its people listed', async () => {
  server.detail = detail({ kind: 'notice', name: 'Everyone', size: 42, people: undefined, canWrite: false, canInvite: false, canLeave: false, canChangeAgentAccess: false });
  await open();

  expect(box()).toBeNull();
  expect(screen.getByTestId('read-only').textContent).toBe('You can only read in this room');
  expect(screen.getByTestId('room-size').textContent).toBe('42 people');
  const item = await menu(/Not read by agents/);
  expect(item.hasAttribute('disabled') || item.getAttribute('aria-disabled') === 'true').toBe(true);
  expect(screen.queryByRole('menuitem', { name: /Leave|Remove|Show people/ })).toBeNull();
});

test('a room closed to agents says so and offers no agent to call; closing one is asked first', async () => {
  await open();
  expect(screen.getByRole('button', { name: 'Mention' })).toBeTruthy();
  expect(screen.queryByTestId('agents-closed')).toBeNull();
  fireEvent.click(await menu(/Not read by agents/));
  await wait();
  expect(server.posted.some((p) => p.path.endsWith('/agent-access'))).toBe(false);
  await confirm();
  await waitFor(() => expect(server.posted).toContainEqual({ path: '/api/rooms/r1/agent-access', body: { agentsRead: false } }));

  server.detail = detail({ agentsRead: false, agentName: undefined });
  await changed();
  expect(screen.getByTestId('agents-closed')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Mention' }));
  const offered = within(await screen.findByTestId('mention-list')).getAllByRole('option').map((o) => o.textContent);
  expect(offered).toEqual([expect.stringContaining('Bob'), expect.stringContaining('Cleo')]);
  fireEvent.change(box(), { target: { value: '' } });
});

test('whoever works the screen beside the person learns of a room closed to agents only that one stands there', async () => {
  server.detail = detail({ name: 'Pay review' });
  server.messages = [said('m1', 'Bob', 'the raise is off')];
  render(<main><MessagesScreen path="/messages/r1" me="ada" /></main>);
  await screen.findByRole('heading', { name: 'Pay review' });
  const told = async () => JSON.stringify([wordsInView(), await onScreen({ action: 'copy', ref: 'message' }), fieldsTold(), await screenNow()]);
  expect(await told()).toMatch(/Pay review.*the raise is off/);

  server.detail = detail({ name: 'Pay review', agentsRead: false, agentName: undefined });
  await changed();
  expect(await told()).not.toMatch(/Pay review|raise/);
  expect(await copy('message', 'raise')).toEqual({ kind: 'none' });
  expect(await screenNow()).toMatchObject({ view: { kind: 'other', name: 'Not read by agents' } });
  fireEvent.click(await menu(/Show people/));
  expect((await screen.findByTestId('room-people')).textContent).toContain('Cleo');
  expect(wordsInView()).toBeNull();
});

test.each(['direct', 'group', 'notice'] as const)('the head of a %s room starts with the way to the list of every room', async (kind) => {
  server.detail = detail({ kind });
  await open();
  const back = document.querySelector('.chat-pane-header')!.firstElementChild!;
  expect(back).toBe(screen.getByRole('link', { name: 'All messages' }));
  expect(back.getAttribute('href')).toBe('/messages');
});

test('leaving goes back to the list, and a room one is not in says there is none', async () => {
  await open();
  fireEvent.click(await menu(/Leave/));
  await confirm();
  await waitFor(() => expect(window.location.pathname).toBe('/messages'));
  expect(server.posted.some((p) => p.path === '/api/rooms/r1/leave')).toBe(true);

  server.detail = null;
  await changed();
  expect(screen.getByText('There is no such room, or you are not in it')).toBeTruthy();
  expect(box()).toBeNull();
});

test('a stopped account is marked among the people and is not offered to tag', async () => {
  server.detail = detail({ size: 2, people: [{ id: 'ada', name: 'Ada' }, { id: 'bob', name: 'Bob', stopped: true }, { id: 'cleo', name: 'Cleo' }] });
  await open();
  const words = box() as HTMLTextAreaElement;
  fireEvent.change(words, { target: { value: '@', selectionStart: 1, selectionEnd: 1 } });
  await screen.findByRole('option', { name: /Cleo/ });
  expect(screen.queryByRole('option', { name: /Bob/ })).toBeNull();
  fireEvent.change(words, { target: { value: '' } });

  fireEvent.click(await menu(/Show people/));
  const rows = [...screen.getByTestId('room-people').querySelectorAll('li')].map((li) => li.textContent);
  expect(rows.filter((r) => r?.includes('Account stopped'))).toEqual([expect.stringContaining('Bob')]);
});

test('someone whose Group turned messages off is not offered to tag', async () => {
  server.detail = detail({ people: [{ id: 'ada', name: 'Ada' }, { id: 'bob', name: 'Bob', messagesOff: true }, { id: 'cleo', name: 'Cleo' }] });
  await open();
  const words = box() as HTMLTextAreaElement;
  fireEvent.change(words, { target: { value: '@', selectionStart: 1, selectionEnd: 1 } });
  await screen.findByRole('option', { name: /Cleo/ });
  expect(screen.queryByRole('option', { name: /Bob/ })).toBeNull();
  fireEvent.change(words, { target: { value: '' } });
});

test('who made the room invites by name, and is back at the name to invite another or close by key', async () => {
  server.answer = (path) => (path.startsWith('/api/rooms/people?q=') ? Response.json({ people: [{ id: 'bob', name: 'Bob' }, { id: 'dan', name: 'Dan' }] }) : undefined);
  await open();
  fireEvent.click(await menu(/Show people/));
  const name = screen.getByRole('combobox');
  await waitFor(() => expect(document.activeElement).toBe(name));
  await wait();
  fireEvent.change(name, { target: { value: 'd' } });
  await screen.findAllByRole('option');
  expect(screen.queryByRole('option', { name: /Bob/ }), 'already in the room').toBeNull();
  fireEvent.mouseDown(screen.getByRole('option', { name: /Dan/ }));
  const add = screen.getByRole('button', { name: 'Invite' });
  add.focus();
  fireEvent.click(add);
  await waitFor(() => expect(server.posted).toContainEqual({ path: '/api/rooms/r1/people', body: { people: ['dan'] } }));
  await waitFor(() => expect(document.activeElement).toBe(name));
  fireEvent.keyDown(name, { key: 'Escape' });
  await waitFor(() => expect(screen.queryByRole('combobox')).toBeNull());
});

test('the turn one called is drawn under its message with what it waits for, answered in place, and its answer is shared by hand', async () => {
  server.detail = detail({ turnAfter: 1024, state: 'asking' });
  server.messages = [said('m1', 'Ada', '@Quring raise the price', { workflowId: 't1' }), said('m2', 'Bob', 'ok')];
  await open();
  await waitFor(() => expect(vi.mocked(fetch).mock.calls.some(([url]) => url === '/api/sessions/r1/stream')).toBe(true));
  const stream = vi.mocked(fetch).mock.calls.find(([url]) => url === '/api/sessions/r1/stream')!;
  expect(new Headers(stream[1]?.headers).get('Last-Event-ID')).toBe('1024');
  await act(async () => {
    server.push({ seq: 1025, type: 'workflow.started', workflowId: 't1' });
    server.push({ seq: 1026, type: 'node.started', workflowId: 't1', node: { type: 'confirmation', id: 'c1', tool: 'UpdateItem', title: 'Raise?', state: 'waiting', summary: ['Raises one price'], changes: [] } });
  });

  const turn = await screen.findByTestId('room-turn');
  expect(row('m1').compareDocumentPosition(turn) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(turn.compareDocumentPosition(row('m2')) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect(turn.textContent).toContain('Only you see this');
  expect(turn.textContent).toContain('Raises one price');
  expect(screen.getByTestId('stop-workflow')).toBeTruthy();

  server.detail = detail();
  server.messages = [server.messages[0], { id: 'a1', type: 'agent', authorName: 'Quring', text: 'Raised.', at: server.messages[1].at + 1, workflowId: 't1', onlyYou: true }];
  await act(async () => { server.push({ seq: 1027, type: 'workflow.completed', workflowId: 't1' }); });
  await waitFor(() => expect(row('a1')).toBeTruthy());
  expect(screen.queryByTestId('room-turn')).toBeNull();
  fireEvent.click(screen.getByTestId('share-answer'));
  await waitFor(() => expect(server.posted.some((p) => p.path === '/api/sessions/r1/workflows/t1/share')).toBe(true));
});

test('a value a write in the room\'s turn made stays after the turn ended, until the person took it', async () => {
  server.detail = detail({ turnAfter: 1024, state: 'asking' });
  server.messages = [said('m1', 'Ada', '@Quring make an account', { workflowId: 't1' })];
  server.answer = (path) => (path.endsWith('/decisions') ? Response.json({ issued: [{ name: 'password', value: 'once-only' }] }) : undefined);
  await open();
  await waitFor(() => expect(vi.mocked(fetch).mock.calls.some(([url]) => url === '/api/sessions/r1/stream')).toBe(true));
  const card = { type: 'confirmation', id: 'k1', tool: 'EditPeople', summary: ['new account'], state: 'waiting' };
  await act(async () => {
    server.push({ seq: 1025, type: 'workflow.started', workflowId: 't1' });
    server.push({ seq: 1026, type: 'node.started', workflowId: 't1', node: card });
  });
  fireEvent.click(await screen.findByTestId('confirm-run'));
  await screen.findByText('once-only');
  expect(screen.getAllByTestId('confirm-k1')).toHaveLength(1);

  server.detail = detail();
  await act(async () => {
    server.push({ seq: 1027, type: 'node.completed', workflowId: 't1', node: { ...card, state: 'done' } });
    server.push({ seq: 1028, type: 'workflow.completed', workflowId: 't1', status: 'completed' });
  });
  await changed();
  expect(screen.getByText('once-only')).toBeTruthy();
  fireEvent.click(screen.getByText('I have saved it, close'));
  await waitFor(() => expect(screen.queryByTestId('confirm-k1')).toBeNull());
});

test('a message card in the room\'s turn sends the words as the person rewrote them', async () => {
  server.detail = detail({ turnAfter: 1024, state: 'asking' });
  server.messages = [said('m1', 'Ada', '@Quring tell Bob', { workflowId: 't1' })];
  await open();
  await waitFor(() => expect(vi.mocked(fetch).mock.calls.some(([url]) => url === '/api/sessions/r1/stream')).toBe(true));
  await act(async () => {
    server.push({ seq: 1025, type: 'workflow.started', workflowId: 't1' });
    server.push({ seq: 1026, type: 'node.started', workflowId: 't1', node: { type: 'confirmation', id: 'conf-msg-1', tool: 'SendRoomMessage',
      state: 'waiting', message: { to: 'Bob', kind: 'direct', personId: 'bob', text: 'Draft' } } });
  });

  fireEvent.click(await screen.findByTestId('confirm-amend'));
  fireEvent.change(screen.getByTestId('confirm-message-input'), { target: { value: 'Order today' } });
  fireEvent.click(screen.getByTestId('confirm-run'));
  await waitFor(() => expect(server.posted).toContainEqual({ path: '/api/sessions/r1/decisions',
    body: { confirmationId: 'conf-msg-1', decision: 'approve', text: 'Order today' } }));
});

test('a page someone sent opens beside the room in a frame that cannot reach the app', async () => {
  server.messages = [said('m1', 'Bob', 'here', { files: [{ id: 'f1', name: 'stock.html', size: 10 }, { id: 'f2', name: 'stock.xlsx', size: 10 }] })];
  let head = '';
  server.answer = (path, init) => {
    if (path !== '/api/rooms/r1/files/f1/frame') return undefined;
    ({ head } = JSON.parse(init!.body as string) as { head: string });
    return Response.json({ path: '/api/room-frames/tok' });
  };
  await open();
  fireEvent.click(screen.getByTestId('file-f1'));

  const frame = await waitFor(() => {
    const found = document.querySelector('iframe');
    expect(found).toBeTruthy();
    return found!;
  });
  expect(frame.getAttribute('sandbox')).toBe('allow-scripts');
  expect(frame.getAttribute('src')).toBe('/api/room-frames/tok');
  // What reads its words for the voice stands ahead of it, behind the policy (QAP-C29).
  expect(head).toMatch(/^<meta http-equiv="Content-Security-Policy"/);
  expect(head).toContain(readableScripts());
});

test('a picture sent in any kind of room is a thumbnail for sender and receiver that opens beside the room; one gone is a file', async () => {
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: () => 'blob:x', revokeObjectURL: () => undefined }));
  const png = pngBytes();
  const read: string[] = [];
  server.answer = (path, init) => {
    if (!path.startsWith('/api/rooms/r1/files/')) return undefined;
    read.push(`${init?.method ?? 'GET'} ${path}`);
    return path.endsWith('/gone') ? Response.json({ code: 'file.notFound' }, { status: 404 }) : new Response(png);
  };
  for (const kind of ['direct', 'group', 'notice'] as const) {
    server.detail = detail({ kind, canWrite: kind !== 'notice' });
    server.messages = [said('m1', 'Bob', 'look', { files: [{ id: 'f1', name: 'a.png', size: png.length }, { id: 'gone', name: 'b.png', size: png.length }] }),
      said('m2', 'Ada', '', { files: [{ id: 'f2', name: 'c.png', size: png.length }] })];
    await open();
    expect(await within(row('m2')).findByRole('button', { name: 'View c.png' })).toBeTruthy();
    expect((await within(row('m1')).findByTestId('file-gone')).textContent).toContain('b.png');
    fireEvent.click(await within(row('m1')).findByRole('button', { name: 'View a.png' }));
    expect(await within(await screen.findByTestId('document-picture')).findByRole('img', { name: 'a.png' })).toBeTruthy();
    fireEvent.click(within(row('m1')).getByTestId('file-gone'));
    expect((await within(screen.getByTestId('room-page')).findByTestId('document-refused')).textContent).toContain('b.png');
    cleanup();
  }
  // Read by the room's own way in, which refuses who is not in it.
  expect(new Set(read)).toEqual(new Set(['f1', 'f2', 'gone'].map((f) => `GET /api/rooms/r1/files/${f}`)));
});

const replyTo = async (id: string) => {
  fireEvent.contextMenu(row(id).querySelector('.message-user-bubble, .message-agent-content')!);
  fireEvent.click(await screen.findByRole('menuitem', { name: 'Reply' }));
};
const says = () => server.posted.filter((p) => p.path === '/api/rooms/r1/messages').map((p) => p.body as { text: string; replyTo?: string });

test('a reply carries which message it answers and none of its words, once', async () => {
  server.messages = [said('m1', 'Bob', '\nlunch at noon?\nor later'), said('m2', 'Ada', 'hm')];
  await open();
  await replyTo('m1');
  expect(screen.getByTestId('reply-bar').textContent).toContain('Reply to Bob');
  expect(screen.getByTestId('reply-bar').textContent).toContain('lunch at noon?');
  expect(screen.getByTestId('reply-bar').textContent).not.toContain('or later');
  write('noon is fine');
  await waitFor(() => expect(says()).toHaveLength(1));
  expect(says()[0]).toMatchObject({ text: 'noon is fine', replyTo: 'm1' });
  expect(screen.queryByTestId('reply-bar')).toBeNull();

  await wait();
  write('and another');
  await waitFor(() => expect(says()).toHaveLength(2));
  expect(says()[1]).not.toHaveProperty('replyTo');
});

// Rule: QAP-C43
test('asked in words, the message meant stands as the one replied to, one taken back never does, and nothing is sent', async () => {
  server.messages = [said('m1', 'Bob', 'lunch at noon?'), said('m2', 'Bob', 'and the budget?'), said('m3', 'Ada', 'hm'), said('m4', 'Bob', '', { recalled: true })];
  await open();
  const picks = async (ref: string, value: string) => {
    let did: unknown;
    await act(async () => { did = await onScreen({ action: 'reply', ref, value }); });
    return did;
  };
  expect(await picks('', '')).toMatchObject({ ok: true, replying: { line: 'and the budget?' } });
  expect(await picks('answer', 'lunch')).toMatchObject({ ok: true, replying: { line: 'lunch at noon?' } });
  expect(screen.getByTestId('reply-bar').textContent).toContain('lunch at noon?');
  expect(says()).toEqual([]);
  write('noon is fine');
  await waitFor(() => expect(says()[0]).toMatchObject({ text: 'noon is fine', replyTo: 'm1' }));
});

test('a reply that is called off, or whose original is taken back meanwhile, is sent as a message of its own', async () => {
  server.messages = [said('m1', 'Bob', 'lunch?'), said('m2', 'Ada', 'hm')];
  await open();
  fireEvent.click(within(row('m2')).getByTestId('reply-message'));
  expect(screen.getByTestId('reply-bar').textContent).toContain('Reply to your message');
  fireEvent.click(screen.getByTestId('reply-cancel'));
  expect(screen.queryByTestId('reply-bar')).toBeNull();

  await replyTo('m1');
  server.messages = [said('m1', 'Bob', '', { recalled: true }), said('m2', 'Ada', 'hm')];
  await changed();
  expect(screen.queryByTestId('reply-bar')).toBeNull();
  write('ok');
  await waitFor(() => expect(says()).toHaveLength(1));
  expect(says()[0]).not.toHaveProperty('replyTo');
});

test('a reply that did not go comes back as a reply', async () => {
  server.messages = [said('m1', 'Bob', 'lunch?')];
  await open();
  server.answer = (path, init) => (path === '/api/rooms/r1/messages' && init?.method === 'POST'
    ? Response.json({ code: 'session.busy' }, { status: 409 }) : undefined);
  await replyTo('m1');
  write('yes');
  await waitFor(() => expect(box().value).toBe('yes'));
  expect(screen.getByTestId('reply-bar').textContent).toContain('lunch?');
});

test('the quote names who said the original and leads to it; a gone one says only that', async () => {
  // jsdom 에는 CSS.escape 와 scrollIntoView 가 없다.
  vi.stubGlobal('CSS', { escape: (id: string) => id });
  server.messages = [said('m1', 'Bob', 'lunch?'), said('m2', 'Ada', 'yes', { replyTo: { id: 'm1', authorName: 'Bob', text: 'lunch?', files: 2 } }),
    said('m3', 'Cleo', 'no', { replyTo: { id: 'm0', gone: true } })];
  await open();
  const quote = within(row('m2')).getByTestId('reply-quote');
  expect(quote.textContent).toBe('Boblunch? · 2 file(s)');
  fireEvent.click(quote);
  await waitFor(() => expect(row('m1').classList.contains('is-found')).toBe(true));

  expect(within(row('m3')).getByTestId('reply-quote').textContent).toBe('Deleted message');
  expect(within(row('m3')).queryByRole('button')).toBeNull();
});

test('only a person\'s message that stands can be replied to, and only by who may write', async () => {
  server.messages = [said('m1', 'Bob', '', { recalled: true }), { ...said('m2', 'Bob', 'Three tables.'), type: 'agent', authorId: undefined, authorName: 'Quring' },
    said('m3', 'Bob', 'hello')];
  await open();
  fireEvent.contextMenu(row('m2').querySelector('.message-agent-content')!);
  expect((await screen.findAllByRole('menuitem')).map((i) => i.textContent)).toEqual(['Copy']);
  cleanup();

  server.detail = detail({ kind: 'notice', canWrite: false });
  await open();
  fireEvent.contextMenu(row('m3').querySelector('.message-agent-content')!);
  expect((await screen.findAllByRole('menuitem')).map((i) => i.textContent)).toEqual(['Copy']);
});

test('a file attached and not sent, or still going up, is lost on leaving; taken off, nothing is', async () => {
  let kept = (_: Response) => {};
  server.answer = (path) => (path.includes('/api/capabilities') ? Response.json({ features: { attachments: true } })
    : path.includes('/files?name=') ? new Promise<Response>((done) => { kept = done; }) : undefined);
  await open();
  expect(lostOnLeaving()).toBe(false);
  fireEvent.change(await screen.findByTestId('attach-input'), { target: { files: [new File(['x'], 'plan.txt')] } });
  await waitFor(() => expect(lostOnLeaving()).toBe(true));
  await act(async () => kept(Response.json({ id: 'f1', name: 'plan.txt', size: 1 })));
  const remove = await waitFor(() => document.querySelector<HTMLElement>('.attachment-chip__remove')!);
  expect(lostOnLeaving()).toBe(true);
  fireEvent.click(remove);
  await waitFor(() => expect(lostOnLeaving()).toBe(false));
});
