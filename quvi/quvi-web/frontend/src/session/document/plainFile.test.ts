import { expect, test } from 'vitest';
import { decodeText, readText, sheetOfCsv } from './plainFile';

// Purpose: boundary — the bytes of a file someone else made: what is text and in which encoding, where a long one is cut, and how a
// spreadsheet program writes a CSV.
// Rule: CNM-I27

const utf8 = (s: string) => new TextEncoder().encode(s);
const cells = (text: string, tabs = false) => (sheetOfCsv({ text, cut: false }, tabs).rows ?? []).map((r) => [r.n, ...(r.cells ?? []).map((c) => `${c.at}:${c.text}`)]);

test('text is told from the bytes, in the encodings Korean files come in', () => {
  expect(decodeText(utf8('\ufeff가나'))).toBe('가나');
  expect(decodeText(new Uint8Array([0xb0, 0xa1, 0x2c, 0xb3, 0xaa]))).toBe('가,나');
  expect(decodeText(new Uint8Array([0xff, 0xfe, 0x00, 0xac]))).toBe('가');
  expect(decodeText(new Uint8Array([0x50, 0x4b, 3, 4, 0, 0]))).toBeNull();
  expect(decodeText(new Uint8Array([0xb0, 0xa1, 0x01]))).toBeNull();
  expect(decodeText(new Uint8Array([0xff, 0xff, 0xff]))).toBeNull();
});

test('a long file is read only up to the limit, ends at a whole line, and a letter cut in half breaks nothing', async () => {
  let given = 0;
  const line = utf8('가나다\n');
  const endless = new Response(new ReadableStream<Uint8Array>({ pull(c) { given += line.length; c.enqueue(line); } }));
  const read = await readText(endless, 25);
  expect(read).toEqual({ text: '가나다\n가나다\n', cut: true });
  expect(given).toBeLessThan(100);
  expect(await readText(new Response('짧은 글'), 25)).toEqual({ text: '짧은 글', cut: false });
});

test('a CSV keeps separators, line breaks and quotes that stand inside a value', () => {
  expect(cells('a,"b,1\n2","c ""d"""\r\n,,\n3,,5\n')).toEqual([[1, '0:a', '1:b,1\n2', '2:c "d"'], [3, '0:3', '2:5']]);
  expect(cells('a;b,c;d\n')).toEqual([[1, '0:a', '1:b,c', '2:d']]);
  expect(cells('a,b\tc', true)).toEqual([[1, '0:a,b', '1:c']]);
  expect(cells('a,"never closed\nb')).toEqual([[1, '0:a', '1:never closed\nb']]);
  expect(cells('')).toEqual([]);
});

test('a CSV past the range is cut and says so', () => {
  const long = sheetOfCsv({ text: 'x\n'.repeat(1001), cut: false });
  expect([long.rows?.length, long.more]).toEqual([1000, true]);
  expect(sheetOfCsv({ text: 'x\n'.repeat(1000), cut: false }).more).toBe(false);
  const wide = sheetOfCsv({ text: Array(101).fill('x').join(','), cut: false });
  expect([wide.rows?.[0].cells?.length, wide.more]).toEqual([100, true]);
});
