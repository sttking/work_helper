// Purpose: contract — the frames of `/api/voice` (AGH-I46) as this screen sends and reads them.
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { openModel, type ModelEvents } from './model';

const token = vi.hoisted(() => vi.fn());
vi.mock('../auth/token', () => ({ socketToken: token }));

class Socket {
  static OPEN = 1;
  static last: Socket;
  readyState = 1;
  binaryType = '';
  sent: unknown[] = [];
  onopen = () => undefined as void;
  onclose = () => undefined as void;
  onmessage = (_: { data: unknown }) => undefined as void;
  constructor(readonly url: string) { Socket.last = this; }
  send(frame: unknown) { this.sent.push(typeof frame === 'string' ? JSON.parse(frame) : frame); }
  close() { this.readyState = 3; this.onclose(); }
  gives(frame: unknown) { this.onmessage({ data: frame instanceof ArrayBuffer ? frame : JSON.stringify(frame) }); }
}

const events = { onSound: vi.fn(), onInterrupted: vi.fn(), onTurnEnd: vi.fn(), onToolCall: vi.fn(), onClosed: vi.fn() } satisfies ModelEvents;
const setup = { instructions: 'i', tools: [] };

beforeEach(() => { vi.stubGlobal('WebSocket', Socket); token.mockResolvedValue('tk'); });
afterEach(() => { vi.unstubAllGlobals(); vi.clearAllMocks(); });

async function opening() {
  const model = openModel(setup, events);
  await vi.waitFor(() => expect(Socket.last?.onopen).toBeDefined());
  await Promise.resolve();
  Socket.last.onopen();
  return { model, socket: Socket.last };
}

it('starts with the token and the setup, and is open once the server is ready', async () => {
  const { model, socket } = await opening();
  expect(socket.url).toMatch(/\/api\/voice$/);
  expect(socket.sent).toEqual([{ op: 'start', token: 'tk', ...setup }]);
  socket.gives({ op: 'ready' });
  const open = await model;
  const pcm = Int16Array.of(1);
  open.speechStart(); open.hear(pcm); open.speechEnd(); open.answerTool('1', 'show', { ok: true }, 'silent');
  expect(socket.sent.slice(1)).toEqual([{ op: 'speechStart' }, pcm, { op: 'speechEnd' },
    { op: 'toolResult', id: '1', name: 'show', result: { ok: true }, when: 'silent' }]);
});

it('tells what happened only to a server that takes it', async () => {
  for (const notes of [undefined, true]) {
    const { model, socket } = await opening();
    socket.gives({ op: 'ready', notes });
    (await model).note('gap', 120.4);
    (await model).note('step', 3, { tool: 'on_screen', outcome: 'ok' });
    expect(socket.sent.slice(1)).toEqual(notes ? [{ op: 'note', what: 'gap', ms: 120 }, { op: 'note', what: 'step', ms: 3, tool: 'on_screen', outcome: 'ok' }] : []);
  }
});

it('hands on what the model does, and why it ended', async () => {
  const { model, socket } = await opening();
  socket.gives({ op: 'ready' });
  const open = await model;
  const pcm = new ArrayBuffer(2);
  socket.gives(pcm); socket.gives({ op: 'interrupted' }); socket.gives({ op: 'turnEnd' });
  socket.gives({ op: 'toolCall', id: '1', name: 'show', args: { month: 3 } });
  expect(events.onSound).toHaveBeenCalledWith(pcm);
  expect(events.onInterrupted).toHaveBeenCalledOnce();
  expect(events.onTurnEnd).toHaveBeenCalledOnce();
  expect(events.onToolCall).toHaveBeenCalledWith({ id: '1', name: 'show', args: { month: 3 } });
  socket.gives({ op: 'error', error: { code: 'voice.closed', message: '1011 gone' } });
  socket.close();
  expect(events.onClosed).toHaveBeenCalledExactlyOnceWith('voice.closed');
  open.hear(Int16Array.of(1));
  expect(socket.sent).toHaveLength(1);
});

it('says that the connection was lost when it ends without a word, and nothing when this screen closed it', async () => {
  const lost = await opening();
  lost.socket.gives({ op: 'ready' });
  await lost.model;
  lost.socket.close();
  expect(events.onClosed).toHaveBeenCalledExactlyOnceWith('connection.lost');
  events.onClosed.mockClear();
  const ended = await opening();
  ended.socket.gives({ op: 'ready' });
  (await ended.model).close();
  expect(events.onClosed).toHaveBeenCalledExactlyOnceWith('');
});

it('does not open when the server refuses or nobody is signed in', async () => {
  const { model, socket } = await opening();
  socket.gives({ op: 'error', error: { code: 'voice.unavailable', message: 'no voice model' } });
  const refused = expect(model).rejects.toThrow('voice.unavailable');
  socket.close();
  await refused;
  token.mockResolvedValue(null);
  await expect(openModel(setup, events)).rejects.toThrow('auth.required');
  expect(events.onClosed).not.toHaveBeenCalled();
});
