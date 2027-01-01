// Purpose: invariant — a large file opens in a shape its size allows: a PDF by its parts, a picture as a copy the server made
// smaller, and never as parts of two versions put together.
// Rule: CNM-I27
import { afterEach, expect, test, vi } from 'vitest';
import { MAX_PICTURE_BYTES, MAX_PICTURE_PIXELS } from '../picture';
import { pngBytes } from '../testPictures';
import { readShown, type FileReads } from './document';
import type { PartedFile } from './partedFile';

const VERSION = 'X-Quring-File-Version';
const reads = (over: Partial<FileReads>): FileReads => ({
  content: async () => new Response(null, { status: 404 }), preview: async () => new Response(null, { status: 404 }), frame: async () => ({ path: '' }), ...over,
});
afterEach(() => vi.unstubAllGlobals());

test('a PDF is read by its parts, and a part of a changed file is refused', async () => {
  const file = Uint8Array.from({ length: 5 * 1024 * 1024 }, (_, i) => i % 251);
  let version = 'v1';
  const asked: (string | undefined)[] = [];
  const preview = async (range?: string) => {
    asked.push(range);
    const [, from, to] = /bytes=(\d+)-(\d+)/.exec(range!)!.map(Number);
    const part = file.slice(from, to + 1);
    return new Response(part, { status: 206, headers: { 'Content-Type': 'application/pdf', 'Content-Range': `bytes ${from}-${from + part.length - 1}/${file.length}`, [VERSION]: version } });
  };

  const shown = await readShown('a.pdf', reads({ preview }));

  const parts = (shown as { bytes: PartedFile }).bytes;
  expect([parts.length, parts.head.length]).toEqual([file.length, 4 * 1024 * 1024]);
  expect([...await parts.read(4_500_000, 4_500_003)]).toEqual([...file.slice(4_500_000, 4_500_003)]);
  expect(asked[1]).toBe('bytes=4500000-4500002');
  version = 'v2';
  await expect(parts.read(0, 10)).rejects.toThrow();
});

test('a PDF that came whole is used whole', async () => {
  const whole = new TextEncoder().encode('%PDF-1.7');
  for (const init of [{ status: 200 }, { status: 206, headers: { 'Content-Range': 'bytes 0-7/8' } }]) {
    const preview = async () => new Response(whole, { ...init, headers: { ...init.headers, 'Content-Type': 'application/pdf' } });
    const shown = await readShown('a.pdf', reads({ preview })) as { bytes: Uint8Array };
    expect([...shown.bytes]).toEqual([...whole]);
  }
});

test('a picture past what the screen unfolds is the copy the server made smaller', async () => {
  const preview = async () => new Response(pngBytes(300, 200));
  const over = [
    async () => new Response('x', { headers: { 'Content-Length': String(MAX_PICTURE_BYTES + 1) } }),
    async () => new Response(pngBytes(MAX_PICTURE_PIXELS / 1000 + 1, 1000)),
  ];
  for (const content of over) expect(await readShown('a.png', reads({ content, preview }))).toMatchObject({ kind: 'picture', reduced: true });
  const small = await readShown('a.png', reads({ content: async () => new Response(pngBytes(300, 200)) }));
  expect((small as { reduced?: boolean }).reduced).toBeUndefined();
});

test('a large Hangul document opens on a PC and is refused with the reason on a phone', async () => {
  const content = async () => new Response('hwp', { headers: { 'Content-Length': String(60 * 1024 * 1024) } });
  expect(await readShown('a.hwp', reads({ content }))).toMatchObject({ kind: 'hangul' });
  vi.stubGlobal('matchMedia', () => ({ matches: true }));
  await expect(readShown('a.hwp', reads({ content }))).rejects.toThrow('50');
});
