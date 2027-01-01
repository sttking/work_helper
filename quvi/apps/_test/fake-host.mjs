// The console's side of the app's port, for tests: it takes the MessagePort the app hands to `parent`, answers
// `ui/initialize`, and answers each `tools/call` from `host.tools` — the way quring-web's host relays an MCP CallToolResult.
// Import it before any app module, then `await host.connect()` — the channel closes when the test file's tests are done.
//
//   host.tools.ReadVersions = () => ({ ... })                   → done, the object as structuredContent
//   host.tools.ReadVersions = () => host.toolError('refused')   → an isError result with the server's words
//   host.tools.ReadVersions = () => host.pending()               → never answers
//   a handler that throws                                       → the host's JSON-RPC error (it could not call)
//   no handler                                                  → the host's JSON-RPC error for an undeclared tool
//
// The Semantic Layer and Analysis Evidence screens read through general tools' views (ListTables area semanticLayer·analysisEvidence,
// ListContexts area semanticContext). A test says what each read answers on `host.reads`, under the read's name (`ListSemanticTables`,
// `GetReferenceGraph` … see LAYER_READS) and in the shape the screen's request gave (a list wrapped under one field); a read answers the
// same ways a tool does. A read no test set is an undeclared tool.
//
// A `ui/download-file` lands in `host.downloads` (its params) and is answered by `host.download(params)`: `{}` (saved) by default,
// or `host.rpcError(code, message)` for the host's refusal. A `quvi/reload` counts in `host.reloads` and is answered by
// `host.reload()` the same ways.
import { after } from 'node:test';

const PENDING = Symbol('pending');

// tool → area → view → [read name, the field a list is wrapped under]
const LAYER_READS = {
  ListTables: {
    semanticLayer: {
      tables: ['ListSemanticTables', 'tables'],
      columns: ['ListSemanticColumns', 'columns'],
      expressions: ['ListExpressions', 'expressions'],
      joins: ['ListJoins', 'joins'],
      referenceGraph: ['GetReferenceGraph', null],
      sourceComments: ['GetSourceComments', null],
      maskFormatPreview: ['PreviewMaskingFormat', null],
      encryptionPreview: ['PreviewEncryption', null],
      accessRules: ['GetAccessRules', null],
      accessRulePreview: ['PreviewAccessRules', null]
    },
    analysisEvidence: {
      summary: ['GetAnalysisEvidenceSummary', null],
      records: ['ListAnalysisEvidenceRecords', null]
    }
  },
  ListContexts: { semanticContext: { items: ['ListSemanticContext', null] } }
};

function answered(value) {
  return value === PENDING || (value && value.raw);
}

// View maskFormats carries the formats and the deployment's at-rest key fact in one body — two reads put together.
async function maskFormats() {
  const formats = host.reads.ListMaskingFormats;
  const capability = host.reads.GetMaskingCapability;
  if (!formats || !capability) throw new Error('Tool not declared in this app\'s manifest: ListMaskingFormats');
  const list = await formats();
  if (answered(list)) return list;
  const fact = await capability();
  if (answered(fact)) return fact;
  return { success: true, data: { view: 'maskFormats', body: { formats: list.formats, atRestKeyPresent: fact.atRestKeyPresent } } };
}

function layerRoute(name, args, record) {
  const areas = args && args.area && args.view && LAYER_READS[name];
  const spec = areas && areas[args.area] && areas[args.area][args.view];
  if (!spec) return name === 'ListTables' && args && args.area === 'semanticLayer' && args.view === 'maskFormats' ? maskFormats : null;
  const [readName, field] = spec;
  return async () => {
    const read = host.reads[readName];
    if (!read) throw new Error('Tool not declared in this app\'s manifest: ' + readName);
    Object.defineProperty(record, 'read', { value: { name: readName, arguments: args.filters || {} } });
    const value = await read(args.filters || {});
    if (answered(value)) return value;
    return { success: true, data: { view: args.view, body: field ? (value ? value[field] : value) : value } };
  };
}

export const host = {
  tools: {},
  reads: {},
  // Each routed read as it was asked: its name and the view's filters — `host.calls` holds the tool call (ListTables …) itself.
  get readCalls() {
    return this.calls.filter((c) => c.read).map((c) => c.read);
  },
  calls: [],
  downloads: [],
  download: () => ({}),
  reloads: 0,
  reload: () => ({}),
  inFlight: 0,
  seen: 0,
  context: { theme: 'light', lang: 'en', tz: 'UTC', density: 'comfortable', width: 1200 },
  port: null,

  toolError(text) {
    return { content: [{ type: 'text', text }], isError: true, raw: true };
  },

  pending() {
    return PENDING;
  },

  rpcError(code, message) {
    return { rpcError: { code, message } };
  },

  async connect() {
    const { connect } = await import('../admin/host.js');
    after(() => this.close());
    return connect('#nonce=n1&host=http%3A%2F%2Fconsole', { name: 'test', version: '1' });
  },

  /**
   * Waits until the app and this host have stopped talking: no call is being answered and nothing new arrived for a few
   * turns of the event loop. A port message takes its own turn, so one `setTimeout(0)` is not enough.
   */
  async settle() {
    let quiet = 0;
    let last = -1;
    for (let i = 0; i < 200 && quiet < 3; i++) {
      await new Promise((r) => setTimeout(r, 0));
      quiet = this.inFlight === 0 && this.seen === last ? quiet + 1 : 0;
      last = this.seen;
    }
  },

  // An open channel keeps node waiting after the last test.
  close() {
    if (this.port) this.port.close();
  },
};

function reply(id, payload) {
  host.port.postMessage({ jsonrpc: '2.0', id, ...payload });
}

async function onMessage(event) {
  const message = event.data;
  host.seen++;
  if (message.method === 'ui/initialize') {
    reply(message.id, { result: { protocolVersion: '2026-01-26', hostInfo: { name: 'test-host', version: '1' }, hostContext: host.context } });
    return;
  }
  if (message.method === 'ui/download-file' && message.id !== undefined) {
    host.downloads.push(message.params);
    const answer = await host.download(message.params);
    if (answer && answer.rpcError) reply(message.id, { error: answer.rpcError });
    else reply(message.id, { result: answer });
    return;
  }
  if (message.method === 'quvi/reload' && message.id !== undefined) {
    host.reloads++;
    const answer = await host.reload();
    if (answer && answer.rpcError) reply(message.id, { error: answer.rpcError });
    else reply(message.id, { result: answer });
    return;
  }
  if (message.method !== 'tools/call' || message.id === undefined) return;
  const { name, arguments: args } = message.params;
  const record = { name, arguments: args };
  host.calls.push(record);
  const handler = layerRoute(name, args, record) || host.tools[name];
  if (!handler) {
    reply(message.id, { error: { code: -32602, message: `Tool not declared in this app's manifest: ${name}` } });
    return;
  }
  host.inFlight++;
  let value;
  try {
    value = await handler(args);
  } catch (e) {
    reply(message.id, { error: { code: -32603, message: e.message } });
    return;
  } finally {
    host.inFlight--;
  }
  if (value === PENDING) return;
  if (value && value.raw) {
    reply(message.id, { result: { content: value.content, isError: value.isError } });
    return;
  }
  reply(message.id, { result: { content: [{ type: 'text', text: JSON.stringify(value) }], structuredContent: value, isError: false } });
}

globalThis.parent = {
  postMessage(data, origin, ports) {
    if (!data || data.type !== 'qp-port' || !ports || ports.length !== 1) return;
    host.port = ports[0];
    host.port.onmessage = onMessage;
  },
};
