// Purpose: boundary — a file an answer changed offers its changes in the Canvas, and is read again when an answer changes it.
// The marks on a drawn page are pdf.js's own layer: e2e/documents.mjs.
// Rule: CNM-I28
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { act as work, shownNow } from '../../screen/hands';
import { SessionScreen } from '../SessionScreen';
import type { StreamEvent } from '../types';

// jsdom 은 pdf.js 를 돌리지 못한다 — 여기서는 열리는 문서와 열리지 않는 문서만 가른다.
vi.mock('pdfjs-dist/legacy/build/pdf.mjs', () => ({
  version: '0',
  GlobalWorkerOptions: {},
  getDocument: ({ data }: { data: Uint8Array }) => {
    const text = new TextDecoder().decode(data);
    const page = { getViewport: () => ({ width: 100, height: 100 }), getTextContent: async () => ({ items: [{ str: text }] }) };
    return {
      promise: text.includes('LOCKED') ? Promise.reject(new Error('locked')) : Promise.resolve({ numPages: 1, getPage: async () => page }),
      destroy: async () => undefined,
    };
  },
}));

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let calls: string[];
let files: string[];
let contents: Record<string, string | object>;
const pdf = (text: string) => () => new Response(text, { headers: { 'Content-Type': 'application/pdf' } });

