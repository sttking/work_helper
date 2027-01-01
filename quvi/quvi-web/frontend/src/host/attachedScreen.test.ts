// Purpose: boundary — the document of a Tool Screen starts with the policy and quring's own script, whatever the page wrote; the tokens it
// is handed are the console's own; and the host of one gives it no tool call, only a link the person approves.
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { expect, test, vi } from 'vitest';
import { SCREEN_ERROR, SCREEN_TOKENS, attachedDocument } from './attachedScreen';
import { DENIED, INVALID_PARAMS, METHOD_NOT_FOUND } from './session';
import { FRAME_CSP, ToolFrameHost, type ToolFrameOptions } from './toolFrame';

function setup(over: Partial<ToolFrameOptions>) {
  const sent: any[] = [];
  const page = { postMessage: (message: unknown) => sent.push(message) };
  const host = new ToolFrameHost({
    frameWindow: () => page, onResize: vi.fn(),
    context: () => ({ theme: 'dark', lang: 'ko', tz: 'Asia/Seoul', density: 'comfortable', width: 640 }), ...over,
  });
  return { sent, say: (data: unknown) => host.handleWindowMessage({ source: page, data }), flush: () => new Promise((r) => setTimeout(r, 5)) };
}

test('the policy and the console\'s script stand ahead of the page, and no value of ours closes the script', () => {
  const doc = attachedDocument('<script>mine()</script>', 'dark', 'ko', { '--font-body': '</script><b>' });

  expect(doc.indexOf(FRAME_CSP)).toBeLessThan(doc.indexOf('<script>'));
  expect(doc.indexOf(SCREEN_ERROR)).toBeLessThan(doc.indexOf('mine()'));
  expect(doc.match(/<\/script>/g)).toHaveLength(4);
});

test('every token a page is told of is one the console has', () => {
  const sheet = readFileSync(resolve(process.cwd(), 'src/styles/tokens.css'), 'utf8');
  expect(SCREEN_TOKENS.filter((name) => !sheet.includes(`${name}:`))).toEqual([]);
});

test('a page is told it can call no tool, and a call it tries is not found', () => {
  const { say, sent } = setup({ openLink: vi.fn() });

  say({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
  say({ jsonrpc: '2.0', id: 2, method: 'tools/call', params: { name: 'ListOrders', arguments: {} } });
  say({ jsonrpc: '2.0', id: 3, method: 'ui/message', params: {} });
  say({ jsonrpc: '2.0', id: 4, method: 'ui/download-file', params: {} });

  expect(sent[0].result.hostCapabilities).toEqual({ openLinks: {} });
  expect(sent.slice(1).map((m) => m.error.code)).toEqual([METHOD_NOT_FOUND, METHOD_NOT_FOUND, METHOD_NOT_FOUND]);
});

test('a link opens only once the person approves it, one question at a time, and an address that runs something never', async () => {
  let answer: (outcome: 'opened' | 'declined') => void = () => undefined;
  const openLink = vi.fn(() => new Promise<'opened' | 'declined'>((r) => { answer = r; }));
  const { say, sent, flush } = setup({ openLink });

  say({ jsonrpc: '2.0', id: 1, method: 'ui/open-link', params: { url: 'javascript:alert(1)' } });
  say({ jsonrpc: '2.0', id: 2, method: 'ui/open-link', params: { url: 'https://erp.example/orders' } });
  say({ jsonrpc: '2.0', id: 3, method: 'ui/open-link', params: { url: 'https://erp.example/other' } });
  answer('declined');
  await flush();

  expect(openLink).toHaveBeenCalledTimes(1);
  expect(openLink).toHaveBeenCalledWith('https://erp.example/orders');
  expect(sent.map((m) => [m.id, m.error.code])).toEqual([[1, INVALID_PARAMS], [3, DENIED], [2, DENIED]]);
});
