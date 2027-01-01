// A model the real Claude CLI talks to in a test: it makes the calls it was given, in order.

import { createServer } from 'node:http';
import type { AddressInfo } from 'node:net';

/** A tool call; null ends the turn with the word "ok". */
export type Call = { name: string; input: object } | null;

export interface Model {
  url: string;
  /** What each request of a turn carried, as sent. */
  asked: string[];
  close(): void;
}

/** `beforeAnswer` runs once the nth request (from 1) has come and holds its answer until it settles. */
export async function scriptedModel(calls: Call[], beforeAnswer: (n: number) => Promise<void> = async () => undefined): Promise<Model> {
  const left = [...calls];
  const requests: string[] = [];
  const server = createServer((req, res) => {
    let body = '';
    req.on('data', (c) => (body += c));
    req.on('end', async () => {
      if (!/^\/v1\/messages(\?|$)/.test(req.url ?? '')) {
        res.writeHead(404, { 'content-type': 'application/json' }).end('{}');
        return;
      }
      const asked = JSON.parse(body);
      // A request without tools is the CLI's own side work, not the turn's.
      const ofTurn = asked.tools?.length > 0;
      const call = ofTurn ? (left.shift() ?? null) : null;
      if (ofTurn) await beforeAnswer(requests.push(body));
      const block = call ? { type: 'tool_use', id: `toolu_${left.length}`, name: call.name, input: {} } : { type: 'text', text: '' };
      const delta = call ? { type: 'input_json_delta', partial_json: JSON.stringify(call.input) } : { type: 'text_delta', text: 'ok' };
      const message = { id: 'msg_1', type: 'message', role: 'assistant', model: asked.model, content: [], stop_reason: null, stop_sequence: null };
      const events = [
        { type: 'message_start', message: { ...message, usage: { input_tokens: 1, output_tokens: 1 } } },
        { type: 'content_block_start', index: 0, content_block: block },
        { type: 'content_block_delta', index: 0, delta },
        { type: 'content_block_stop', index: 0 },
        { type: 'message_delta', delta: { stop_reason: call ? 'tool_use' : 'end_turn', stop_sequence: null }, usage: { output_tokens: 1 } },
        { type: 'message_stop' },
      ];
      res.writeHead(200, { 'content-type': 'text/event-stream' });
      res.end(events.map((e) => `event: ${e.type}\ndata: ${JSON.stringify(e)}\n\n`).join(''));
    });
  });
  await new Promise<void>((r) => server.listen(0, '127.0.0.1', r));
  return { url: `http://127.0.0.1:${(server.address() as AddressInfo).port}`, asked: requests, close: () => server.close() };
}
