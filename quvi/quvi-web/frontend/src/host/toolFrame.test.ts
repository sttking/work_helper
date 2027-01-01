import { describe, expect, test, vi } from 'vitest';
import { FRAME_CSP, FRAME_SANDBOX, DeniedCall, ToolFrameHost, frameDocument, type ToolFrameOptions } from './toolFrame';
import { DENIED, INTERNAL_ERROR, INVALID_PARAMS, MAX_APP_HEIGHT_PX, METHOD_NOT_FOUND, type CallToolResult, type HostContext } from './session';

const context: HostContext = { theme: 'dark', lang: 'ko', tz: 'Asia/Seoul', density: 'comfortable', width: 640 };

function setup(over: Partial<ToolFrameOptions> = {}) {
  const sent: any[] = [];
  const screen = { postMessage: (message: unknown, target: string) => sent.push({ message, target }) };
  const onResize = vi.fn();
  const callTool = vi.fn<NonNullable<ToolFrameOptions['callTool']>>(async () => ({ content: [{ type: 'text', text: '{}' }], isError: false }));
  const host = new ToolFrameHost({ frameWindow: () => screen, context: () => context, onResize, callTool, ...over });
  const say = (data: unknown, source: unknown = screen) => host.handleWindowMessage({ source, data });
  const flush = () => new Promise((r) => setTimeout(r, 10));
  return { host, say, sent, onResize, callTool, flush, screen };
}

const result: CallToolResult = { content: [{ type: 'text', text: '{"sql":"SELECT 1"}' }], structuredContent: { sql: 'SELECT 1' }, isError: false };

describe('the page the iframe loads', () => {
  test('the policy stands ahead of everything the screen wrote, and leaves it no network', () => {
    const doc = frameDocument('<!-- <head> --><script>fetch("/x")</script>');

    expect(doc.startsWith('<!DOCTYPE html><meta http-equiv="Content-Security-Policy"')).toBe(true);
    expect(doc.indexOf(FRAME_CSP)).toBeLessThan(doc.indexOf('<script>'));
    expect(FRAME_CSP).toContain("connect-src 'none'");
    expect(FRAME_CSP).toContain("default-src 'none'");
    expect(FRAME_CSP).toContain("form-action 'none'");
  });

  test('the frame has no origin of its own: scripts only', () => {
    expect(FRAME_SANDBOX).toBe('allow-scripts');
  });
});

describe('who the host listens to', () => {
  test('only the window it made the frame for', () => {
    const { say, sent } = setup();

    expect(say({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} }, {})).toBe(false);
    expect(say({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} })).toBe(true);
    expect(sent).toHaveLength(1);
  });

  test('a gone frame hears nothing and is never answered', () => {
    const { say, sent } = setup({ frameWindow: () => null });

    expect(say({ jsonrpc: '2.0', id: 1, method: 'ui/initialize' }, null)).toBe(false);
    expect(sent).toHaveLength(0);
  });
});

describe('the handshake and what is drawn', () => {
  test('initialize is answered with the host context, to the frame window only', () => {
    const { say, sent } = setup();

    say({ jsonrpc: '2.0', id: 7, method: 'ui/initialize', params: {} });

    expect(sent[0].target).toBe('*');
    expect(sent[0].message).toMatchObject({ jsonrpc: '2.0', id: 7, result: { hostContext: context, hostCapabilities: { serverTools: {} } } });
  });

  test('the call and its result wait until the screen says it is initialized, input first', () => {
    const { host, say, sent } = setup({ toolInput: { sql: 'SELECT 1' } });
    host.showResult(result);
    expect(sent).toHaveLength(0);

    say({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });

    expect(sent.map((s) => s.message.method)).toEqual(['ui/notifications/tool-input', 'ui/notifications/tool-result']);
    expect(sent[0].message.params).toEqual({ arguments: { sql: 'SELECT 1' } });
    expect(sent[1].message.params).toBe(result);
  });

  test('a later result goes straight through', () => {
    const { host, say, sent } = setup();
    say({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });

    host.showResult(result);
    host.contextChanged({ theme: 'light' });

    expect(sent.map((s) => s.message.method)).toEqual(['ui/notifications/tool-result', 'ui/notifications/host-context-changed']);
  });

  test('the height it asks for is kept within bounds', () => {
    const { say, onResize } = setup();

    say({ jsonrpc: '2.0', method: 'ui/notifications/size-changed', params: { width: 10, height: 99999 } });
    say({ jsonrpc: '2.0', method: 'ui/notifications/size-changed', params: { height: -5 } });
    say({ jsonrpc: '2.0', method: 'ui/notifications/size-changed', params: { height: 'tall' } });

    expect(onResize.mock.calls).toEqual([[MAX_APP_HEIGHT_PX], [0]]);
  });
});

describe('what the screen may ask', () => {
  test('a tool call goes to the person’s call path and the answer comes back to the same id', async () => {
    const { say, sent, callTool, flush } = setup();
    callTool.mockResolvedValueOnce(result);

    say({ jsonrpc: '2.0', id: 'c1', method: 'tools/call', params: { name: 'Anything', arguments: { a: 1 } } });
    await flush();

    expect(callTool).toHaveBeenCalledWith('Anything', { a: 1 });
    expect(sent[0].message).toEqual({ jsonrpc: '2.0', id: 'c1', result });
  });

  test('no name or arguments that are not an object is refused without a call', async () => {
    const { say, sent, callTool, flush } = setup();

    say({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { arguments: {} } });
    say({ jsonrpc: '2.0', id: 2, method: 'tools/call', params: { name: 'X', arguments: [1] } });
    await flush();

    expect(callTool).not.toHaveBeenCalled();
    expect(sent.map((s) => s.message.error.code)).toEqual([INVALID_PARAMS, INVALID_PARAMS]);
  });

  test('a call the person did not approve is MCP Apps’ denied; a call that broke is an internal error', async () => {
    const { say, sent, callTool, flush } = setup();
    callTool.mockRejectedValueOnce(new DeniedCall('no'));
    callTool.mockRejectedValueOnce(new Error('boom'));

    say({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'A' } });
    say({ jsonrpc: '2.0', id: 2, method: 'tools/call', params: { name: 'B' } });
    await flush();

    expect(sent.map((s) => s.message.error.code)).toEqual([DENIED, INTERNAL_ERROR]);
  });

  test('everything else a screen can ask in the standard — a link, a message, a file — is not given', () => {
    const { say, sent } = setup();

    say({ jsonrpc: '2.0', id: 1, method: 'ui/open-link', params: { url: 'https://example.com' } });
    say({ jsonrpc: '2.0', id: 2, method: 'ui/download-file', params: {} });
    say({ jsonrpc: '2.0', method: 'ui/message', params: {} });

    expect(sent.map((s) => s.message.error?.code)).toEqual([METHOD_NOT_FOUND, METHOD_NOT_FOUND]);
  });
});

describe('closing', () => {
  test('teardown tells an initialized screen once, and nothing more is sent', () => {
    const { host, say, sent } = setup();
    say({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });

    host.teardown();
    host.showResult(result);

    expect(sent.map((s) => s.message.method)).toEqual(['ui/resource-teardown']);
    expect(say({ jsonrpc: '2.0', id: 1, method: 'ping' })).toBe(false);
  });
});
