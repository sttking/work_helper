import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, test, vi } from 'vitest';
import type { AppFile, SaveOutcome } from './download';
import type { OpenOutcome } from './link';
import { ADDRESS_CHANGED, AppHostSession, RELOAD, DENIED, INTERNAL_ERROR, INVALID_PARAMS, INVALID_REQUEST, MAX_APP_HEIGHT_PX, METHOD_NOT_FOUND, personContext, type CallToolResult, type HostContext, type SessionOptions } from './session';

const context: HostContext = { theme: 'light', lang: 'ko', tz: 'Asia/Seoul', density: 'comfortable', width: 640 };
const frame = {};

function setup(over: Partial<{ nonce: string; context: HostContext } & Pick<SessionOptions, 'tools' | 'dataEndpoints' | 'callTool' | 'saveFile' | 'openLink' | 'onAddress' | 'onReload'>> = {}) {
  const onResize = vi.fn();
  const session = new AppHostSession({ nonce: over.nonce ?? 'n1', frameWindow: () => frame, context: () => over.context ?? context, onResize,
    tools: over.tools, dataEndpoints: over.dataEndpoints, callTool: over.callTool, saveFile: over.saveFile, openLink: over.openLink, onAddress: over.onAddress, onReload: over.onReload });
  const app = new MessageChannel();
  const received: any[] = [];
  app.port1.onmessage = (e) => received.push(e.data);
  const handshake = (source: unknown = frame, nonce: unknown = 'n1', ports: MessagePort[] = [app.port2]) =>
    session.handleWindowMessage({ source, data: { type: 'qp-port', nonce }, ports });
  // Turns, not one long wait: on a busy machine a single timer fires before the port has delivered the answer.
  const flush = async () => {
    for (let turn = 0; turn < 10; turn++) await new Promise((r) => setTimeout(r, 2));
  };
  return { session, app, received, handshake, flush, onResize };
}

describe('handshake', () => {
  test('takes the port from its own iframe with its own nonce', () => {
    const { session, handshake } = setup();
    expect(handshake()).toBe(true);
    expect(session.current).toBe('connected');
  });

  test('ignores another window, a wrong nonce, and a message without exactly one port', () => {
    const { session, app, handshake } = setup();
    expect(handshake({})).toBe(false);
    expect(handshake(frame, 'other')).toBe(false);
    expect(handshake(frame, 'n1', [])).toBe(false);
    expect(handshake(frame, 'n1', [app.port2, new MessageChannel().port1])).toBe(false);
    expect(session.current).toBe('waiting');
  });

  test('takes the port once — the nonce is spent', () => {
    const { handshake, session } = setup();
    expect(handshake()).toBe(true);
    expect(handshake(frame, 'n1', [new MessageChannel().port2])).toBe(false);
    expect(session.current).toBe('connected');
  });

  test('a new document in the iframe closes the session and the spent nonce cannot open another', () => {
    const { handshake, session } = setup();
    handshake();
    session.documentChanged();
    expect(session.current).toBe('closed');
    expect(handshake(frame, 'n1', [new MessageChannel().port2])).toBe(false);
  });
});

