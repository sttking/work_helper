import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { PictureFile } from './PictureFile';
import { pngBytes } from './testPictures';

// invariant — a picture is read when it comes near the screen, opens beside the conversation, and gives its bytes back when it goes.
// Rule: CNM-I26

const PNG = pngBytes();
let made = 0;
let given: string[];
let seen: ((on: boolean) => void)[];
beforeEach(() => {
  made = 0;
  given = [];
  seen = [];
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: () => `blob:${++made}`, revokeObjectURL: (u: string) => { given.push(u); } }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const picture = (over: { read?: () => Promise<Response>; onOpen?: () => void; source?: string } = {}) => (
  <PictureFile name="outputs/chart.png" size={PNG.length} source={over.source ?? 'a'} read={over.read ?? (async () => new Response(PNG))}
    onOpen={over.onOpen ?? (() => undefined)}><i>the file</i></PictureFile>
);
const thumb = () => screen.findByRole('button', { name: 'View chart.png' });

test('pressing the thumbnail opens the file where every other file opens, with no window of its own', async () => {
  const onOpen = vi.fn();
  render(picture({ onOpen }));
  fireEvent.click(await thumb());
  expect(onOpen).toHaveBeenCalledTimes(1);
  expect(screen.queryByRole('dialog')).toBeNull();
});

test('nothing is read before it comes near the screen, and once only', async () => {
  vi.stubGlobal('IntersectionObserver', class {
    constructor(tell: (e: { isIntersecting: boolean }[]) => void) { seen.push((on) => tell([{ isIntersecting: on }])); }
    observe() {}
    disconnect() {}
  });
  const read = vi.fn(async () => new Response(PNG));
  render(picture({ read }));
  act(() => seen[0](false));
  expect(read).not.toHaveBeenCalled();
  act(() => seen[0](true));
  await thumb();
  expect(read).toHaveBeenCalledTimes(1);
});

test('a read that fails, and bytes the browser cannot draw, leave the file as it was', async () => {
  const { unmount } = render(picture({ read: async () => { throw new TypeError('offline'); } }));
  expect(await screen.findByText('the file')).toBeTruthy();
  unmount();
  render(picture());
  fireEvent.error((await thumb()).querySelector('img')!);
  expect(await screen.findByText('the file')).toBeTruthy();
});

test('the bytes are let go when the picture leaves the screen or gives way to another', async () => {
  const { rerender, unmount } = render(picture());
  await thumb();
  rerender(picture({ source: 'b' }));
  await waitFor(() => expect(given).toEqual(['blob:1']));
  await thumb();
  unmount();
  expect(given).toEqual(['blob:1', 'blob:2']);
});
