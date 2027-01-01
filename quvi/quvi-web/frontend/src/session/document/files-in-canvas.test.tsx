// Purpose: invariant — pressing any file of a conversation opens it in the Canvas and downloads nothing; the download stands in one
// place for all of them; a page nobody here wrote gets no way to ask this screen for anything.
// Rule: CNM-I26, CNM-I27
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import markedSource from '@vendor/shared-js/vendor/marked.min.js?raw';
import { afterEach, beforeAll, beforeEach, expect, test, vi } from 'vitest';
import { SessionScreen } from '../SessionScreen';
import { pngBytes } from '../testPictures';
import type { StreamEvent } from '../types';

const encoder = new TextEncoder();
const ZIP = new Uint8Array([0x50, 0x4b, 3, 4, 0, 0, 0, 0]);
const FILES: Record<string, BodyInit> = {
  'outputs/정리.md': '# 제목\n\n- 하나\n\n![가격표](/api/me) ![밖](https://example.com/x.png)',
  'outputs/표.csv': '지역,매출\n서울,"1,204"\n',
  'outputs/run.log': 'line 1\nline 2',
  'Dockerfile': 'FROM scratch',
  'outputs/묶음.zip': ZIP,
  '문서.hwp': new Uint8Array([0xd0, 0xcf, 0x11, 0xe0, 0, 0]),
  'outputs/그림.svg': '<svg onload="x()"/>',
  'outputs/그림.png': pngBytes(),
  '받은.html': '<h1>받은 페이지</h1>',
  '편지.eml': 'Subject: x',
  'outputs/빈.txt': '',
  'outputs/영상.mp4': new Uint8Array([0, 0, 0, 24, ...encoder.encode('ftypisom'), 0, 0]),
  'outputs/녹음.wav': encoder.encode('RIFF\0\0\0\0WAVEfmt '),
  'outputs/가짜.mp4': 'not a video',
};
let push: (event: StreamEvent) => void;
let calls: { url: string; body?: unknown }[];
let saved: ReturnType<typeof vi.fn<(name: string) => void>>;
let canvas: () => Response;
let page: () => Response;
let preview: () => Response;