describe('JSON-RPC over the port', () => {
  test('ui/initialize answers with the host context', async () => {
    const { app, received, handshake, flush } = setup();
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
    await flush();
    expect(received).toHaveLength(1);
    expect(received[0]).toMatchObject({ jsonrpc: '2.0', id: 1, result: { hostContext: context } });
  });

  test('nothing but the reply is sent before the app says initialized', async () => {
    const { app, received, handshake, flush, session } = setup();
    handshake();
    session.contextChanged({ theme: 'dark' });
    app.port1.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
    await flush();
    expect(received.map((m) => m.method ?? 'reply')).toEqual(['reply']);

    app.port1.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });
    await flush();
    expect(received.map((m) => m.method ?? 'reply')).toEqual(['reply', 'ui/notifications/host-context-changed']);
    expect(received[1].params).toEqual({ theme: 'dark' });

    session.contextChanged({ width: 800 });
    await flush();
    expect(received[2].params).toEqual({ width: 800 });
  });

  test('an unknown request is answered -32601 and an unknown notification is dropped', async () => {
    const { app, received, handshake, flush } = setup();
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 7, method: 'resources/read', params: {} });
    app.port1.postMessage({ jsonrpc: '2.0', method: 'x-quring/anything' });
    await flush();
    expect(received).toHaveLength(1);
    expect(received[0]).toMatchObject({ id: 7, error: { code: METHOD_NOT_FOUND } });
  });

  test('a request that is not JSON-RPC is answered -32600 when it has an id', async () => {
    const { app, received, handshake, flush } = setup();
    handshake();
    app.port1.postMessage({ id: 3, method: 'ui/initialize' });
    app.port1.postMessage('hello');
    await flush();
    expect(received).toHaveLength(1);
    expect(received[0]).toMatchObject({ id: 3, error: { code: INVALID_REQUEST } });
  });

  test('size-changed is applied within the height cap', async () => {
    const { app, handshake, flush, onResize } = setup();
    handshake();
    for (const height of [120.2, 99999, -5, Number.NaN, 'tall']) {
      app.port1.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/size-changed', params: { height } });
    }
    await flush();
    expect(onResize.mock.calls.map((c) => c[0])).toEqual([121, MAX_APP_HEIGHT_PX, 0]);
  });

  test('after the session closes the app hears nothing more', async () => {
    const { app, received, handshake, flush, session } = setup();
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });
    await flush();
    session.documentChanged();
    session.contextChanged({ theme: 'dark' });
    await flush();
    expect(received).toEqual([]);
  });

  test('teardown tells an initialized app before dropping the port', async () => {
    const { app, received, handshake, flush, session } = setup();
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });
    await flush();
    session.teardown();
    await flush();
    expect(received.map((m) => m.method)).toEqual(['ui/resource-teardown']);
    expect(session.current).toBe('closed');
  });
});

