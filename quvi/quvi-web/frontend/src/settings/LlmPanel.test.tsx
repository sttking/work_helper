// invariant — a System Admin registers the deployment's LLM providers and models on the screen: credentials go to the agent and never
// come back (the screen shows only what kind is stored and its header names), saving a provider without touching its credentials keeps
// them, the default model changes only after the person confirms it, and the connection test sends the model being edited and shows
// the verdict.
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { LlmPanel } from './LlmPanel';

interface Call {
  url: string;
  method: string;
  body?: Record<string, unknown>;
}

let calls: Call[] = [];
let admin: Record<string, unknown>;
let testResult: Record<string, unknown>;

beforeEach(() => {
  calls = [];
  admin = {
    providers: [{
      id: 'p1', name: 'Cloud', modelType: 'gpt', url: 'https://llm.example/v1',
      credentials: { stored: true, type: 'api_key', headers: ['x-tenant'] },
      models: [{ id: 'm1', providerId: 'p1', name: 'Big', modelName: 'big-model' }],
    }],
    defaultModelId: 'm1',
    callPolicy: { source: 'default', maxConcurrentCalls: 32, baseDelayMs: 2000, maxDelayMs: 60000, retries: {} },
    modelTypes: ['gpt', 'claude', 'vllm'],
  };
  testResult = { ok: true, message: 'listed', latencyMs: 12 };
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    const method = init.method ?? 'GET';
    const body = typeof init.body === 'string' ? JSON.parse(init.body) as Record<string, unknown> : undefined;
    calls.push({ url, method, body });
    const json = (b: unknown, status = 200) => new Response(JSON.stringify(b), { status });
    if (url === '/api/auth/token') return json({ accessToken: 'tok', expiresIn: 300 });
    if (url === '/api/admin/llm/test') return json(testResult);
    if (url === '/api/admin/llm/default') admin = { ...admin, defaultModelId: body?.modelId };
    if (url.startsWith('/api/admin/llm')) return json(admin);
    return json({});
  }));
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

const posts = (path: string) => calls.filter((c) => c.url === path && c.method === 'POST').map((c) => c.body);

test('a provider shows what credentials it holds, never their values, and its models with the default marked', async () => {
  render(<LlmPanel />);
  const provider = await screen.findByTestId('llm-provider');
  expect(within(provider).getByTestId('llm-credentials').textContent).toContain('Key stored');
  expect(within(provider).getByTestId('llm-credentials').textContent).toContain('1 header(s)');
  expect(within(provider).getByTestId('llm-model-default')).toBeTruthy();
  expect(within(provider).getByTestId('llm-credentials').getAttribute('data-tooltip')).toBe('x-tenant');
  expect(screen.getByTestId('llm-default').textContent).toContain('Big');
});

test('a provider shows its host, the whole address on hover', async () => {
  render(<LlmPanel />);
  const host = await screen.findByTestId('llm-provider-host');
  expect(host.textContent).toBe('llm.example');
  expect(host.title).toBe('gpt · https://llm.example/v1');
});

test.each([
  ['gpt', { stored: false }, 'Connects without a key'],
  ['vllm', { stored: true, type: 'none' }, 'Connects without a key'],
  ['gemini', { stored: true, type: 'service_account' }, 'Service account stored'],
  ['gpt', { stored: true, type: 'entra_id' }, 'Entra ID stored'],
  ['claude', { stored: true, type: 'aws_sigv4' }, 'AWS SigV4 stored'],
  ['gemini', { stored: true, type: 'adc' }, "Uses the server's account"],
  ['gpt', { stored: true, type: 'other' }, 'Credentials stored · other'],
  // The agent names credentials of no stated kind api_key, and Vertex takes a service account without stating it.
  ['vertex', { stored: true, type: 'api_key' }, 'Credentials stored'],
])('the credentials of %s %j are named by their kind', async (modelType, credentials, expected) => {
  Object.assign((admin.providers as Record<string, unknown>[])[0], { modelType, credentials });
  render(<LlmPanel />);
  expect((await screen.findByTestId('llm-credentials')).textContent).toBe(expected);
});

