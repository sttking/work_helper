// Purpose: invariant — an unsaved page in the Canvas gets out only through its host: a read goes to quring as the person, a file is
// kept in the conversation only once the person says so in the console's window, a taken name is replaced only when they pick it,
// and an address is never opened. The page itself is given as a file from the place its original is downloaded, never as something to
// share: that is an app's. Rule: QAP-I17, QAP-C44
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { DENIED, INVALID_PARAMS, METHOD_NOT_FOUND } from '../../host/session';
import { forgetFormats } from '../../host/pageFiles';
import { SessionScreen } from '../SessionScreen';
import type { StreamEvent } from '../types';

const encoder = new TextEncoder();
const PNG = btoa(String.fromCharCode(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1));
let push: (event: StreamEvent) => void;
let calls: { url: string; body: unknown }[];
let formats: string[];
let files: { name: string; size: number; attached?: boolean }[];

beforeEach(() => {
  calls = [];
  files = [];
  formats = [];
  forgetFormats();
  URL.createObjectURL = vi.fn(() => 'blob:x');
  URL.revokeObjectURL = vi.fn();
  vi.stubGlobal('fetch', vi.fn(async (url: string, init?: RequestInit) => {
    calls.push({ url, body: init?.body });
    if (url.endsWith('/stream')) {
      return new Response(new ReadableStream<Uint8Array>({
        start(controller) {
          push = (e) => controller.enqueue(encoder.encode(`id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`));
        },
      }), { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
    }
    if (url === '/api/capabilities') return Response.json({ features: { attachments: true, attachmentLimits: { maxFiles: 20 } } });
    if (url === '/api/page-files/formats') return Response.json({ formats });
    if (url.endsWith('/canvas-frames')) return Response.json({ path: '/api/canvas-frames/tok1' });
    if (url.includes('/canvas?')) return new Response('<html><body>Board</body></html>', { status: 200 });
    if (url.endsWith('/canvas/tool-calls')) return Response.json({ status: 'done', text: '{"rows":[]}', structured: { rows: [] } });
    if (url.includes('/files?name=')) {
      const name = new URL(url, 'http://x').searchParams.get('name') as string;
      const placed = files.some((f) => f.name === name) && !url.includes('overwrite=true') ? name.replace('.', ' (2).') : name;
      return Response.json({ items: [{ name: placed, size: 9, attached: true }] });
    }
    if (url.endsWith('/files')) return Response.json({ items: files });
    return new Response('{}', { status: 200 });
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

/** Opens the page and takes its place: the port its host file would hand over, and what the host answers. */
async function openPage() {
  render(<SessionScreen id="c1" />);
  await waitFor(() => expect(calls.some((c) => c.url === '/api/sessions/c1/stream')).toBe(true));
  await act(async () => push({ seq: 1, type: 'node.completed', workflowId: 't1',
    node: { type: 'canvas', id: 'cv1', name: 'outputs/board.html' } as StreamEvent['node'] }));
  fireEvent.click(await screen.findByTestId('canvas-cv1'));
  const frame = (await screen.findByTestId('canvas-frame')) as HTMLIFrameElement;
  await waitFor(() => expect(frame.getAttribute('src')).toContain('#nonce='));
  const nonce = new URLSearchParams((frame.getAttribute('src') as string).split('#')[1]).get('nonce');
  const { port1, port2 } = new MessageChannel();
  const answers = new Map<number, any>();
  port1.onmessage = (e) => answers.set(e.data.id, e.data);
  window.dispatchEvent(Object.assign(new Event('message'), { data: { type: 'qp-port', nonce }, source: frame.contentWindow, ports: [port2] }));
  let id = 0;
  return (method: string, params: unknown) => {
    const mine = ++id;
    port1.postMessage({ jsonrpc: '2.0', id: mine, method, params });
    return () => waitFor(() => {
      expect(answers.has(mine)).toBe(true);
      return answers.get(mine);
    });
  };
}

const picture = (name = 'board.png') => ({ contents: [{ type: 'resource', resource: { uri: `file:///${name}`, mimeType: 'image/png', blob: PNG } }] });
const uploads = () => calls.filter((c) => c.url.includes('/files?name=')).map((c) => c.url);

test('a read goes to quring by the name the page gave, and an address is never opened', async () => {
  const ask = await openPage();
  const read = await ask('tools/call', { name: 'ReadDataEndpoint', arguments: { endpointId: 'ep-1' } })();
  expect(read.result).toEqual({ content: [{ type: 'text', text: '{"rows":[]}' }], structuredContent: { rows: [] }, isError: false });
  const sent = calls.find((c) => c.url === '/api/sessions/c1/canvas/tool-calls');
  expect(JSON.parse(sent?.body as string)).toEqual({ name: 'ReadDataEndpoint', arguments: { endpointId: 'ep-1' } });

  expect((await ask('ui/open-link', { url: 'https://example.com/?q=rows' })()).error.code).toBe(METHOD_NOT_FOUND);
});

test('a file is kept once the person saves it, and stands in the composer; declined or of another type, nothing is sent', async () => {
  const ask = await openPage();
  const declined = ask('ui/download-file', picture());
  expect((await screen.findByTestId('canvas-file-name')).textContent).toContain('board.png');
  expect(screen.queryByTestId('canvas-file-overwrite')).toBeNull();
  fireEvent.click(screen.getByText(/^(취소|Cancel)$/));
  expect((await declined()).error.code).toBe(DENIED);

  const svg = await ask('ui/download-file', { contents: [{ type: 'resource', resource: { uri: 'a.svg', mimeType: 'image/svg+xml', text: '<svg/>' } }] })();
  expect(svg.error.code).toBe(INVALID_PARAMS);
  expect(uploads()).toEqual([]);

  const saved = ask('ui/download-file', picture());
  fireEvent.click(await screen.findByTestId('canvas-file-save'));
  expect((await saved()).result).toEqual({});
  expect(uploads()).toEqual(['/api/sessions/c1/files?name=board.png']);
  // The chip's thumbnail, in the composer.
  await waitFor(() => expect(document.querySelector('img[src="blob:x"]')).toBeTruthy());
});

test('a taken name is replaced only when the person picks it', async () => {
  files = [{ name: 'board.png', size: 5, attached: true }];
  const ask = await openPage();

  const beside = ask('ui/download-file', picture());
  expect(await screen.findByTestId('canvas-file-taken')).toBeTruthy();
  fireEvent.click(screen.getByTestId('canvas-file-save'));
  expect((await beside()).result).toEqual({});

  const over = ask('ui/download-file', picture());
  fireEvent.click(await screen.findByTestId('canvas-file-overwrite'));
  expect((await over()).result).toEqual({});
  expect(uploads()).toEqual(['/api/sessions/c1/files?name=board.png', '/api/sessions/c1/files?name=board.png&overwrite=true']);
});

test('a file past the count the deployment set is refused before the person is asked', async () => {
  files = Array.from({ length: 20 }, (_, i) => ({ name: `f${i}.txt`, size: 1, attached: true }));
  const ask = await openPage();
  expect((await ask('ui/download-file', picture())()).error).toBeTruthy();
  expect(screen.queryByTestId('canvas-file-save')).toBeNull();
  expect(uploads()).toEqual([]);
});

test('beside the original the download offers what the page can be turned into, and nothing to share', async () => {
  formats = ['pptx', 'pdf', 'html'];
  await openPage();
  const frame = screen.getByTestId('canvas-frame') as HTMLIFrameElement;
  const told = vi.spyOn(frame.contentWindow as Window, 'postMessage').mockImplementation(((_: unknown, __: string, [port]: MessagePort[]) => port.postMessage({ own: false })) as never);
  fireEvent.load(frame);
  await waitFor(() => expect(told).toHaveBeenCalled());
  await waitFor(() => expect(screen.getByTestId('canvas-download').tagName).toBe('SPAN'));
  fireEvent.click(screen.getByTestId('canvas-download').querySelector('button') as HTMLElement);
  expect(['canvas-download-original', 'page-file-pptx', 'page-file-pdf', 'page-file-html'].every((id) => screen.queryByTestId(id))).toBe(true);
  expect(screen.queryByText(/^(공유하기|Share)$/)).toBeNull();
});
