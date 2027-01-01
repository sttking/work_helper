// Purpose: boundary — what a page the conversation made calls, `window.quvi.request`: it answers with the host's result, fails with the
// host's refusal, and fails at once where there is no host, so a page never waits for an answer nobody sends. Rule: QAP-I17
import DRAFT_HOST from '@kit/draft-host.js?raw';
import { expect, test, vi } from 'vitest';

function open(hash: string) {
  let port: MessagePort | undefined;
  const parent = { postMessage: (_: unknown, __: string, ports: MessagePort[]) => { [port] = ports; } };
  const page: any = { parent, quvi: { endpoints: { kept: 1 } }, addEventListener: vi.fn() };
  new Function('window', 'location', 'parent', 'requestAnimationFrame', 'ResizeObserver', DRAFT_HOST)(
    page, { hash, href: 'http://x/' }, parent, () => 1, undefined);
  return { page, port };
}

test('a request resolves with the host result and rejects with its error', async () => {
  const { page, port } = open('#nonce=n1&host=http%3A%2F%2Fx');
  const asked: any[] = [];
  port!.onmessage = (e) => {
    asked.push(e.data);
    if (e.data.method === 'tools/call') port!.postMessage({ jsonrpc: '2.0', id: e.data.id, result: { isError: false } });
    if (e.data.method === 'ui/download-file') port!.postMessage({ jsonrpc: '2.0', id: e.data.id, error: { code: -32000, message: 'declined' } });
  };
  await expect(page.quvi.request('tools/call', { name: 'ReadDataEndpoint', arguments: {} })).resolves.toEqual({ isError: false });
  await expect(page.quvi.request('ui/download-file', {})).rejects.toMatchObject({ message: 'declined', code: -32000 });
  expect(asked.map((m) => m.method)).toEqual(['ui/initialize', 'tools/call', 'ui/download-file']);
  expect(page.quvi.endpoints).toEqual({ kept: 1 });
  port!.close();
});

test('with no host a request fails at once', async () => {
  await expect(open('').page.quvi.request('tools/call', {})).rejects.toThrow('console');
});
