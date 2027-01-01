// Rule: QAP-C26
// boundary — an app of the console tells its host of the voice's key alone: no other key, no press a script made, nothing once the key
// is off, and it listens to no key before the console names one.
import test from 'node:test';
import assert from 'node:assert/strict';

const heard = new Map();
let port;
globalThis.window = globalThis;
globalThis.addEventListener = (type, run) => heard.set(type, run);
globalThis.parent = { postMessage: (_message, _origin, [given]) => { port = given; } };
const { connect } = await import('../admin/host.js');

const told = [];
const connected = connect('#nonce=n&host=http://localhost', { name: 'test' });
port.onmessage = ({ data }) => {
  if (data.method === 'ui/initialize') port.postMessage({ jsonrpc: '2.0', id: data.id, result: { hostContext: {} } });
  if (data.method === 'quvi/notifications/voice-key') told.push(data.params.left ? 'left' : data.params.down);
};
await connected;
const turn = () => new Promise((done) => setTimeout(done, 20));
const name = async (voiceKey) => { port.postMessage({ jsonrpc: '2.0', method: 'ui/notifications/host-context-changed', params: { voiceKey } }); await turn(); };
let stopped = 0;
const press = (type, more = {}) => heard.get(type)?.({ type, isTrusted: true, code: 'Space', ctrlKey: true, altKey: false, shiftKey: true, metaKey: false, repeat: false,
  preventDefault: () => { stopped += 1; }, stopPropagation() {}, ...more });

test('only the named key, pressed by a person, is told, once down and once up', async () => {
  assert.equal(heard.size, 0);
  await name('Ctrl+Shift+Space');
  press('keydown', { code: 'KeyA' });
  press('keydown', { shiftKey: false });
  press('keydown', { isTrusted: false });
  press('keyup');
  assert.equal(stopped, 0);
  press('keydown');
  press('keydown', { repeat: true });
  press('keyup', { ctrlKey: false, shiftKey: false });
  await turn();
  assert.deepEqual(told, [true, false]);
  press('blur');
  press('keydown');
  press('blur');
  press('keyup');
  await turn();
  assert.deepEqual(told.splice(2), [true, 'left']);
  await name('');
  press('keydown');
  await turn();
  assert.deepEqual(told, [true, false]);
  port.close();
});
