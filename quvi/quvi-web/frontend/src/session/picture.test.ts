import { expect, test } from 'vitest';
import { MAX_PICTURE_BYTES, MAX_PICTURE_PIXELS, mayBePicture, pictureFacts, pictureOf } from './picture';
import { pngBytes } from './testPictures';

// invariant — only a PNG, JPEG, GIF or WebP by its own bytes is drawn: a file that may carry a script, one that would unfold into more
// pixels than a tab can hold, one that is not the file the message sent, and one the person may not read stay a named file.
// Rule: CNM-I26

const ascii = (s: string) => Array.from(s, (c) => c.charCodeAt(0));
const answer = (bytes: Uint8Array<ArrayBuffer>, init?: ResponseInit) => new Response(bytes, init);

test('the four formats are told, with their size, from their bytes', () => {
  expect(pictureFacts(pngBytes(640, 480))).toEqual({ type: 'image/png', width: 640, height: 480 });
  expect(pictureFacts(new Uint8Array([...ascii('GIF89a'), 0x40, 0x01, 0xf0, 0x00]))).toEqual({ type: 'image/gif', width: 320, height: 240 });
  // APP0, a Huffman table (which is no size), a fill byte, then a progressive frame.
  expect(pictureFacts(new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 0, 4, 1, 2, 0xff, 0xc4, 0, 3, 9, 0xff, 0xff, 0xc2, 0, 11, 8, 0x04, 0x38, 0x07, 0x80, 3])))
    .toEqual({ type: 'image/jpeg', width: 1920, height: 1080 });
  const webp = (kind: string, rest: number[]) => new Uint8Array([...ascii('RIFF'), 0, 0, 0, 0, ...ascii('WEBP'), ...ascii(kind), 0, 0, 0, 0, ...rest]);
  expect(pictureFacts(webp('VP8X', [0, 0, 0, 0, 0x7f, 0x02, 0, 0xdf, 0x01, 0]))).toEqual({ type: 'image/webp', width: 640, height: 480 });
  expect(pictureFacts(webp('VP8L', [0x2f, 0x7f, 0xc2, 0x77, 0]))).toEqual({ type: 'image/webp', width: 640, height: 480 });
  expect(pictureFacts(webp('VP8 ', [0, 0, 0, 0x9d, 0x01, 0x2a, 0x80, 0x02, 0xe0, 0x01]))).toEqual({ type: 'image/webp', width: 640, height: 480 });
});

test('an SVG is never a picture, whatever its name says, and neither is a header cut short', async () => {
  expect(mayBePicture('drawing.svg', 10)).toBe(false);
  const svg = new TextEncoder().encode('<svg xmlns="http://www.w3.org/2000/svg"><script>1</script></svg>');
  expect(await pictureOf(answer(svg, { headers: { 'Content-Type': 'image/png' } }), svg.length)).toBeNull();
  expect(pictureFacts(pngBytes().subarray(0, 18))).toBeNull();
  expect(pictureFacts(new Uint8Array([0xff, 0xd8, 0xff]))).toBeNull();
  expect(pictureFacts(new Uint8Array())).toBeNull();
});

test('what is drawn has the type its bytes say, not the one the server or the name says', async () => {
  const blob = await pictureOf(answer(pngBytes(), { headers: { 'Content-Type': 'text/html' } }));
  expect(blob?.type).toBe('image/png');
});

test('a picture too large, by bytes or once unfolded, is left a file', async () => {
  expect(mayBePicture('a.png', MAX_PICTURE_BYTES)).toBe(true);
  expect(mayBePicture('a.png', MAX_PICTURE_BYTES + 1)).toBe(false);
  expect(await pictureOf(answer(pngBytes(), { headers: { 'Content-Length': String(MAX_PICTURE_BYTES + 1) } }))).toBeNull();
  expect(await pictureOf(answer(pngBytes(MAX_PICTURE_PIXELS / 1000, 1000)))).not.toBeNull();
  expect(await pictureOf(answer(pngBytes(MAX_PICTURE_PIXELS / 1000 + 1, 1000)))).toBeNull();
});

test('a file that took the name of the one sent, one gone, and one that may not be read draw nothing', async () => {
  expect(await pictureOf(answer(pngBytes()), pngBytes().length)).not.toBeNull();
  expect(await pictureOf(answer(pngBytes()), pngBytes().length + 1)).toBeNull();
  for (const status of [403, 404]) expect(await pictureOf(answer(pngBytes(), { status }))).toBeNull();
});
