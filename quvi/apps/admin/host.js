// The app's one way out: the page that frames it. The fragment carries a nonce and that page's origin; the app makes a
// MessageChannel, hands the host one end through the only postMessage it ever does, and speaks JSON-RPC over the other
// (MCP Apps — the same handshake as apps/hello).
let port = null;
let nextId = 1;
const pending = new Map();
const listeners = new Map();

// The key that calls the voice does not leave this frame by itself. That key alone is told of, and stopped here.
let voiceKey = '';
let voiceCode = '';
let hears = false;

function onKey(event) {
  if (!event.isTrusted) return;
  if (event.type === 'keyup') {
    if (event.code !== voiceCode) return;
    voiceCode = '';
    event.preventDefault();
    notify('quvi/notifications/voice-key', { down: false });
    return;
  }
  const keys = `${event.ctrlKey ? 'Ctrl+' : ''}${event.altKey ? 'Alt+' : ''}${event.shiftKey ? 'Shift+' : ''}${event.metaKey ? 'Meta+' : ''}${event.code.replace(/^(Key|Digit)/, '')}`;
  if (!voiceKey || keys !== voiceKey) return;
  event.preventDefault();
  event.stopPropagation();
  if (event.repeat || voiceCode) return;
  voiceCode = event.code;
  notify('quvi/notifications/voice-key', { down: true });
}

// The key's end is told where the keyboard went, and never here.
function onLeft(event) {
  if (!event.isTrusted || !voiceCode) return;
  voiceCode = '';
  notify('quvi/notifications/voice-key', { down: false, left: true });
}

// Keys are listened to only once the console names one.
function hearKey(key) {
  if (key && !hears) {
    hears = true;
    window.addEventListener('keydown', onKey, true);
    window.addEventListener('keyup', onKey, true);
    window.addEventListener('blur', onLeft);
  }
  voiceKey = key || '';
}

function onMessage(event) {
  const message = event.data;
  if (!message || typeof message !== 'object') return;
  if (message.method === 'ui/notifications/host-context-changed' && message.params && message.params.voiceKey !== undefined) hearKey(message.params.voiceKey);
  if (message.id !== undefined && message.method === undefined && pending.has(message.id)) {
    const waiting = pending.get(message.id);
    pending.delete(message.id);
    if (message.error) {
      const error = new Error(message.error.message);
      error.code = message.error.code;
      waiting.reject(error);
    } else {
      waiting.resolve(message.result);
    }
  } else if (message.method === 'ui/resource-teardown' && message.id !== undefined) {
    port.postMessage({ jsonrpc: '2.0', id: message.id, result: {} });
  } else if (typeof message.method === 'string' && listeners.has(message.method)) {
    listeners.get(message.method)(message.params || {});
  }
}

function request(method, params) {
  const id = nextId++;
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject });
    port.postMessage({ jsonrpc: '2.0', id, method, params });
  });
}

export function notify(method, params) {
  port.postMessage({ jsonrpc: '2.0', method, params });
}

/** One handler per host notification method; a later one replaces the earlier. */
export function onNotification(method, handler) {
  listeners.set(method, handler);
}

/**
 * Hands the host its port and asks `ui/initialize`. Resolves to the host context (theme, lang, tz, ...).
 * Contract: call once, before {@link callTool}; `fragment` is this document's `location.hash` as the host set it.
 */
export function connect(fragment, appInfo) {
  const params = new URLSearchParams(String(fragment || '').replace(/^#/, ''));
  const channel = new MessageChannel();
  port = channel.port1;
  port.onmessage = onMessage;
  parent.postMessage({ type: 'qp-port', nonce: params.get('nonce') }, params.get('host'), [channel.port2]);
  return request('ui/initialize', { protocolVersion: '2026-01-26', appInfo }).then((result) => {
    notify('ui/notifications/initialized');
    const context = (result && result.hostContext) || {};
    hearKey(context.voiceKey);
    return context;
  });
}

/**
 * Calls one tool the manifest declares, through the host. Resolves to the MCP CallToolResult as the host relays it —
 * an `isError` result included; rejects when the host refused the call itself (a JSON-RPC error).
 */
export function callTool(name, args) {
  return request('tools/call', { name, arguments: args || {} });
}

/**
 * Asks the host to open one web address in a new tab (MCP Apps `ui/open-link`) — the frame cannot open one itself. The host shows
 * the address to the person and opens it only once they approve. Resolves once opened; rejects with the host's `code` on the Error
 * otherwise (`DOWNLOAD_DENIED` when the person declined).
 */
export function openLink(url) {
  return request('ui/open-link', { url });
}

/** The host would not save the file (MCP Apps' implementation-defined error): the person declined, or another file is still asked about. */
export const DOWNLOAD_DENIED = -32000;
/** The host could not save it; quring-web has already told the person why. */
export const HOST_FAILED = -32603;

/**
 * Hands the host one text file to save (MCP Apps `ui/download-file`) — the frame cannot save one itself. The host asks the person
 * and makes the name safe. Resolves once saved; rejects with the host's `code` on the Error otherwise.
 */
export function downloadFile(name, mimeType, text) {
  return request('ui/download-file', {
    contents: [{ type: 'resource', resource: { uri: 'file:///' + encodeURIComponent(name), mimeType, text } }],
  });
}