describe('tools/call', () => {
  const ok = (text: string): CallToolResult => ({ content: [{ type: 'text', text }], isError: false });

  test('a declared tool goes to the server its manifest names, and its result comes back', async () => {
    const callTool = vi.fn(async (_s: string, name: string) => ok(`ran ${name}`));
    const { app, received, handshake, flush } = setup({ tools: { 'quvi-data': ['ListTables'], tickets: ['SaveThing'] }, callTool });
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 4, method: 'tools/call', params: { name: 'SaveThing', arguments: { text: 'x' } } });
    await flush();
    expect(callTool).toHaveBeenCalledWith('tickets', 'SaveThing', { text: 'x' });
    expect(received).toEqual([{ jsonrpc: '2.0', id: 4, result: ok('ran SaveThing') }]);
  });

  test('a tool the manifest does not declare is refused without calling anything', async () => {
    const callTool = vi.fn(async () => ok('should not run'));
    const { app, received, handshake, flush } = setup({ tools: { 'quvi-data': ['ListTables'] }, callTool });
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 5, method: 'tools/call', params: { name: 'DropEverything', arguments: {} } });
    app.port1.postMessage({ jsonrpc: '2.0', id: 6, method: 'tools/call', params: { name: 'ListTables', arguments: 'nope' } });
    await flush();
    expect(callTool).not.toHaveBeenCalled();
    expect(received).toMatchObject([{ id: 5, error: { code: INVALID_PARAMS } }, { id: 6, error: { code: INVALID_PARAMS } }]);
  });

  test('an app with no declaration calls nothing', async () => {
    const { app, received, handshake, flush } = setup();
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 7, method: 'tools/call', params: { name: 'ListTables' } });
    await flush();
    expect(received).toMatchObject([{ id: 7, error: { code: INVALID_PARAMS } }]);
  });

  // A moved report's document runs in the app's own frame, so only the host can hold it to the Data Endpoints its manifest lists.
  describe('CallDataEndpoint with Data Endpoint ids declared', () => {
    const tools = { 'quvi-data': ['CallDataEndpoint', 'ListTables'] };
    const call = (id: number, args?: unknown) =>
      ({ jsonrpc: '2.0', id, method: 'tools/call', params: { name: 'CallDataEndpoint', arguments: args } });

    test('a declared id is handed on; an undeclared, missing or non-text id is refused with nothing sent', async () => {
      const callTool = vi.fn(async (_s: string, name: string) => ok(`ran ${name}`));
      const { app, received, handshake, flush } = setup({ tools, dataEndpoints: ['endpoint-a1'], callTool });
      handshake();
      app.port1.postMessage(call(1, { endpointId: 'endpoint-a1', params: { x: 1 } }));
      app.port1.postMessage(call(2, { endpointId: 'endpoint-other' }));
      app.port1.postMessage(call(3, {}));
      app.port1.postMessage(call(4, { endpointId: ['endpoint-a1'] }));
      app.port1.postMessage(call(5));
      await flush();
      expect(callTool).toHaveBeenCalledTimes(1);
      expect(callTool).toHaveBeenCalledWith('quvi-data', 'CallDataEndpoint', { endpointId: 'endpoint-a1', params: { x: 1 } });
      expect(received).toMatchObject([
        { id: 1, result: ok('ran CallDataEndpoint') },
        { id: 2, error: { code: INVALID_PARAMS, message: expect.stringContaining('endpoint-other') } },
        { id: 3, error: { code: INVALID_PARAMS } },
        { id: 4, error: { code: INVALID_PARAMS } },
        { id: 5, error: { code: INVALID_PARAMS } },
      ]);
    });

    test('only CallDataEndpoint is judged by id — another declared tool goes on as before', async () => {
      const callTool = vi.fn(async (_s: string, name: string) => ok(`ran ${name}`));
      const { app, received, handshake, flush } = setup({ tools, dataEndpoints: ['endpoint-a1'], callTool });
      handshake();
      app.port1.postMessage({ jsonrpc: '2.0', id: 6, method: 'tools/call', params: { name: 'ListTables', arguments: { endpointId: 'endpoint-other' } } });
      await flush();
      expect(received).toEqual([{ jsonrpc: '2.0', id: 6, result: ok('ran ListTables') }]);
    });

    // ReadDataEndpoint is the read half of CallDataEndpoint: a manifest written before it existed must still let an app read.
    test('declaring CallDataEndpoint declares ReadDataEndpoint on that server, and the id list judges it the same way', async () => {
      const callTool = vi.fn(async (_s: string, name: string) => ok(`ran ${name}`));
      const { app, received, handshake, flush } = setup({ tools, dataEndpoints: ['endpoint-a1'], callTool });
      handshake();
      const read = (id: number, args?: unknown) =>
        ({ jsonrpc: '2.0', id, method: 'tools/call', params: { name: 'ReadDataEndpoint', arguments: args } });
      app.port1.postMessage(read(1, { endpointId: 'endpoint-a1', snapshot: 'read' }));
      app.port1.postMessage(read(2, { endpointId: 'endpoint-other' }));
      app.port1.postMessage(read(3));
      await flush();
      expect(callTool).toHaveBeenCalledTimes(1);
      expect(callTool).toHaveBeenCalledWith('quvi-data', 'ReadDataEndpoint', { endpointId: 'endpoint-a1', snapshot: 'read' });
      expect(received).toMatchObject([
        { id: 1, result: ok('ran ReadDataEndpoint') },
        { id: 2, error: { code: INVALID_PARAMS, message: expect.stringContaining('endpoint-other') } },
        { id: 3, error: { code: INVALID_PARAMS } },
      ]);
    });

    test('a manifest that declares neither tool refuses ReadDataEndpoint, and one that declares only the read does not allow the write', async () => {
      const callTool = vi.fn(async (_s: string, name: string) => ok(`ran ${name}`));
      const none = setup({ tools: { 'quvi-data': ['ListTables'] }, callTool });
      none.handshake();
      none.app.port1.postMessage({ jsonrpc: '2.0', id: 1, method: 'tools/call', params: { name: 'ReadDataEndpoint', arguments: { endpointId: 'endpoint-a1' } } });
      await none.flush();
      expect(none.received).toMatchObject([{ id: 1, error: { code: INVALID_PARAMS } }]);

      const readOnly = setup({ tools: { 'quvi-data': ['ReadDataEndpoint'] }, callTool });
      readOnly.handshake();
      readOnly.app.port1.postMessage({ jsonrpc: '2.0', id: 2, method: 'tools/call', params: { name: 'ReadDataEndpoint', arguments: { endpointId: 'endpoint-a1' } } });
      readOnly.app.port1.postMessage(call(3, { endpointId: 'endpoint-a1' }));
      await readOnly.flush();
      expect(callTool).toHaveBeenCalledTimes(1);
      expect(readOnly.received).toMatchObject([{ id: 2, result: ok('ran ReadDataEndpoint') }, { id: 3, error: { code: INVALID_PARAMS } }]);
    });

    test('the lists in the agent\'s app-summary example are what the host judges by', async () => {
      const summary = JSON.parse(readFileSync(resolve(process.cwd(), '../../contracts/fixtures/valid/web-agent.app-summary.data-endpoints.json'), 'utf8'));
      const callTool = vi.fn(async (_s: string, name: string) => ok(`ran ${name}`));
      const { app, received, handshake, flush } = setup({ tools: summary.tools, dataEndpoints: summary.dataEndpoints, callTool });
      handshake();
      app.port1.postMessage(call(8, { endpointId: summary.dataEndpoints[1] }));
      app.port1.postMessage(call(9, { endpointId: 'endpoint-not-in-the-example' }));
      await flush();
      expect(received).toMatchObject([{ id: 8, result: ok('ran CallDataEndpoint') }, { id: 9, error: { code: INVALID_PARAMS } }]);
    });

    test.each([['no list', undefined], ['an empty list', []]])('an app whose manifest declares %s calls any id, as before', async (_name, dataEndpoints) => {
      const callTool = vi.fn(async (_s: string, name: string) => ok(`ran ${name}`));
      const { app, received, handshake, flush } = setup({ tools, dataEndpoints, callTool });
      handshake();
      app.port1.postMessage(call(7, { endpointId: 'endpoint-anything' }));
      await flush();
      expect(callTool).toHaveBeenCalledWith('quvi-data', 'CallDataEndpoint', { endpointId: 'endpoint-anything' });
      expect(received).toEqual([{ jsonrpc: '2.0', id: 7, result: ok('ran CallDataEndpoint') }]);
    });
  });

  test('a document that replaced the caller never hears the answer', async () => {
    let finish: (r: CallToolResult) => void = () => {};
    const callTool = vi.fn(() => new Promise<CallToolResult>((resolve) => { finish = resolve; }));
    const { app, received, handshake, flush, session } = setup({ tools: { 'quvi-data': ['ListTables'] }, callTool });
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 8, method: 'tools/call', params: { name: 'ListTables' } });
    await flush();
    session.documentChanged();
    finish(ok('late'));
    await flush();
    expect(received).toEqual([]);
  });
});

