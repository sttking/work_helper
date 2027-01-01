// Purpose: boundary — what each kind of file and each refusal looks like beside the conversation. pdf.js itself draws in
// a real browser: e2e/documents.mjs.
// Rule: CNM-I27
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from '../SessionScreen';
import type { StreamEvent } from '../types';
import { columnName, spansOf } from './SheetBook';

const encoder = new TextEncoder();
let push: (event: StreamEvent) => void;
let calls: string[];
let preview: () => Response;

beforeEach(() => {
  calls = [];
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    calls.push(url);
    if (url.endsWith('/stream')) {
      return new Response(new ReadableStream<Uint8Array>({
        start(controller) {
          push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
        },
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url.includes('/files/preview?')) return preview();
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

async function open(name: string) {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls).toContain('/api/sessions/c1/stream'));
  await act(async () => push({ seq: 1, type: 'node.completed', workflowId: 't1',
    node: { type: 'file', id: 'f1', name, size: 10 } as StreamEvent['node'] }));
  fireEvent.click(await screen.findByTestId('file-f1'));
}

test('a workbook stands in the Canvas sheet by sheet, and is not offered as an app', async () => {
  // What the server leaves out is the default: at 0, not hidden, no style.
  preview = () => Response.json({ kind: 'sheets', styles: [{ bold: true }], sheets: [
    { name: '요약', columns: [{ at: 1, hidden: true }], merges: [[1, 0, 1, 3]], drawings: true,
      rows: [{ n: 1, cells: [{ text: '제목', style: 0 }] }, { n: 2, hidden: true, cells: [{ text: '숨긴 행' }] },
        { n: 3, cells: [{ text: '서울' }, { at: 1, text: '숨긴 열' }, { at: 2, text: '1,204' }] }] },
    { name: '둘째', more: true, rows: [{ n: 1, cells: [{ text: '둘째 값' }] }] },
    { name: '빈 시트' },
  ] });
  await open('outputs/실적.xlsx');

  const view = within(await screen.findByTestId('document-sheets'));
  expect(calls.filter((c) => c.includes('/preview?'))).toEqual([`/api/sessions/c1/files/preview?name=${encodeURIComponent('outputs/실적.xlsx')}`]);
  expect(view.getByText('제목').getAttribute('colspan')).toBe('2');
  expect(view.getByText('1,204')).toBeTruthy();
  expect(view.queryByText('숨긴 행')).toBeNull();
  expect(view.queryByText('숨긴 열')).toBeNull();
  expect(view.getByTestId('document-note').textContent).toContain('Charts');
  expect(screen.queryByTestId('canvas-save')).toBeNull();
  expect(screen.getByTestId('canvas-download')).toBeTruthy();

  fireEvent.click(view.getByRole('tab', { name: '둘째' }));
  expect(view.getByText('둘째 값')).toBeTruthy();
  expect(view.getByTestId('document-note').textContent).toContain('first part');
  fireEvent.click(view.getByRole('tab', { name: '빈 시트' }));
  expect(view.getByTestId('document-note').textContent).toContain('empty');
});

test('a document in a font the server lacks says which, and one in fonts it has says nothing', async () => {
  const pages = (headers: Record<string, string>) => () => new Response('%PDF-1.4', { headers: { 'Content-Type': 'application/pdf', ...headers } });
  preview = pages({ 'X-Quring-Missing-Fonts': `${encodeURIComponent('배민 한나')},Gotham%2C%20Book` });
  await open('outputs/발표.pptx');
  expect((await screen.findByTestId('document-note')).textContent).toContain('(배민 한나, Gotham, Book)');

  preview = pages({});
  fireEvent.click(screen.getByRole('button', { name: 'Reload' }));
  await waitFor(() => expect(screen.queryByTestId('document-note')).toBeNull());
});

test('a refusal says its reason and offers the download', async () => {
  preview = () => Response.json({ code: 'preview.tooLarge', message: 'x', details: { maxBytes: 5 * 1024 * 1024 } }, { status: 413 });
  await open('outputs/큰.docx');
  const refused = await screen.findByTestId('document-refused');
  expect(refused.textContent).toContain('5.0 MB');
  expect(refused.textContent).toContain('큰.docx');

  preview = () => Response.json({ code: 'preview.locked', message: 'x' }, { status: 422 });
  fireEvent.click(screen.getByRole('button', { name: 'Reload' }));
  await waitFor(() => expect(screen.getByTestId('document-refused').textContent).toContain('password'));

  fireEvent.click(within(screen.getByTestId('document-refused')).getByRole('button'));
  await waitFor(() => expect(calls.some((c) => c.includes('/files/content?'))).toBe(true));
});

test('where nothing turns a document into pages its text stands with a word on what is missing', async () => {
  preview = () => Response.json({ kind: 'text', text: '본문입니다' });
  await open('outputs/글.docx');
  const view = await screen.findByTestId('document-text');
  expect(view.textContent).toContain('본문입니다');
  expect(view.textContent).toContain('only its text');
});

test('merges listed over each other without end do not hold the tab', () => {
  // Each starts on a cell none before it covered and covers all below; worked through in full they are a hundred million cells.
  const merges = Array.from({ length: 2000 }, (_, i): [number, number, number, number] => [1000 - (i % 1000), i < 1000 ? 1 : 0, 1000, 100]);
  expect(spansOf(merges, 1000, 99, () => false, () => false).spans.size).toBeLessThan(100);
});

test('columns are named as Excel names them', () => {
  expect([0, 25, 26, 51, 52, 701, 702].map(columnName)).toEqual(['A', 'Z', 'AA', 'AZ', 'BA', 'ZZ', 'AAA']);
});
