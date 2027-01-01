// Ported from web_quvi chat-send-failure-text.test.mjs.
// invariant — the conversation screen never writes a response body's JSON ({"message": ...}) or the browser's own exception
// text ("Failed to fetch") into the conversation. A failure the agent answered shows only the sentence it wrote for a person;
// one that never reached it says the connection failed. (web_quvi's ScreenError case has no counterpart: this screen throws
// no sentence of its own.)
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, expect, test, vi } from 'vitest';
import { ApiError } from './api';
import { describeFailure } from './failure';
import { SessionScreen } from './SessionScreen';

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});

test('a failure the agent answered shows only the sentence it wrote', () => {
  expect(describeFailure(new ApiError(503, 'The server is not ready yet.'))).toBe('The server is not ready yet.');
});

test('a failure whose body could not be read folds into the general sentence', () => {
  expect(describeFailure(new ApiError(502, ''))).toBe('An error occurred.');
});

test('a failure that never reached the agent says the connection failed, not the browser\'s text', () => {
  expect(describeFailure(new TypeError('Failed to fetch'))).toBe('Could not connect to the server. Try again in a moment.');
  expect(describeFailure({ type: 'error' })).toBe('Could not connect to the server. Try again in a moment.');
});

test('a browser exception from a 200 that was not JSON shows the general sentence, not its text', () => {
  expect(describeFailure(new SyntaxError('Unexpected token \'<\', "<html>" is not valid JSON'))).toBe('An error occurred.');
});

test('an error the screen did not throw to be shown keeps its message out of the conversation', () => {
  expect(describeFailure(new Error('WebSocket closed'))).toBe('An error occurred.');
});

function serve(onMessage: () => Response | Promise<Response>) {
  vi.stubGlobal('fetch', vi.fn(async (url: string) => {
    if (url.endsWith('/stream')) return new Response(new ReadableStream(), { status: 200 });
    if (url.endsWith('/messages')) return onMessage();
    return new Response('{}', { status: 200 });
  }));
}

async function send(text: string) {
  fireEvent.change(screen.getByLabelText('Message'), { target: { value: text } });
  await act(async () => { fireEvent.click(screen.getByTestId('send')); });
}

test('a refused send shows the agent\'s sentence, and a send that never left shows the connection sentence', async () => {
  serve(() => new Response(JSON.stringify({ code: 'not.ready', message: 'The server is not ready yet.' }), { status: 503 }));
  render(<SessionScreen id="c1" />);
  await send('hello');
  await waitFor(() => expect(screen.getByRole('alert').textContent).toBe('The server is not ready yet.'));
  expect(screen.getByRole('alert').textContent).not.toContain('{');
  cleanup();

  serve(() => { throw new TypeError('Failed to fetch'); });
  render(<SessionScreen id="c2" />);
  await send('hello');
  await waitFor(() => expect(screen.getByRole('alert').textContent).toBe('Could not connect to the server. Try again in a moment.'));
});

test('a request refused for the conversation\'s or the server\'s state says so in the person\'s language, not in the agent\'s words', () => {
  for (const code of ['session.busy', 'workflow.running', 'session.notRecorded', 'server.switching', 'server.answerLost', 'auth.accountUnavailable']) {
    const shown = describeFailure(new ApiError(409, 'words for a log', code));
    expect(shown, code).not.toContain('words for a log');
    expect(shown, code).not.toBe('An error occurred.');
  }
});

test('words refused because the conversation is busy go back into the input', async () => {
  serve(() => Response.json({ code: 'session.busy', message: 'an earlier request is still being taken' }, { status: 409 }));
  render(<SessionScreen id="c3" />);
  await send('my question');
  await waitFor(() => expect(screen.getByRole('alert').textContent).toContain('still working on an earlier request'));
  expect((screen.getByLabelText('Message') as HTMLTextAreaElement).value).toBe('my question');
});