// Rule: QAP-I9 — the host saves only a file it could read as allowed, one question at a time, and tells the app only the outcome.
describe('ui/download-file', () => {
  const json = { contents: [{ type: 'resource', resource: { uri: 'file:///v3.json', mimeType: 'application/json', text: '{}' } }] };
  const download = (id: number, params: unknown = json) => ({ jsonrpc: '2.0', id, method: 'ui/download-file', params });

  test('the host says it saves files only when it can, and answers a host that cannot as an unknown method', async () => {
    const saving = setup({ saveFile: vi.fn(async (): Promise<SaveOutcome> => 'saved') });
    saving.handshake();
    saving.app.port1.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
    await saving.flush();
    expect(saving.received[0].result.hostCapabilities).toEqual({ downloadFile: {} });

    const plain = setup();
    plain.handshake();
    plain.app.port1.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
    plain.app.port1.postMessage(download(2));
    await plain.flush();
    expect(plain.received[0].result.hostCapabilities).toEqual({});
    expect(plain.received[1]).toMatchObject({ id: 2, error: { code: METHOD_NOT_FOUND } });
  });

  test('a saved file is answered with an empty result, a declined one with an error', async () => {
    const outcomes: SaveOutcome[] = ['saved', 'declined'];
    const saveFile = vi.fn(async (_file: AppFile) => outcomes.shift()!);
    const { app, received, handshake, flush } = setup({ saveFile });
    handshake();
    app.port1.postMessage(download(3));
    await flush();
    app.port1.postMessage(download(4));
    await flush();
    expect(saveFile.mock.calls[0][0]).toEqual({ name: 'v3.json', mimeType: 'application/json', text: '{}', bytes: 2 });
    expect(received).toEqual([{ jsonrpc: '2.0', id: 3, result: {} }, expect.objectContaining({ id: 4, error: expect.objectContaining({ code: DENIED }) })]);
  });

  test('a file the host will not save is refused before the person is asked', async () => {
    const saveFile = vi.fn(async (): Promise<SaveOutcome> => 'saved');
    const { app, received, handshake, flush } = setup({ saveFile });
    handshake();
    app.port1.postMessage(download(5, { contents: [{ type: 'resource', resource: { uri: 'x.svg', mimeType: 'image/svg+xml', text: '<svg/>' } }] }));
    await flush();
    expect(saveFile).not.toHaveBeenCalled();
    expect(received).toMatchObject([{ id: 5, error: { code: INVALID_PARAMS } }]);
  });

  test('while the person is being asked, another file is refused rather than stacked', async () => {
    let answer: (o: SaveOutcome) => void = () => {};
    const saveFile = vi.fn(() => new Promise<SaveOutcome>((resolve) => { answer = resolve; }));
    const { app, received, handshake, flush } = setup({ saveFile });
    handshake();
    app.port1.postMessage(download(6));
    await flush();
    app.port1.postMessage(download(7));
    await flush();
    expect(saveFile).toHaveBeenCalledTimes(1);
    expect(received).toMatchObject([{ id: 7, error: { code: DENIED } }]);
    answer('saved');
    await flush();
    app.port1.postMessage(download(8));
    await flush();
    expect(saveFile).toHaveBeenCalledTimes(2);
    expect(received[1]).toEqual({ jsonrpc: '2.0', id: 6, result: {} });
  });

  test('a save that failed reaches the app as an error', async () => {
    const { app, received, handshake, flush } = setup({ saveFile: vi.fn(async () => { throw new Error('HTTP 503'); }) });
    handshake();
    app.port1.postMessage(download(9));
    await flush();
    expect(received).toMatchObject([{ id: 9, error: { code: INTERNAL_ERROR, message: 'HTTP 503' } }]);
  });
});

