// Purpose: invariant — the console gives the person the page it shows as a file: it offers only the formats the server names, makes the
// file through the server as the person with the app's id or a draft's own document, keeps nothing the person did not approve, and offers
// the conversation one tool that starts the same and says the person is still to be asked.
// Rule: QAP-C44
import { act, cleanup, render, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import type { MenuItem } from '../components/Menu';
import { AppTools } from './appTools';
import { PageAnswers } from './pageAnswers';
import { forgetFormats, usePageFiles, type PageFilesOptions } from './pageFiles';

let formats: unknown;
let calls: Record<string, unknown>[];
let answer: () => Response;
const done = (structured: unknown) => Response.json({ status: 'done', text: '', structured });

beforeEach(() => {
  forgetFormats();
  formats = { formats: ['html', 'pdf', 'pptx', 'exe'] };
  calls = [];
  answer = () => done({ file: { name: 'Board.pdf', base64: btoa('%PDF-1.7') } });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    if (url === '/api/page-files/formats') return Response.json(formats);
    calls.push(JSON.parse(String(init?.body)));
    return answer();
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

/** The console around a page whose side of the port is `page`. */
async function show(own: boolean, over: Partial<PageFilesOptions> = {}) {
  const tools = new AppTools(() => undefined);
  const save = vi.fn<PageFilesOptions['save']>(async () => 'saved');
  const options: PageFilesOptions = { app: 'monthly', title: 'Board', answers: () => [], save, ...over };
  let port: MessagePort | null = null;
  let greeting: Record<string, unknown> = {};
  const heard: Record<string, any>[] = [];
  const at = document.createElement('iframe');
  Object.defineProperty(at, 'contentWindow', { value: { postMessage: (data: Record<string, unknown>, _: string, [given]: MessagePort[]) => {
    greeting = data;
    port = given;
    given.onmessage = (e) => heard.push(e.data);
    given.postMessage({ own });
  } } });
  let shown: MenuItem[] = [];
  let opened = () => undefined as void;
  function Console() {
    const files = usePageFiles(() => at, options, () => tools);
    shown = files.items;
    opened = files.opened;
    return null;
  }
  render(<Console />);
  await act(async () => opened());
  return { tools, save, heard, items: () => shown, greeting: () => greeting, page: (message: unknown) => port?.postMessage(message), stands: () => port !== null };
}
const next = async (heard: Record<string, any>[], what: (m: Record<string, any>) => boolean) => {
  await waitFor(() => expect(heard.some(what)).toBe(true));
  return heard.find(what) as Record<string, any>;
};

test('the menu holds the formats the server names, and none where the page has a Share of its own', async () => {
  const draft = await show(false);
  await waitFor(() => expect(draft.items().map((i) => i.label)).toEqual(['PPT', 'PDF', 'HTML']));
  expect(draft.greeting()).toMatchObject({ type: 'quring-page-files', formats: ['pptx', 'pdf', 'html'], title: 'Board' });

  const report = await show(true);
  await waitFor(async () => expect(await report.tools.list(10)).toHaveLength(1));
  expect(report.items()).toEqual([]);
});

test('where no format is open the page is not even told, and the conversation gets no tool', async () => {
  formats = { formats: [] };
  const { items, stands, tools } = await show(false);
  await new Promise((r) => setTimeout(r, 20));
  expect(stands()).toBe(false);
  expect(items()).toEqual([]);
  expect(await tools.list(10)).toEqual([]);
});

test('what the page asks to be made is made as the person, a file of the app is read for it, and its file is saved only once they approve it', async () => {
  const { heard, page, save, items } = await show(false, { read: async (url) => (url.endsWith('/style.css') ? 'data:text/css,a{}' : null) });
  await waitFor(() => expect(items()).toHaveLength(3));
  act(() => items()[1].onSelect());
  expect(await next(heard, (m) => m.make === 'pdf')).toMatchObject({ make: 'pdf' });

  page({ ask: 1, call: { name: 'ExportReportPptx', arguments: { deck: { slides: [] } } } });
  expect((await next(heard, (m) => m.answer === 1)).result.data).toEqual({ file: { name: 'Board.pdf', base64: btoa('%PDF-1.7') } });
  expect(calls).toEqual([{ app: 'monthly', name: 'ExportReportPptx', arguments: { deck: { slides: [] } } }]);

  page({ ask: 4, read: 'http://x/style.css' });
  expect((await next(heard, (m) => m.answer === 4)).result).toBe('data:text/css,a{}');
  page({ ask: 5, read: 'http://elsewhere/' });
  expect((await next(heard, (m) => m.answer === 5)).result).toBeNull();

  save.mockResolvedValueOnce('declined');
  page({ ask: 2, save: { uri: 'Board.pdf', mimeType: 'application/pdf', blob: btoa('%PDF-1.7') } });
  expect((await next(heard, (m) => m.answer === 2)).error).toContain('denied');
  expect(save.mock.calls[0][0]).toMatchObject({ name: 'Board.pdf', mimeType: 'application/pdf' });

  // The bytes are checked as those of any file of an app.
  page({ ask: 3, save: { uri: 'Board.pdf', mimeType: 'application/pdf', blob: btoa('MZ not a pdf') } });
  expect((await next(heard, (m) => m.answer === 3)).error).toBeTruthy();
  expect(save).toHaveBeenCalledTimes(1);
});

test('the HTML of a draft is its own document with what it read', async () => {
  answer = () => done({ file: { name: 'Board.html', text: '<html></html>' } });
  const read = [{ name: 'ReadDataEndpoint', arguments: { endpointId: 'ep-1' }, result: { content: [], isError: false } }];
  const { heard, page, save, items } = await show(false, { app: undefined, html: () => '<p>draft</p>', answers: () => read });
  await waitFor(() => expect(items()).toHaveLength(3));
  act(() => items()[2].onSelect());
  const { id } = await next(heard, (m) => m.make === 'html');
  page({ done: id, datasets: {} });
  await waitFor(() => expect(save).toHaveBeenCalled());
  expect(calls[0]).toMatchObject({ name: 'ExportReportHtml', arguments: { html: '<p>draft</p>', title: 'Board', answers: read } });
  expect(calls[0]).not.toHaveProperty('app');
  expect(save.mock.calls[0][0]).toMatchObject({ name: 'Board.html', mimeType: 'text/html', text: '<html></html>' });
});

test('the conversation starts a file or holds a screen, is told the person is asked, and hears why the page could not', async () => {
  const { tools, heard, page } = await show(true);
  await waitFor(async () => expect(await tools.list(10)).toHaveLength(1));
  expect((await tools.list(10))[0].inputSchema).toMatchObject({ properties: { format: { enum: ['pptx', 'pdf', 'html'] } } });

  const held = tools.call('save_as_file', { format: 'pdf', add: true }, 500);
  const first = await next(heard, (m) => m.make === 'pdf');
  expect(first).toMatchObject({ now: true, add: true });
  page({ done: first.id, slides: 1, pages: 3 });
  expect((await held).content[0].text).toContain('held as number 1');

  const made = tools.call('save_as_file', { format: 'pdf' }, 500);
  const second = await next(heard, (m) => m.make === 'pdf' && m.add === false);
  page({ done: second.id, slides: 2, pages: 5 });
  expect((await made).content[0].text).toMatch(/2 screen\(s\), 5 page\(s\).*asked on their screen/);

  const failed = tools.call('save_as_file', { format: 'pptx' }, 500);
  page({ done: (await next(heard, (m) => m.make === 'pptx')).id, error: 'still loading' });
  expect(await failed).toMatchObject({ isError: true, content: [{ text: 'still loading' }] });
  await expect(tools.call('save_as_file', { format: 'exe' }, 500)).rejects.toMatchObject({ reason: 'bad-arguments' });
});

test('of the reads of a page the last answer of each is kept, and no failed one', () => {
  const kept = new PageAnswers();
  const ok = (text: string) => ({ content: [{ type: 'text' as const, text }], isError: false });
  kept.add('Read', { id: 1 }, ok('old'));
  kept.add('Read', { id: 2 }, ok('other'));
  kept.add('Read', { id: 1 }, ok('new'));
  kept.add('Read', { id: 3 }, { ...ok('refused'), isError: true });
  expect(kept.all().map((a) => [a.arguments.id, a.result.content[0].text])).toEqual([[2, 'other'], [1, 'new']]);
  for (let i = 0; i < 250; i++) kept.add('Read', { id: `n${i}` }, ok('x'));
  expect(kept.all()).toHaveLength(200);
  expect(kept.all()[0].arguments.id).toBe('n50');
});
