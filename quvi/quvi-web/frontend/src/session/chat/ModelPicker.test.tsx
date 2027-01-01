// invariant — the composer chip (web_quvi model-picker) picks what answers and how hard it thinks, for this conversation only:
// in the empty conversation the picked Effort Preset and model ride along with the first question that opens it, and nothing
// picked leaves both to the server (the account's defaults); in an open conversation a pick is pinned on it through its model
// endpoint, which replaces both at once, and a refusal leaves the chip on what the conversation still has. When more than one
// model is open to the person, the chip also picks the model: it names the one that would answer (with none to pick it names the
// Effort Preset, and the menu ends with the model that answers), a picked model rides along
// with the first question, and in an open conversation it is pinned beside the level, neither replacing the other.
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from '../../App';
import { SessionScreen } from '../SessionScreen';

let calls: { url: string; method: string; body?: Record<string, unknown> }[];
let pin: { effort?: string; model?: string };
let refuse = false;
let offered: Record<string, unknown>;
let sandbox: { profiles?: { name: string; description?: string }[]; chosen?: string };

beforeEach(() => {
  calls = [];
  pin = {};
  refuse = false;
  offered = {};
  sandbox = {};
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} });
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    const method = init.method ?? 'GET';
    const body = typeof init.body === 'string' ? JSON.parse(init.body) as Record<string, unknown> : undefined;
    calls.push({ url, method, body });
    const json = (status: number, b: unknown) => new Response(JSON.stringify(b), { status });
    if (url.endsWith('/stream')) return new Response(new ReadableStream<Uint8Array>(), { status: 200 });
    if (url === '/api/llm/models') return json(200, offered);
    if (url === '/api/sessions' && method === 'POST') return json(200, { id: 's1' });
    if (url === '/api/sessions/s1/model') {
      if (refuse) return json(409, { code: 'workflow.running', message: 'the workflow is still running; change the model when it ends' });
      pin = { ...(typeof body?.effort === 'string' ? { effort: body.effort } : {}), ...(typeof body?.model === 'string' ? { model: body.model } : {}) };
      return json(200, {});
    }
    if (url === '/api/sessions/s1/sandbox') {
      if (method === 'POST') {
        const name = typeof body?.name === 'string' ? body.name : undefined;
        sandbox = { profiles: sandbox.profiles, ...(name ? { chosen: name } : {}) };
      }
      return json(200, sandbox);
    }
    if (url === '/api/sessions/s1') return json(200, { id: 's1', state: 'idle', updatedAt: 1, members: [], ...pin });
    const out = url === '/api/sessions' ? { items: [] } : url === '/api/apps' ? { items: [] } : url === '/health' ? { status: 'UP' } : {};
    return json(200, out);
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  window.history.replaceState(null, '', '/');
});

const chip = () => screen.findByTestId('model-chip');
const pick = async (key: string) => {
  fireEvent.click(await chip());
  fireEvent.click(await screen.findByTestId(`model-item-${key}`));
};
const input = () => screen.getByLabelText('Message') as HTMLTextAreaElement;
const created = () => calls.filter((c) => c.url === '/api/sessions' && c.method === 'POST').map((c) => c.body!);
const chosen = () => calls.filter((c) => c.url === '/api/sessions/s1/model').map((c) => c.body);

async function ask(text: string) {
  fireEvent.change(input(), { target: { value: text } });
  await act(async () => { fireEvent.keyDown(input(), { key: 'Enter' }); });
  await waitFor(() => expect(created()).toHaveLength(1));
}

test('with no model to pick the chip says the Effort Preset, and the menu offers the levels alone', async () => {
  window.history.replaceState(null, '', '/');
  render(<App />);
  expect((await chip()).textContent).toBe('Effort Default');
  fireEvent.click(await chip());
  expect(screen.getByTestId('model-item-effort-high')).toBeTruthy();
  expect(screen.queryByTestId('model-fixed')).toBeNull();
  expect(screen.queryByTestId('model-item-model-default')).toBeNull();
});

test('in the empty conversation the picked level rides along with the first question', async () => {
  window.history.replaceState(null, '', '/');
  render(<App />);
  await pick('effort-high');
  expect((await chip()).textContent).toBe('Effort High');
  await ask('how many tables?');
  expect(created()[0]).toMatchObject({ effort: 'high' });
  expect(created()[0]).not.toHaveProperty('model');
  // The conversation opens empty; the first question follows it once the Inquiry Purpose gate lets it through.
  expect(created()[0]).not.toHaveProperty('firstMessage');
  await waitFor(() => expect(calls.filter((c) => c.url === '/api/sessions/s1/messages' && c.method === 'POST').map((c) => c.body?.text))
    .toEqual(['how many tables?']));
});

test('nothing picked leaves the model and the level to the server', async () => {
  window.history.replaceState(null, '', '/');
  render(<App />);
  await chip();
  await ask('how many tables?');
  expect(created()[0]).not.toHaveProperty('model');
  expect(created()[0]).not.toHaveProperty('effort');
});

test('in an open conversation a pick is pinned on it and the chip reads it back', async () => {
  window.history.replaceState(null, '', '/session/s1');
  render(<App />);
  await pick('effort-low');
  await waitFor(async () => expect((await chip()).textContent).toBe('Effort Low'));
  await pick('effort-default');
  await waitFor(async () => expect((await chip()).textContent).toBe('Effort Default'));
  expect(chosen()).toEqual([{ effort: 'low' }, {}]);
});

test('a refused pick leaves the chip on what the conversation still has and says why', async () => {
  window.history.replaceState(null, '', '/session/s1');
  refuse = true;
  render(<App />);
  await pick('effort-high');
  expect(await screen.findByText('This cannot be done while an answer is running. Please try again when it ends.')).toBeTruthy();
  expect((await chip()).textContent).toBe('Effort Default');
});