// Rule: QAP-I16 — the host opens an app's link only when it is a plain web address the person approved, one question at a time.
describe('ui/open-link', () => {
  const link = (id: number, url: unknown = 'https://example.com/a?b=1') => ({ jsonrpc: '2.0', id, method: 'ui/open-link', params: { url } });

  test('the host says it opens links only when it can, and answers a host that cannot as an unknown method', async () => {
    const opening = setup({ openLink: vi.fn(async (): Promise<OpenOutcome> => 'opened') });
    opening.handshake();
    opening.app.port1.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
    await opening.flush();
    expect(opening.received[0].result.hostCapabilities).toEqual({ openLinks: {} });

    const plain = setup();
    plain.handshake();
    plain.app.port1.postMessage(link(2));
    await plain.flush();
    expect(plain.received).toMatchObject([{ id: 2, error: { code: METHOD_NOT_FOUND } }]);
  });

  test('an approved link is answered with an empty result, a declined one with an error', async () => {
    const outcomes: OpenOutcome[] = ['opened', 'declined'];
    const openLink = vi.fn(async (_url: string) => outcomes.shift()!);
    const { app, received, handshake, flush } = setup({ openLink });
    handshake();
    app.port1.postMessage(link(3));
    await flush();
    app.port1.postMessage(link(4));
    await flush();
    expect(openLink.mock.calls[0][0]).toBe('https://example.com/a?b=1');
    expect(received).toEqual([{ jsonrpc: '2.0', id: 3, result: {} }, expect.objectContaining({ id: 4, error: expect.objectContaining({ code: DENIED }) })]);
  });

  test('an address that is not a plain web address is refused before the person is asked', async () => {
    const openLink = vi.fn(async (): Promise<OpenOutcome> => 'opened');
    const { app, received, handshake, flush } = setup({ openLink });
    handshake();
    ['javascript:alert(1)', 'data:text/html,x', 'file:///etc/passwd', 'https://user:pw@example.com/', '/relative', '', 42].forEach((url, i) =>
      app.port1.postMessage(link(10 + i, url)));
    await flush();
    expect(openLink).not.toHaveBeenCalled();
    expect(received.map((r) => r.error.code)).toEqual(Array(7).fill(INVALID_PARAMS));
  });

  test('while the person is being asked, another link is refused rather than stacked', async () => {
    let answer: (o: OpenOutcome) => void = () => {};
    const openLink = vi.fn(() => new Promise<OpenOutcome>((resolve) => { answer = resolve; }));
    const { app, received, handshake, flush } = setup({ openLink });
    handshake();
    app.port1.postMessage(link(6));
    await flush();
    app.port1.postMessage(link(7));
    await flush();
    expect(openLink).toHaveBeenCalledTimes(1);
    expect(received).toMatchObject([{ id: 7, error: { code: DENIED } }]);
    answer('opened');
    await flush();
    expect(received[1]).toEqual({ jsonrpc: '2.0', id: 6, result: {} });
  });
});

