// Purpose: invariant — what a video or sound file is comes from its bytes, never from its name.
// Rule: CNM-I27
import { Blob as NodeBlob } from 'node:buffer';
import { expect, test } from 'vitest';
import { hasPictures, mediaOf, mediaType } from './media';

const bytes = (...parts: (string | number)[]) => Uint8Array.from(parts.flatMap((p) => (typeof p === 'number' ? [p] : [...p].map((c) => c.charCodeAt(0)))));

test.each([
  ['video/mp4', bytes(0, 0, 0, 24, 'ftypisom')],
  ['video/mp4', bytes(0, 0, 0, 20, 'ftypqt  ')],
  ['audio/mp4', bytes(0, 0, 0, 24, 'ftypM4A ')],
  ['video/webm', bytes(0x1a, 0x45, 0xdf, 0xa3)],
  ['audio/wav', bytes('RIFF', 0, 0, 0, 0, 'WAVE')],
  ['audio/mpeg', bytes('ID3', 4)],
  ['audio/mpeg', bytes(0xff, 0xfb, 0x90)],
  ['audio/ogg', bytes('OggS', ...Array<number>(24).fill(0), 1, 'vorbis')],
  [null, bytes(0xff, 0xd8, 0xff)],
  [null, bytes('<html>')],
  [null, bytes()],
])('%s', (type, head) => { expect(mediaType(head)).toBe(type); });

test('a type the server names is not kept', async () => {
  const blob = await mediaOf(new Response(bytes(0, 0, 0, 24, 'ftypisom'), { headers: { 'Content-Type': 'text/html' } }));
  expect(blob?.type).toBe('video/mp4');
  expect(await mediaOf(new Response('<script>'))).toBeNull();
});

test('a file says whether it holds a moving picture, wherever its index stands', async () => {
  const box = (kind: string, ...body: (string | number)[]) => {
    const inside = bytes(...body);
    return [0, 0, 0, inside.length + 8, kind, ...inside];
  };
  const track = (kind: string) => box('moov', 'hdlr', 0, 0, 0, 0, 0, 0, 0, 0, kind);
  const file = (...parts: (string | number)[]) => new NodeBlob([bytes(...box('ftyp', 'isom'), ...parts)], { type: 'video/mp4' }) as unknown as Blob;
  expect(await hasPictures(file(...box('mdat', 'vide'), ...track('vide')))).toBe(true);
  expect(await hasPictures(file(...track('soun')))).toBe(false);
  expect(await hasPictures(file(0, 0, 0, 2, 'free'))).toBe(false);
});