const MODELS = {
  models: [{ id: 'big', name: 'Big', provider: 'Cloud' }, { id: 'small', name: 'Small', provider: 'In-house' }],
  defaultModelId: 'big',
};

test('with one model open the chip says the Effort Preset it changes, and the menu ends with the model that answers', async () => {
  offered = { models: [{ id: 'big', name: 'Big' }], defaultModelId: 'big' };
  window.history.replaceState(null, '', '/');
  render(<App />);
  fireEvent.click(await chip());
  expect(screen.queryByTestId('model-item-model-big')).toBeNull();
  expect((await screen.findByTestId('model-fixed')).textContent).toBe('Answering model Big');
  expect((await chip()).textContent).toBe('Effort Default');
  fireEvent.click(screen.getByTestId('model-item-effort-high'));
  await waitFor(async () => expect((await chip()).textContent).toBe('Effort High'));
});

test('in the empty conversation the chip names the model that would answer and a picked one rides along', async () => {
  offered = { ...MODELS, mine: 'small' };
  window.history.replaceState(null, '', '/');
  render(<App />);
  await waitFor(async () => expect((await chip()).textContent).toBe('Small'));
  fireEvent.click(await chip());
  expect(screen.queryByTestId('model-fixed')).toBeNull();
  fireEvent.click(await chip());
  await pick('model-big');
  await waitFor(async () => expect((await chip()).textContent).toBe('Big'));
  await ask('how many tables?');
  expect(created()[0]).toMatchObject({ model: 'big' });
});

test('in an open conversation the model is pinned beside the level, neither replacing the other', async () => {
  offered = MODELS;
  pin = { effort: 'low' };
  window.history.replaceState(null, '', '/session/s1');
  render(<App />);
  await waitFor(async () => expect((await chip()).textContent).toBe('Big · Low'));
  await pick('model-small');
  await waitFor(async () => expect((await chip()).textContent).toBe('Small · Low'));
  await pick('effort-high');
  await waitFor(async () => expect((await chip()).textContent).toBe('Small · High'));
  await pick('model-default');
  await waitFor(async () => expect((await chip()).textContent).toBe('Big · High'));
  expect(chosen()).toEqual([
    { effort: 'low', model: 'small' },
    { effort: 'high', model: 'small' },
    { effort: 'high' },
  ]);
});

test('a conversation with sandbox profiles to pick offers them in the menu, and a pick or a return to the default is sent by name', async () => {
  sandbox = { profiles: [{ name: 'java', description: 'JVM builds' }, { name: 'py' }] };
  window.history.replaceState(null, '', '/session/s1');
  render(<App />);
  fireEvent.click(await chip());
  expect((await screen.findByTestId('model-item-sandbox-java')).textContent).toContain('JVM builds');
  expect(screen.getByTestId('model-item-sandbox-default').getAttribute('aria-checked')).toBe('true');
  fireEvent.click(screen.getByTestId('model-item-sandbox-java'));
  await waitFor(() => expect(calls.filter((c) => c.url === '/api/sessions/s1/sandbox' && c.method === 'POST').map((c) => c.body))
    .toEqual([{ name: 'java' }]));
  fireEvent.click(await chip());
  await waitFor(() => expect(screen.getByTestId('model-item-sandbox-java').getAttribute('aria-checked')).toBe('true'));
  fireEvent.click(screen.getByTestId('model-item-sandbox-default'));
  await waitFor(() => expect(calls.filter((c) => c.url === '/api/sessions/s1/sandbox' && c.method === 'POST').map((c) => c.body))
    .toEqual([{ name: 'java' }, {}]));
  // choosing a sandbox profile leaves the model and level alone
  expect(chosen()).toEqual([]);
});

test('with no sandbox profile to pick the menu has no sandbox group', async () => {
  window.history.replaceState(null, '', '/session/s1');
  render(<App />);
  fireEvent.click(await chip());
  await screen.findByTestId('model-item-effort-high');
  expect(screen.queryByTestId('model-item-sandbox-default')).toBeNull();
});

// The menu picks what answers and how; what a conversation may reach is asked of the agent, never set here.
test('the menu has nothing of remote servers or the network through the PC, in the desktop app too', async () => {
  vi.stubGlobal('quringNative', { version: '1' });
  window.history.replaceState(null, '', '/session/s1');
  render(<App />);
  fireEvent.click(await chip());
  await screen.findByTestId('model-item-effort-high');
  expect([...screen.getByTestId('model-menu').querySelectorAll('.ctx-menu-heading')].map((h) => h.textContent)).toEqual(['Effort Preset']);
  expect(calls.filter((c) => /pc-net|remote-dirs/.test(c.url))).toEqual([]);
});

test('a Claude Code conversation lists no registered model, shows the named one and drops it with the default', async () => {
  offered = { models: [{ id: 'm1', name: 'Fast', provider: 'p' }, { id: 'm2', name: 'Deep', provider: 'p' }] };
  pin = { model: 'model-x', effort: 'low', orchestrator: 'claude' } as typeof pin;
  render(<SessionScreen id="s1" />);
  await waitFor(async () => expect((await chip()).textContent).toContain('model-x'));
  fireEvent.click(await chip());
  await screen.findByTestId('model-item-model-named');
  expect(screen.queryByTestId('model-item-model-m1')).toBeNull();
  expect(screen.queryByTestId('model-item-effort-none')).toBeNull();

  await act(async () => { fireEvent.click(screen.getByTestId('model-item-model-default')); });

  expect(calls.find((c) => c.url === '/api/sessions/s1/model')?.body).toEqual({ effort: 'low' });
});