// Rule: the person's built-in roles go into the host context of an app the product ships, and of no other app.
describe("the person's roles in the host context", () => {
  const roles = ['AUDITOR', 'SL_EDITOR'];

  async function initialized(person: Pick<HostContext, 'roles'>) {
    const { app, received, handshake, flush } = setup({ context: { ...context, ...person } });
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
    await flush();
    return received[0].result.hostContext as HostContext;
  }

  test('an app the product ships is told the roles the console read, as they are', async () => {
    const told = await initialized(personContext({ shipped: true }, roles));
    expect(told.roles).toEqual(['AUDITOR', 'SL_EDITOR']);
    expect(told).toMatchObject(context);
  });

  test('an app an organization uploaded is told no roles — not even that there are none', async () => {
    expect('roles' in (await initialized(personContext({}, roles)))).toBe(false);
    expect('roles' in (await initialized(personContext({ shipped: false }, roles)))).toBe(false);
  });

  test('roles the console could not read are left out, not told as none', async () => {
    expect('roles' in (await initialized(personContext({ shipped: true }, undefined)))).toBe(false);
    expect((await initialized(personContext({ shipped: true }, []))).roles).toEqual([]);
  });

  test('the app gets a copy — changing it does not change what the console holds', () => {
    const held = ['AUDITOR'];
    const told = personContext({ shipped: true }, held);
    told.roles!.push('SYSTEM_ADMIN');
    expect(held).toEqual(['AUDITOR']);
  });
});

// Rule: QAP-C4
describe('the in-app address', () => {
  test('the initialize answer carries the address the console holds for the app', async () => {
    const { app, received, handshake, flush } = setup({ context: { ...context, address: '/admin/versions' } });
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
    await flush();
    expect(received[0].result.hostContext.address).toBe('/admin/versions');
  });

  test('an address the app reports reaches the console as it is; one that is not valid reaches it as none', async () => {
    const onAddress = vi.fn();
    const { app, handshake, flush } = setup({ onAddress });
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', method: ADDRESS_CHANGED, params: { address: '/admin/code-mappings/11?columnHint=x#collect' } });
    app.port1.postMessage({ jsonrpc: '2.0', method: ADDRESS_CHANGED, params: { address: '//evil.example/admin' } });
    app.port1.postMessage({ jsonrpc: '2.0', method: ADDRESS_CHANGED, params: { address: 'https://evil.example/' } });
    app.port1.postMessage({ jsonrpc: '2.0', method: ADDRESS_CHANGED, params: {} });
    await flush();
    expect(onAddress.mock.calls).toEqual([['/admin/code-mappings/11?columnHint=x#collect'], [null], [null], [null]]);
  });

  test('sent as a request rather than a notification it is dropped, as size-changed is', async () => {
    const onAddress = vi.fn();
    const { app, received, handshake, flush } = setup({ onAddress });
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 3, method: ADDRESS_CHANGED, params: { address: '/admin/inbox' } });
    await flush();
    expect(onAddress).not.toHaveBeenCalled();
    expect(received).toEqual([]);
  });
});

// Rule: QAP-C16
describe('loading the app anew', () => {
  test('the host answers the ask and loads the document anew', async () => {
    const onReload = vi.fn();
    const { app, received, handshake, flush } = setup({ onReload });
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 9, method: RELOAD, params: {} });
    await flush();
    expect(received).toEqual([{ jsonrpc: '2.0', id: 9, result: {} }]);
    expect(onReload).toHaveBeenCalledTimes(1);
  });

  test('sent as a notification it is dropped — the app could not tell whether it was taken', async () => {
    const onReload = vi.fn();
    const { app, handshake, flush } = setup({ onReload });
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', method: RELOAD, params: {} });
    await flush();
    expect(onReload).not.toHaveBeenCalled();
  });

  test('a host that cannot load the app anew says it does not know the method, and nothing reloads', async () => {
    const { app, received, handshake, flush } = setup();
    handshake();
    app.port1.postMessage({ jsonrpc: '2.0', id: 9, method: RELOAD, params: {} });
    await flush();
    expect(received).toEqual([{ jsonrpc: '2.0', id: 9, error: { code: METHOD_NOT_FOUND, message: `Method not found: ${RELOAD}` } }]);
  });
});
