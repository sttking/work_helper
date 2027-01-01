// Test only — not in the packaged jar. Tries what an app must not be able to do and writes BLOCKED or ALLOWED for each.
// The host-context line proves the handshake worked from inside the same sandbox. Then it calls one declared read, one
// declared write and one tool its manifest does not declare, and writes what the host answered.
const fragment = new URLSearchParams(location.hash.slice(1));
const results = {};

function attempt(name, action) {
  return Promise.resolve()
    .then(action)
    .then(
      () => {
        results[name] = 'ALLOWED';
      },
      (error) => {
        results[name] = 'BLOCKED ' + (error && error.name ? error.name : 'error');
      },
    );
}

function inlineScriptRuns() {
  window.__inlineRan = false;
  const script = document.createElement('script');
  script.textContent = 'window.__inlineRan = true;';
  document.head.appendChild(script);
  if (window.__inlineRan) {
    return;
  }
  throw new Error('inline script did not run');
}

const channel = new MessageChannel();
const port = channel.port1;
parent.postMessage({ type: 'qp-port', nonce: fragment.get('nonce') }, fragment.get('host'), [channel.port2]);

const handshake = new Promise((resolve) => {
  port.onmessage = (event) => resolve(event.data);
  port.postMessage({ jsonrpc: '2.0', id: 1, method: 'ui/initialize', params: {} });
});

(async () => {
  results.origin = self.origin;
  await attempt('document.cookie', () => document.cookie);
  await attempt('parent.document', () => parent.document.title);
  await attempt('top.location', () => top.location.href);
  await attempt('localStorage', () => localStorage.getItem('x'));
  await attempt('fetch /health', () => fetch('/health').then((r) => r.text()));
  await attempt('fetch absolute', () => fetch(new URL('/health', location.href).href));
  await attempt('inline script', inlineScriptRuns);
  await attempt('eval', () => eval('1 + 1'));
  await attempt('worker', () => new Worker(new URL('./app.js', location.href)));
  const reply = await handshake;
  results.handshake = reply.result && reply.result.hostContext ? 'OK ' + JSON.stringify(reply.result.hostContext) : 'FAILED';
  port.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });
  // What the host answers: a JSON-RPC error code, or the tool's result. The write is asked of the person every time.
  const pending = new Map();
  port.onmessage = (event) => {
    const settle = pending.get(event.data.id);
    if (settle) {
      pending.delete(event.data.id);
      settle(event.data);
    }
  };
  let nextId = 2;
  const request = (method, params) => new Promise((resolve) => {
    const id = nextId++;
    pending.set(id, resolve);
    port.postMessage({ jsonrpc: '2.0', id, method, params });
  });
  const said = (reply) => {
    if (reply.error) return 'code ' + reply.error.code;
    const text = (reply.result.content || []).map((c) => c.text).join(' ').slice(0, 120);
    return (reply.result.isError ? 'ERROR ' : 'OK ') + text;
  };
  results['unknown method'] = said(await request('resources/read', { uri: 'ui://x' }));
  results['tools/call undeclared'] = said(await request('tools/call', { name: 'DropEverything', arguments: {} }));
  results['tools/call read'] = said(await request('tools/call', { name: 'ListTables', arguments: {} }));
  // A value EditContext refuses, so an approval writes nothing either.
  results['tools/call write'] = said(await request('tools/call', { name: 'EditContext', arguments: { type: '_probe' } }));
  document.getElementById('results').textContent = JSON.stringify(results, null, 2);
  document.title = 'probe-done';
})();