const twoModels = () => {
  (admin.providers as Array<{ models: unknown[] }>)[0].models = [
    { id: 'm1', providerId: 'p1', name: 'Big', modelName: 'big-model' }, { id: 'm2', providerId: 'p1', name: 'Small', modelName: 'small-model' },
  ];
};

test('picking another model asks first: cancel changes nothing, confirm makes it the default', async () => {
  twoModels();
  render(<LlmPanel />);
  const radios = await screen.findAllByRole('radio') as HTMLInputElement[];
  expect(radios.map((r) => r.checked)).toEqual([true, false]);

  fireEvent.click(radios[1]);
  expect((await screen.findByRole('alertdialog')).textContent).toContain('Make Small the default?');
  fireEvent.click(document.querySelector('.confirm-dialog__cancel') as HTMLElement);
  await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  expect(posts('/api/admin/llm/default')).toEqual([]);
  expect(radios.map((r) => r.checked)).toEqual([true, false]);

  fireEvent.click(radios[1]);
  await screen.findByRole('alertdialog');
  fireEvent.click(document.querySelector('.confirm-dialog__confirm') as HTMLElement);
  await waitFor(() => expect(posts('/api/admin/llm/default')).toEqual([{ modelId: 'm2' }]));
  await waitFor(() => expect(radios.map((r) => r.checked)).toEqual([false, true]));
  expect(screen.getByTestId('llm-default').textContent).toContain('Small');
});

test('an arrow key moves between the models without picking one', async () => {
  twoModels();
  render(<LlmPanel />);
  const radios = await screen.findAllByRole('radio');
  // The question the test before answered fades out in the page, outside what cleanup takes down.
  await waitFor(() => expect(screen.queryByRole('alertdialog')).toBeNull());
  radios[0].focus();
  expect(fireEvent.keyDown(radios[0], { key: 'ArrowDown' })).toBe(false);
  expect(document.activeElement).toBe(radios[1]);
  fireEvent.keyDown(radios[1], { key: 'ArrowDown' });
  expect(document.activeElement).toBe(radios[0]);
  expect(screen.queryByRole('alertdialog')).toBeNull();
});

test('with no provider the screen says conversations cannot answer, and one can be added', async () => {
  admin = { ...admin, providers: [], defaultModelId: undefined };
  render(<LlmPanel />);
  expect(await screen.findByTestId('llm-no-model')).toBeTruthy();
  expect(screen.queryByTestId('llm-default')).toBeNull();
  fireEvent.click(screen.getByTestId('llm-provider-add'));
  expect(screen.getByTestId('llm-provider-name')).toBeTruthy();
});

test('a new provider sends the API key once; editing it without touching the credentials keeps them', async () => {
  render(<LlmPanel />);
  fireEvent.click(await screen.findByTestId('llm-provider-add'));
  fireEvent.change(screen.getByTestId('llm-provider-name'), { target: { value: 'In-house' } });
  fireEvent.change(screen.getByTestId('llm-provider-type'), { target: { value: 'vllm' } });
  fireEvent.change(screen.getByTestId('llm-provider-url'), { target: { value: 'https://inhouse.example/v1' } });
  const key = screen.getByTestId('llm-provider-key') as HTMLInputElement;
  expect(key.type).toBe('password');
  fireEvent.change(key, { target: { value: 'sk-typed' } });
  fireEvent.click(screen.getByTestId('llm-provider-save'));
  await waitFor(() => expect(posts('/api/admin/llm/providers')).toEqual([
    { name: 'In-house', modelType: 'vllm', url: 'https://inhouse.example/v1', credentials: { api_key: 'sk-typed' } },
  ]));

  fireEvent.click(await screen.findByTestId('llm-provider-edit'));
  fireEvent.change(screen.getByTestId('llm-provider-name'), { target: { value: 'Cloud 2' } });
  fireEvent.click(screen.getByTestId('llm-provider-save'));
  await waitFor(() => expect(posts('/api/admin/llm/providers/p1')).toEqual([
    { name: 'Cloud 2', modelType: 'gpt', url: 'https://llm.example/v1' },
  ]));
});

