import { createEvent, act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from './SessionScreen';
import { pngBytes } from './testPictures';
import type { StreamEvent } from './types';

// invariant — in a conversation a picture sent and one the answer made are thumbnails, the same when it is opened again; one taken out of the
// conversation, or that the person may not read, is its name, and is not asked for.
// Rule: CNM-I26, SBX-I10

const PNG = pngBytes();
const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let read: string[];
/** What the server lists; null refuses, as it does whoever did not make the conversation. */
let listed: { name: string; size: number; attached: boolean }[] | null;

beforeEach(() => {
  read = [];
  listed = [{ name: 'photo.png', size: PNG.length, attached: true }];
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: () => 'blob:x', revokeObjectURL: () => undefined }));
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url.endsWith('/stream')) {
      return new Response(new ReadableStream<Uint8Array>({
        start(controller) { push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`)); },
      }), { headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url.startsWith('/api/sessions/c1/files/content')) {
      read.push(new URLSearchParams(url.split('?')[1]).get('name')!);
      return listed === null ? Response.json({ code: 'auth.forbidden' }, { status: 403 }) : new Response(PNG);
    }
    if (url.startsWith('/api/sessions/c1/files/delete') && init?.method === 'POST') return Response.json({ items: [] });
    if (url === '/api/sessions/c1/files') return listed === null ? Response.json({ code: 'auth.forbidden' }, { status: 403 }) : Response.json({ items: listed });
    return Response.json({});
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

async function open() {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(push).toBeTruthy());
  await act(async () => ([
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'what is this?',
      attachments: [{ name: 'photo.png', size: PNG.length }, { name: 'old.png', size: PNG.length }] } },
    { seq: 3, type: 'node.completed', workflowId: 't1', node: { type: 'file', id: 'f1', name: 'outputs/chart.png', size: PNG.length } },
  ] as StreamEvent[]).forEach(push));
  return screen.findByTestId('sent-u1');
}

test('the pictures are drawn, and drawn the same when the conversation is opened again', async () => {
  for (let time = 0; time < 2; time++) {
    const sent = await open();
    expect(await within(sent).findByRole('button', { name: 'View photo.png' })).toBeTruthy();
    expect(await screen.findByRole('button', { name: 'View chart.png' })).toBeTruthy();
    // No longer among the conversation's files.
    expect(within(sent).getByText('old.png')).toBeTruthy();
    expect(within(sent).queryByRole('button', { name: 'View old.png' })).toBeNull();
    cleanup();
  }
  expect(read).not.toContain('old.png');
});

test('a picture taken out of the conversation goes back to its name', async () => {
  const sent = await open();
  await within(sent).findByRole('button', { name: 'View photo.png' });
  fireEvent.contextMenu(sent);
  fireEvent.click(await screen.findByText('Attachments in this conversation'));
  fireEvent.click(await screen.findByRole('button', { name: 'Take out photo.png' }));
  expect(await within(sent).findByText('photo.png')).toBeTruthy();
  expect(within(sent).queryByRole('button', { name: 'View photo.png' })).toBeNull();
});

test('a long press on a sent picture opens the menu, and letting go does not open the picture', async () => {
  const sent = await open();
  const picture = await within(sent).findByRole('button', { name: 'View photo.png' });
  // jsdom keeps neither the kind of pointer nor the place.
  const down = createEvent.pointerDown(picture, { bubbles: true });
  for (const [key, value] of Object.entries({ clientX: 100, clientY: 100, pointerType: 'touch', isPrimary: true })) Object.defineProperty(down, key, { value });
  fireEvent(picture, down);
  expect(await screen.findByText('Attachments in this conversation')).toBeTruthy();
  fireEvent.pointerUp(picture);
  const click = createEvent.click(picture);
  fireEvent(picture, click);
  expect(click.defaultPrevented).toBe(true);
});

test('who may not read the files sees their names', async () => {
  listed = null;
  const sent = await open();
  expect(within(sent).getByText('photo.png')).toBeTruthy();
  expect((await screen.findByTestId('file-f1')).textContent).toContain('chart.png');
  expect(screen.queryByRole('button', { name: /^View / })).toBeNull();
  expect(read).toEqual(['outputs/chart.png']);
});

// incident (2026-12-30): a sent picture stood as a small chip until the conversation's files were listed, then grew, and the screen jumped
// at every return to the conversation.
test('a sent picture takes its whole place before the files of the conversation are listed', async () => {
  let answer: () => void = () => undefined;
  const asked = globalThis.fetch;
  vi.stubGlobal('fetch', vi.fn((url: string, init?: RequestInit) => (url === '/api/sessions/c1/files'
    ? new Promise<Response>((done) => { answer = () => void asked(url, init).then(done); }) : asked(url, init))));
  const sent = await open();
  const places = () => sent.querySelectorAll('.attachment-chip--large').length;
  expect(places()).toBe(2);
  expect(read).not.toContain('photo.png');
  await act(async () => answer());
  await within(sent).findByRole('button', { name: 'View photo.png' });
  // The one no longer in the conversation is its name.
  expect(places()).toBe(1);
});