beforeEach(() => {
  calls = [];
  files = [];
  contents = {};
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    calls.push(url);
    if (url.endsWith('/stream')) {
      return new Response(new ReadableStream<Uint8Array>({
        start(controller) {
          push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
        },
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url.endsWith('/files')) return Response.json({ items: files.map((name) => ({ name })) });
    const name = new URL(url, 'http://x').searchParams.get('name');
    if (name !== null && name in contents) {
      const body = contents[name];
      if (typeof body === 'function') return body();
      return typeof body === 'string' ? new Response(body) : Response.json(body);
    }
    return new Response('{}', { status: 404 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

let seq = 0;
const made = (name: string) => act(async () => push({ seq: ++seq, type: 'node.completed', workflowId: `t${seq}`,
  node: { type: 'file', id: `f${seq}`, name, size: 10 } as StreamEvent['node'] }));

async function open(name: string) {
  seq = 0;
  render(<main><SessionScreen id="c1" /></main>);
  await waitFor(() => expect(calls).toContain('/api/sessions/c1/stream'));
  await made(name);
  fireEvent.click(await screen.findByTestId('file-f1'));
}

test('a file with an earlier version shows what differs, and one without offers nothing', async () => {
  files = ['outputs/note.txt', 'outputs/earlier versions/note (1).txt'];
  contents = { 'outputs/note.txt': '하나\n셋\n넷', 'outputs/earlier versions/note (1).txt': '하나\n둘\n셋' };
  await open('outputs/note.txt');
  expect((await screen.findByTestId('document-plain')).textContent).toContain('넷');
  fireEvent.click(await screen.findByTestId('canvas-changes'));

  const view = await screen.findByTestId('document-compared');
  expect([...view.querySelectorAll('del')].map((e) => e.textContent)).toEqual(['둘']);
  expect([...view.querySelectorAll('ins')].map((e) => e.textContent)).toEqual(['넷']);
  await waitFor(() => expect(screen.getByRole('status').textContent).toBe('Change 1 of 2'));
  fireEvent.click(screen.getByRole('button', { name: 'Next change' }));
  expect(screen.getByRole('status').textContent).toBe('Change 2 of 2');

  fireEvent.click(screen.getByTestId('canvas-changes'));
  expect(await screen.findByTestId('document-plain')).toBeTruthy();
});

test('a file that no answer changed offers no comparison', async () => {
  files = ['outputs/note.txt'];
  contents = { 'outputs/note.txt': '하나' };
  await open('outputs/note.txt');
  await screen.findByTestId('document-plain');
  await waitFor(() => expect(calls.some((c) => c.endsWith('/files'))).toBe(true));
  expect(screen.queryByTestId('canvas-changes')).toBeNull();
});

// Rule: QAP-C29
test('the changes are shown and gone through on the person\'s words, and it is told which one they are at', async () => {
  files = ['outputs/note.txt', 'outputs/earlier versions/note (1).txt'];
  contents = { 'outputs/note.txt': '하나\n셋\n넷', 'outputs/earlier versions/note (1).txt': '하나\n둘\n셋' };
  await open('outputs/note.txt');
  await screen.findByTestId('canvas-changes');
  const press = async (name: string) => {
    const item = shownNow().items.find((one) => one.name === name)!;
    expect(await work({ action: 'press', ref: item.ref })).toEqual({ ok: true });
  };
  await press('Show changes');
  await waitFor(() => expect(screen.getByRole('status').textContent).toBe('Change 1 of 2'));
  await press('Next change');
  expect(shownNow().items.find((one) => one.name === 'Next change')).toMatchObject({ kind: 'press', about: 'Change 2 of 2' });
  await press('Previous change');
  expect(screen.getByRole('status').textContent).toBe('Change 1 of 2');
  await press('Hide changes');
  expect(await screen.findByTestId('document-plain')).toBeTruthy();
});

test('a workbook marks the changed cells and says what was removed', async () => {
  const book = (...rows: string[][]) => ({ kind: 'sheets', styles: [], sheets: [{ name: '실적',
    rows: rows.map((r, i) => ({ n: i + 1, cells: r.map((text, at) => ({ at, text })) })) }] });
  files = ['outputs/earlier versions/a (1).xlsx'];
  contents = { 'outputs/a.xlsx': book(['지역', '값'], ['서울', '11'], ['대구', '30']),
    'outputs/earlier versions/a (1).xlsx': book(['지역', '값'], ['서울', '10'], ['부산', '20'], ['대구', '30']) };
  await open('outputs/a.xlsx');
  fireEvent.click(await screen.findByTestId('canvas-changes'));

  await waitFor(() => expect(document.querySelectorAll('.document-grid__changed')).toHaveLength(1));
  const cell = document.querySelector('.document-grid__changed')!;
  expect([cell.textContent, cell.getAttribute('title')]).toEqual(['11', 'Earlier: 10']);
  expect(screen.getByTestId('document-changes').textContent).toContain('부산 · 20');
});

test('sheets removed down to one are named, and the only sheet under a new name is not one of them', async () => {
  const book = (...names: string[]) => ({ kind: 'sheets', styles: [], sheets: names.map((name) => ({ name, rows: [{ n: 1, cells: [{ text: '값' }] }] })) });
  files = ['outputs/earlier versions/a (1).xlsx'];
  contents = { 'outputs/a.xlsx': book('A'), 'outputs/earlier versions/a (1).xlsx': book('A', 'B', 'C') };
  await open('outputs/a.xlsx');
  fireEvent.click(await screen.findByTestId('canvas-changes'));
  await waitFor(() => expect(screen.getByTestId('document-changes').textContent).toBe('Sheets removed: B, C'));

  cleanup();
  contents['outputs/earlier versions/a (1).xlsx'] = book('B');
  await open('outputs/a.xlsx');
  fireEvent.click(await screen.findByTestId('canvas-changes'));
  await waitFor(() => expect(screen.getByTestId('document-changes').textContent).toContain('No text differs.'));
});

test('an earlier PDF that cannot be opened is said, and the file stays drawn', async () => {
  files = ['outputs/earlier versions/a (1).pdf'];
  contents = { 'outputs/a.pdf': pdf('새 글'), 'outputs/earlier versions/a (1).pdf': pdf('LOCKED') };
  await open('outputs/a.pdf');
  fireEvent.click(await screen.findByTestId('canvas-changes'));
  expect(await screen.findByText('The earlier version could not be read, so there is nothing to compare with.')).toBeTruthy();
  expect(screen.queryByTestId('document-changes')).toBeNull();
  expect(screen.getByTestId('document-pages')).toBeTruthy();

  cleanup();
  contents['outputs/earlier versions/a (1).pdf'] = pdf('옛 글');
  await open('outputs/a.pdf');
  fireEvent.click(await screen.findByTestId('canvas-changes'));
  await waitFor(() => expect(screen.getByTestId('document-changes').textContent).toBe('Change 1 of 1'));
});

test('an earlier version read in another shape cannot be compared, and that is said', async () => {
  files = ['outputs/earlier versions/a (1).docx'];
  contents = { 'outputs/a.docx': pdf('새 글'), 'outputs/earlier versions/a (1).docx': { kind: 'text', text: '옛 글' } };
  await open('outputs/a.docx');
  fireEvent.click(await screen.findByTestId('canvas-changes'));
  expect(await screen.findByText('The earlier version could not be read, so there is nothing to compare with.')).toBeTruthy();
});

test('a workbook cut at its end names no pushed-out row as removed, and says how far it was compared', async () => {
  const book = (rows: number[]) => ({ kind: 'sheets', styles: [], sheets: [{ name: '실적', more: true,
    rows: rows.slice(0, 20).map((r, i) => ({ n: i + 1, cells: [{ text: `이름${r}` }, { at: 1, text: `${r}` }] })) }] });
  const all = Array.from({ length: 25 }, (_, i) => i);
  files = ['outputs/earlier versions/a (1).xlsx'];
  contents = { 'outputs/a.xlsx': book([0, 7777, ...all.slice(1)]), 'outputs/earlier versions/a (1).xlsx': book(all) };
  await open('outputs/a.xlsx');
  fireEvent.click(await screen.findByTestId('canvas-changes'));
  await waitFor(() => expect(screen.getByTestId('document-changes').textContent).toBe('Change 1 of 1 · Only the first part was compared.'));
});

test('an open file is read again when a later answer changes it', async () => {
  contents = { 'outputs/note.txt': '처음' };
  await open('outputs/note.txt');
  expect((await screen.findByTestId('document-plain')).textContent).toContain('처음');

  contents = { 'outputs/note.txt': '고친 것' };
  files = ['outputs/earlier versions/note (1).txt'];
  await made('outputs/note.txt');
  await waitFor(() => expect(screen.getByTestId('document-plain').textContent).toContain('고친 것'));
  expect(await screen.findByTestId('canvas-changes')).toBeTruthy();
});