test('the connection test sends the model being edited on its provider and shows the verdict', async () => {
  testResult = { ok: false, message: 'HTTP 400: Unsupported parameter' };
  render(<LlmPanel />);
  fireEvent.click(await screen.findByTestId('llm-model-add'));
  fireEvent.change(screen.getByTestId('llm-model-model-name'), { target: { value: 'gpt-next' } });
  fireEvent.click(screen.getByTestId('llm-test'));
  const verdict = await screen.findByTestId('llm-test-result');
  expect(verdict.textContent).toContain('LLM connection test failed');
  expect(verdict.textContent).toContain('Unsupported parameter');
  expect(posts('/api/admin/llm/test')).toEqual([
    { providerId: 'p1', modelType: 'gpt', url: 'https://llm.example/v1', modelName: 'gpt-next', maxTokens: null },
  ]);
});

test('a passed connection test is not drawn as a refusal', async () => {
  render(<LlmPanel />);
  fireEvent.click(await screen.findByTestId('llm-model-add'));
  fireEvent.change(screen.getByTestId('llm-model-model-name'), { target: { value: 'gpt-next' } });
  fireEvent.click(screen.getByTestId('llm-test'));
  const line = (await screen.findByTestId('llm-test-result')).closest('.alert') as HTMLElement;
  expect(line.classList.contains('alert--success')).toBe(true);
  expect(document.querySelectorAll('.alert--error')).toHaveLength(0);
});

test('a model is saved whole, the call settings the window does not show sent back as they were', async () => {
  (admin.providers as Array<{ models: unknown[] }>)[0].models = [{
    id: 'm1', providerId: 'p1', name: 'Big', modelName: 'big-model', temperature: 0.7, topK: 40, effort: 'low', streaming: false,
  }];
  render(<LlmPanel />);
  fireEvent.click(await screen.findByTestId('llm-model-edit'));
  fireEvent.change(document.getElementById('llm-model-cw') as HTMLInputElement, { target: { value: '131072' } });
  fireEvent.click(screen.getByTestId('llm-model-save'));
  await waitFor(() => expect(posts('/api/admin/llm/models/m1')).toEqual([{
    name: 'Big', modelName: 'big-model', maxTokens: null, contextWindowTokens: 131072, temperature: 0.7, topP: null, topK: 40,
    thinkingBudget: null, verbosity: null, effort: 'low', streaming: false,
  }]));
});

test('a blank window the provider could not give says so beside the field, and a typed or fetched one says nothing', async () => {
  (admin.providers as Array<{ models: unknown[] }>)[0].models = [
    { id: 'm1', providerId: 'p1', name: 'Gw', modelName: 'gw-model', windowFetch: 'failed' },
    { id: 'm2', providerId: 'p1', name: 'Typed', modelName: 'typed-model', contextWindowTokens: 64000, windowFetch: 'failed' },
    { id: 'm3', providerId: 'p1', name: 'Fetched', modelName: 'fetched-model', windowFetch: 'fetched' },
  ];
  render(<LlmPanel />);
  const edit = await screen.findAllByTestId('llm-model-edit');
  fireEvent.click(edit[0]);
  expect(await screen.findByText('Automatic lookup failed — enter it yourself.')).toBeTruthy();
  fireEvent.change(document.getElementById('llm-model-cw') as HTMLInputElement, { target: { value: '131072' } });
  expect(screen.queryByText('Automatic lookup failed — enter it yourself.')).toBeNull();
});