beforeAll(() => {
  // The vendor script stands `marked` on the global — what the page's <script> does, and jsdom does not run.
  (0, eval)(markedSource);
});
beforeEach(() => {
  calls = [];
  saved = vi.fn();
  canvas = () => new Response('<h1>만든 페이지</h1>');
  page = () => new Response('<h1>받은 페이지</h1>', { headers: { 'X-Quring-Left-Out': '2' } });
  preview = () => Response.json({ kind: 'archive', entries: [{ name: '보고/매출.xlsx', size: 2048 }], files: 3, locked: true });
  vi.stubGlobal('URL', Object.assign(URL, { createObjectURL: () => 'blob:x', revokeObjectURL: () => undefined }));
  vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function click(this: HTMLAnchorElement) { saved(this.download); });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, body: init?.body });
    if (url.endsWith('/stream')) {
      return new Response(new ReadableStream<Uint8Array>({
        start(controller) { push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`)); },
      }), { headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url === '/api/sessions/c1/files') return Response.json({ items: Object.keys(FILES).map((name) => ({ name, size: 2048, attached: !name.startsWith('outputs/') })) });
    if (url.endsWith('/canvas-frames')) return Response.json({ path: '/api/canvas-frames/tok' });
    if (url.includes('/canvas?')) return canvas();
    if (url.includes('/files/page?')) return page();
    if (url.includes('/files/preview?')) return preview();
    if (url.includes('/files/content?')) return new Response(FILES[new URLSearchParams(url.split('?')[1]).get('name')!]);
    return Response.json({});
  }));
});
afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

async function conversation(names = Object.keys(FILES), size = 2048) {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(push).toBeTruthy());
  const sent = names.filter((n) => !n.startsWith('outputs/'));
  await act(async () => [
    { seq: 1, type: 'workflow.started', workflowId: 't1' },
    { seq: 2, type: 'message.completed', workflowId: 't1', message: { type: 'userMessage', id: 'u1', text: 'look', attachments: sent.map((name) => ({ name, size: 2048 })) } },
    ...names.filter((n) => n.startsWith('outputs/')).map((name, i) => ({ seq: 3 + i, type: 'node.completed', workflowId: 't1', node: { type: 'file', id: name, name, size } })),
  ].forEach((e) => push(e as StreamEvent)));
}

async function press(name: string) {
  const title = name.split('/').pop()!;
  const card = name.startsWith('outputs/') ? await screen.findByTestId(`file-${name}`)
    : await waitFor(() => within(screen.getByTestId('sent-u1')).getByText(title).closest('button')!);
  await act(async () => { fireEvent.click(card.closest('button') ?? card.querySelector('button')!); });
  return within((await screen.findAllByTestId('canvas-view')).find((view) => view.classList.contains('active'))!);
}

// 파일마다 시험 하나다 — 한 시험이 모두 열면 파일이 늘수록 길어진다.
test.each<[string, string, string]>([
  ['outputs/정리.md', 'document-markdown', '제목'], ['outputs/표.csv', 'document-sheets', '1,204'], ['outputs/run.log', 'document-plain', 'line 2'],
  ['Dockerfile', 'document-plain', 'FROM scratch'], ['outputs/그림.svg', 'document-plain', '<svg onload="x()"/>'],
  ['outputs/묶음.zip', 'document-archive', '보고/매출.xlsx2 KB'], ['문서.hwp', 'document-refused', '문서.hwpHWP · 2 KB'],
  ['outputs/빈.txt', 'document-plain', 'empty'], ['받은.html', 'document-frame', ''], ['편지.eml', 'document-frame', ''],
  ['outputs/영상.mp4', 'document-media', ''], ['outputs/녹음.wav', 'document-media', ''], ['outputs/가짜.mp4', 'document-refused', 'cannot play'],
])('%s opens in the Canvas, and is downloaded from the place every file is', async (name, view, words) => {
  await conversation([name]);
  const pane = await press(name);
  expect((await pane.findByTestId(view)).textContent).toContain(words);
  expect(saved).not.toHaveBeenCalled();
  expect(screen.queryByTestId('canvas-save')).toBeNull();
  fireEvent.click(screen.getByTestId('canvas-download'));
  await waitFor(() => expect(saved).toHaveBeenCalledWith(name.split('/').pop()));
});

test('another file pressed stands in front in a tab of its own, and the download is its own', async () => {
  await conversation(['outputs/run.log', 'outputs/묶음.zip']);
  await (await press('outputs/run.log')).findByTestId('document-plain');
  const pane = await press('outputs/묶음.zip');
  await pane.findByTestId('document-archive');
  expect(pane.queryByTestId('document-plain')).toBeNull();
  expect(screen.getAllByTestId('canvas-tab')).toHaveLength(2);
  fireEvent.click(screen.getByTestId('canvas-download'));
  await waitFor(() => expect(saved).toHaveBeenCalledWith('묶음.zip'));
});

test('a picture opens there too', async () => {
  await conversation(['outputs/그림.png'], pngBytes().length);
  fireEvent.click(await screen.findByRole('button', { name: 'View 그림.png' }));
  expect(await within(await screen.findByTestId('document-picture')).findByRole('img', { name: '그림.png' })).toBeTruthy();
});

test('a video waits for the person to play it, a sound file has a player of its own, and one the browser cannot play says so', async () => {
  await conversation(['outputs/영상.mp4', 'outputs/녹음.wav']);
  const sound = await (await press('outputs/녹음.wav')).findByLabelText('녹음.wav');
  expect(sound.tagName).toBe('AUDIO');
  const pane = await press('outputs/영상.mp4');
  const video = await pane.findByLabelText<HTMLVideoElement>('영상.mp4');
  expect([video.tagName, video.controls, video.autoplay]).toEqual(['VIDEO', true, false]);
  fireEvent.error(video);
  expect((await pane.findByTestId('document-refused')).textContent).toContain('cannot play');
});

test('what a Markdown file points at is named, not fetched', async () => {
  await conversation(['outputs/정리.md']);
  const view = await (await press('outputs/정리.md')).findByTestId('document-markdown');
  await waitFor(() => expect(view.querySelector('h1')).toBeTruthy());
  expect(view.querySelector('img')).toBeNull();
  expect(view.textContent).toContain('가격표');
});

test('an attached page runs shut in: scripts only, and nothing in it to ask this screen with', async () => {
  await conversation(['받은.html']);
  const frame = await (await press('받은.html')).findByTestId('document-frame');
  expect(frame.getAttribute('sandbox')).toBe('allow-scripts');
  expect(frame.getAttribute('src')).toBe('/api/canvas-frames/tok');
  const handed = String(calls.find((c) => c.url.endsWith('/canvas-frames'))!.body);
  expect(screen.getByTestId('document-note').textContent).toContain('2');
  expect(handed).toContain('<h1>받은 페이지</h1>');
  expect(handed).toContain("connect-src 'none'");
  expect(handed).not.toContain('qp-port');
});

test('a page the agent made, pressed as a file, is the draft it is from its own box', async () => {
  FILES['outputs/r/index.html'] = '';
  await conversation(['outputs/r/index.html']);
  await press('outputs/r/index.html');
  const frame = await screen.findByTestId('canvas-frame');
  await waitFor(() => expect(frame.getAttribute('src')).toMatch(/^\/api\/canvas-frames\/tok#nonce=/));
  expect(calls.some((c) => c.url === '/api/sessions/c1/canvas?name=outputs%2Fr%2Findex.html')).toBe(true);
  expect(String(calls.find((c) => c.url.endsWith('/canvas-frames'))!.body)).toContain('qp-port');
  expect(screen.getByTestId('canvas-save')).toBeTruthy();
});

test('a pressed page that cannot be read says why in the Canvas, with the download', async () => {
  canvas = () => Response.json({ code: 'auth.forbidden' }, { status: 403 });
  FILES['outputs/r/index.html'] = '';
  await conversation(['outputs/r/index.html']);
  const pane = await press('outputs/r/index.html');
  expect((await pane.findByTestId('document-refused')).textContent).toContain('index.html');
  expect(screen.getByTestId('canvas-download')).toBeTruthy();
});
