// The page that frames this app hands over a nonce and its own origin in the fragment. The app makes a MessageChannel,
// gives the host one end through the only postMessage it ever does, and speaks JSON-RPC over the other end after that.
const fragment = new URLSearchParams(location.hash.slice(1));
const nonce = fragment.get('nonce');
const hostOrigin = fragment.get('host');

const channel = new MessageChannel();
const port = channel.port1;
let nextId = 1;
const pending = new Map();

function request(method, params) {
  const id = nextId++;
  return new Promise((resolve, reject) => {
    pending.set(id, { resolve, reject });
    port.postMessage({ jsonrpc: '2.0', id, method, params });
  });
}

function notify(method, params) {
  port.postMessage({ jsonrpc: '2.0', method, params });
}

function show(context) {
  for (const key of ['theme', 'lang', 'tz', 'density', 'width']) {
    if (context[key] !== undefined) {
      document.getElementById(key).textContent = String(context[key]);
    }
  }
  if (context.theme !== undefined) {
    document.documentElement.dataset.theme = context.theme;
  }
}

port.onmessage = (event) => {
  const message = event.data;
  if (message.id !== undefined && pending.has(message.id)) {
    const waiting = pending.get(message.id);
    pending.delete(message.id);
    if (message.error) {
      waiting.reject(new Error(message.error.message));
    } else {
      waiting.resolve(message.result);
    }
  } else if (message.method === 'ui/notifications/host-context-changed') {
    show(message.params);
  } else if (message.method === 'ui/resource-teardown' && message.id !== undefined) {
    port.postMessage({ jsonrpc: '2.0', id: message.id, result: {} });
  }
};

parent.postMessage({ type: 'qp-port', nonce }, hostOrigin, [channel.port2]);

request('ui/initialize', { protocolVersion: '2026-01-26', appInfo: { name: 'hello', version: '1' } }).then((result) => {
  show(result.hostContext);
  document.body.hidden = false;
  notify('ui/notifications/initialized');
  notify('ui/notifications/size-changed', { height: document.documentElement.scrollHeight });
});
