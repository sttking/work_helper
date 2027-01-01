// Purpose: incident — 2026-12-27: a person took a file open in the Canvas for one that cannot be copied: Ctrl+A chose the whole
// screen and nothing copied the file. What a drag puts on the clipboard is the browser's own: e2e/documents.mjs.
// Rule: CNM-I27
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import type { FileReads } from './document';
import { FileView } from './FileView';
import { MAX_SHOWN_BYTES } from './plainFile';

let copied: string[];
beforeEach(() => {
  copied = [];
  vi.stubGlobal('navigator', { ...navigator, clipboard: { writeText: async (text: string) => { copied.push(text); } } });
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const holding = (text: string): FileReads => ({
  content: async () => new Response(text), preview: async () => new Response('', { status: 404 }), frame: async () => ({ path: '' }),
});
const view = (name: string, text: string, before?: string) => render(
  <>
    <p>the conversation beside it</p>
    <FileView name={name} source={name} reads={holding(text)} onDownload={() => undefined}
      before={before === undefined ? undefined : { name: `earlier ${name}`, reads: holding(before) }} />
  </>);
const press = async (name: string) => {
  const button = await screen.findByRole('button', { name });
  await act(async () => { fireEvent.click(button); });
};

test('the whole file is copied as it is written, not as it is drawn', async () => {
  view('notes.md', '# Notes\n\n**12** rows\n');
  await press('Copy all');
  cleanup();
  // Drawn as a table, of which only so many rows.
  const csv = `a,"b,1"\n${'1,2\n'.repeat(1500)}`;
  view('sales.csv', csv);
  await press('Copy all');
  expect(copied).toEqual(['# Notes\n\n**12** rows\n', csv]);
});

test('beside an earlier version the newer one is copied, without the lines that went', async () => {
  view('notes.txt', 'one\nthree\n', 'one\ntwo\n');
  await screen.findByTestId('document-compared');
  await press('Copy all');
  expect(copied).toEqual(['one\nthree\n']);
});

test('of a file read only in part, the copy says it is a part', async () => {
  view('server.log', 'a line\n'.repeat(MAX_SHOWN_BYTES / 7 + 100));
  await press('Copy the part shown');
  expect(copied[0].length).toBeLessThanOrEqual(MAX_SHOWN_BYTES);
  expect(await screen.findByText('Only the part shown was copied. Download the file to get all of it.')).toBeTruthy();
});

test('an empty file has nothing to copy', async () => {
  view('empty.txt', '');
  await screen.findByTestId('document-plain');
  expect(screen.queryByTestId('document-copy')).toBeNull();
});

test('select all takes the file and not the screen, with a Korean keyboard too', async () => {
  view('config.json', '{"rows": 12}');
  const file = await screen.findByRole('region', { name: 'config.json' });
  for (const key of ['a', 'ㅁ']) {
    window.getSelection()!.removeAllRanges();
    expect(fireEvent.keyDown(file, { key, code: 'KeyA', ctrlKey: true })).toBe(false);
    expect(window.getSelection()!.toString()).toBe('{"rows": 12}');
  }
  expect(fireEvent.keyDown(file, { key: 'c', code: 'KeyC', ctrlKey: true })).toBe(true);
});
