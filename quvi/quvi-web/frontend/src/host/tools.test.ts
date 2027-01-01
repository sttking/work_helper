import { beforeEach, describe, expect, test, vi } from 'vitest';

const posted: any[] = [];
let answers: any[] = [];
vi.mock('../auth/token', () => ({
  authFetch: vi.fn(async (_url: string, init: RequestInit) => {
    posted.push(JSON.parse(String(init.body)));
    const next = answers.shift();
    return new Response(JSON.stringify(next.body), { status: next.status ?? 200 });
  }),
}));

import { callAppTool } from './tools';

/**
 * invariant — an app's write is put to the person on every call before anything runs: an approval is sent with its own
 * confirmation once, a refusal reaches the server only as a rejection, and a read quring does not ask about runs at once.
 */
describe('callAppTool', () => {
  beforeEach(() => {
    posted.length = 0;
    answers = [];
  });

  test('a read runs at once without asking', async () => {
    answers = [{ body: { status: 'done', text: '[]' } }];
    const ask = vi.fn();
    const result = await callAppTool('_probe', 'quvi-data', 'tables.list', {}, ask);
    expect(ask).not.toHaveBeenCalled();
    expect(result).toEqual({ content: [{ type: 'text', text: '[]' }], isError: false });
    expect(posted).toEqual([{ server: 'quvi-data', name: 'tables.list', arguments: {} }]);
  });

  test('a write is asked, and only the approval sends it on with that confirmation', async () => {
    answers = [
      { body: { status: 'confirm', confirmation: 'c1', summary: ['SaveThing (tickets)', 'text: hi'], asker: 'quring', expiresIn: 600 } },
      { body: { status: 'done', text: 'saved' } },
    ];
    const ask = vi.fn(async () => true);
    const result = await callAppTool('_probe', 'tickets', 'SaveThing', { text: 'hi' }, ask);
    expect(ask).toHaveBeenCalledWith(['SaveThing (tickets)', 'text: hi'], 'quring', 600);
    expect(posted[1]).toEqual({ server: 'tickets', name: 'SaveThing', arguments: { text: 'hi' }, confirmation: 'c1', decision: 'approve' });
    expect(result.isError).toBe(false);
  });

  test('a rejected write comes back as an error and is sent only as a rejection', async () => {
    answers = [
      { body: { status: 'confirm', confirmation: 'c2', summary: ['SaveThing (tickets)'], asker: 'quring' } },
      { body: { status: 'rejected', text: 'The person rejected this. Nothing was written.' } },
    ];
    const result = await callAppTool('_probe', 'tickets', 'SaveThing', {}, async () => false);
    expect(posted[1].decision).toBe('reject');
    expect(result).toEqual({ content: [{ type: 'text', text: 'The person rejected this. Nothing was written.' }], isError: true });
  });

  test('a question whose time passed sends no decision, and the app is told it was neither approved nor rejected', async () => {
    answers = [{ body: { status: 'confirm', confirmation: 'c3', summary: ['SaveThing (tickets)'], asker: 'quring', expiresIn: 600 } }];
    const result = await callAppTool('_probe', 'tickets', 'SaveThing', {}, async () => null);
    expect(posted).toHaveLength(1);
    expect(result.isError).toBe(true);
    expect(result.content[0].text).toContain('neither approved nor rejected');
  });

  test('an approval the server found too late puts the question up again as one whose time passed', async () => {
    answers = [
      { body: { status: 'confirm', confirmation: 'c4', summary: ['SaveThing (tickets)'], asker: 'quring', expiresIn: 600 } },
      { body: { status: 'expired', text: 'The time to answer passed.' } },
    ];
    const ask = vi.fn(async (_summary: string[], _asker: string, expiresIn?: number) => (expiresIn === 0 ? null : true));
    const result = await callAppTool('_probe', 'tickets', 'SaveThing', {}, ask);
    expect(ask.mock.calls.map((c) => c[2])).toEqual([600, 0]);
    expect(posted).toHaveLength(2);
    expect(result).toEqual({ content: [{ type: 'text', text: 'The time to answer passed.' }], isError: true });
  });

  test('two calls of the same write are asked twice', async () => {
    const confirm = { body: { status: 'confirm', confirmation: 'c', summary: ['SaveThing (tickets)'], asker: 'quring' } };
    answers = [confirm, { body: { status: 'done', text: 'a' } }, confirm, { body: { status: 'done', text: 'b' } }];
    const ask = vi.fn(async () => true);
    await callAppTool('_probe', 'tickets', 'SaveThing', {}, ask);
    await callAppTool('_probe', 'tickets', 'SaveThing', {}, ask);
    expect(ask).toHaveBeenCalledTimes(2);
  });

  test('a refusal from quring throws its code', async () => {
    answers = [{ status: 404, body: { code: 'appTool.notFound', message: 'no' } }];
    await expect(callAppTool('_probe', 'elsewhere', 'X', {}, vi.fn())).rejects.toThrow('appTool.notFound');
  });
});
