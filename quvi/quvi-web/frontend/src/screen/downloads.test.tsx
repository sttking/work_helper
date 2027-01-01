// Purpose: invariant — asked in words, only a file the screen offers is saved, the one that was meant, and it is told as saved only once it is.
// Rule: QAP-C41
import { cleanup, render } from '@testing-library/react';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { download, saveByHand, useDownload, type Offer } from './downloads';
import { act } from './hands';

let saved: string[];
beforeEach(() => { saved = []; });
afterEach(() => { cleanup(); vi.useRealTimers(); });

function File({ name, save, ...rest }: Partial<Offer> & { name: string }) {
  return <button ref={useDownload({ what: 'file', name, save: save ?? (() => { saved.push(name); return Promise.resolve(); }), ...rest })}>{name}</button>;
}

it('takes the one that is called so, however its name is written, and asks when several fit', async () => {
  render(<main><File name="outputs/May_Sales Report.xlsx" /><File name="outputs/May_Sales Report (old).xlsx" /><File name="stock.csv" /></main>);
  expect(await download('file', 'may sales report')).toEqual({ kind: 'ok', name: 'outputs/May_Sales Report.xlsx' });
  expect(await download('file', 'report')).toMatchObject({ kind: 'several', names: ['outputs/May_Sales Report.xlsx', 'outputs/May_Sales Report (old).xlsx'] });
  expect(await download('file')).toMatchObject({ kind: 'several' });
  expect(await download('file', 'people')).toMatchObject({ kind: 'none' });
  expect(saved).toEqual(['outputs/May_Sales Report.xlsx']);
});

it('takes the open one when none is named, and nothing that has left the screen', async () => {
  const { rerender } = render(<main><File name="a.csv" /><File name="b.csv" /><File name="b.csv" open /></main>);
  expect(await download('file')).toEqual({ kind: 'ok', name: 'b.csv' });
  rerender(<main />);
  expect(await download('file')).toEqual({ kind: 'none', names: [] });
  expect(saved).toEqual(['b.csv']);
});

it('says why it was refused, what is still coming, and that a question of the screen comes first', async () => {
  render(<main><File name="refused.csv" save={() => Promise.reject(new TypeError('x'))} /><File name="slow.csv" save={() => new Promise(() => undefined)} />
    <File what="data" name="xlsx" save={() => { document.body.insertAdjacentHTML('beforeend', '<div id="ask" aria-modal="true"></div>'); return new Promise(() => undefined); }} />
    <File what="data" name="csv" save={() => Promise.resolve('refused' as const)} /></main>);
  expect(await act({ action: 'download', value: 'refused' })).toMatchObject({ ok: false, reason: 'failed', error: expect.stringContaining('could not be downloaded: ') });
  expect(await act({ action: 'download', ref: 'data', value: 'csv' })).toMatchObject({ ok: false, reason: 'failed' });
  expect(await act({ action: 'download', ref: 'data' })).toMatchObject({ ok: false, reason: 'held', error: expect.stringContaining('asks them something') });
  document.getElementById('ask')!.remove();
  vi.useFakeTimers({ toFake: ['setTimeout', 'performance'] });
  const slow = act({ action: 'download', value: 'slow' });
  await vi.advanceTimersByTimeAsync(9_000);
  expect(await slow).toEqual({ ok: true, downloaded: { name: 'slow.csv', coming: true } });
});

it('tells on the screen that a file they pressed to save did not come', async () => {
  saveByHand(() => Promise.reject(new TypeError('Failed to fetch')));
  await vi.waitFor(() => expect(document.body.textContent).toContain('Could not connect'));
});
