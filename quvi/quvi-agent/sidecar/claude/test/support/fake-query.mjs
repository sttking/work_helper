// A `query` the daemon loads in place of the SDK (QUVI_SIDECAR_QUERY_MODULE) — for the tests that start real processes.
// On each user message it streams three drafts a short while apart, then ends the turn. The message `work` starts a background
// task first, and `work done` ends it. It writes what it was opened with beside the socket, so a test can read it.

import { writeFileSync } from 'node:fs';

const STEP_MS = Number(process.env.FAKE_STEP_MS || 200);

export function query({ prompt, options }) {
  writeFileSync(
    `${process.env.QUVI_SIDECAR_SOCKET}.options.json`,
    JSON.stringify({ env: options.env, mcpServers: options.mcpServers, resume: options.resume, sessionId: options.sessionId }),
  );
  const pending = [];
  let wake = null;
  const push = (m) => {
    pending.push(m);
    wake?.();
    wake = null;
  };
  void (async () => {
    let n = 0;
    for await (const m of prompt) {
      n += 1;
      const id = `msg_${n}`;
      const said = String(m.message.content);
      if (said === 'work') push({ type: 'system', subtype: 'background_tasks_changed', tasks: [{ task_id: 's1', task_type: 'local_agent' }] });
      if (said === 'work done') push({ type: 'system', subtype: 'background_tasks_changed', tasks: [] });
      push({ type: 'stream_event', event: { type: 'message_start', message: { id } }, parent_tool_use_id: null });
      for (const word of ['one ', 'two ', 'three']) {
        await new Promise((r) => setTimeout(r, STEP_MS));
        push({ type: 'stream_event', event: { type: 'content_block_delta', index: 0, delta: { type: 'text_delta', text: word } }, parent_tool_use_id: null });
      }
      push({ type: 'assistant', message: { id, content: [{ type: 'text', text: `echo: ${m.message.content} (one two three)` }] }, parent_tool_use_id: null });
      push({ type: 'result', subtype: 'success', is_error: false, result: 'done', usage: { input_tokens: 1, output_tokens: 1 } });
    }
  })();
  return {
    async *[Symbol.asyncIterator]() {
      for (;;) {
        while (pending.length) yield pending.shift();
        await new Promise((r) => (wake = r));
      }
    },
    async interrupt() {},
    close() {},
    async setMcpServers(servers) {
      writeFileSync(`${process.env.QUVI_SIDECAR_SOCKET}.mcp.json`, JSON.stringify(servers));
    },
    async setModel() {},
  };
}
