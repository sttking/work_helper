import { describe, expect, it } from 'vitest';
import { CLI_SWITCHES } from '../src/options.js';
import { createSession, NOT_YET } from '../src/session.js';
import { FakeClaude } from './support/fake-claude.js';
import { SESSION_ID, TestConn, steppingClock } from './support/scenario.js';

function setup(oomKills?: () => number | null, activeEveryMs?: number, hasRecord?: (id: string) => boolean) {
  const fake = new FakeClaude();
  const logs: string[] = [];
  let added = 0;
  const session = createSession({
    query: fake.query,
    env: { PATH: '/bin', ANTHROPIC_API_KEY: 'sk-leak', QUVI_TOKEN: 'human-token', QUVI_CLAUDE_BIN: '/opt/claude' },
    cwd: '/work/space',
    newSessionId: () => SESSION_ID,
    newMessageId: () => `added-${++added}`,
    now: steppingClock(),
    log: (l) => logs.push(l),
    oomKills,
    queuedWaitMs: 200,
    movableWaitMs: 0,
    activeEveryMs,
    hasRecord,
  });
  const conn = new TestConn();
  const send = (o: object) => session.handle(conn, JSON.stringify(o));
  const open = (extra: object = {}) =>
    send({ op: 'open', id: 'o', conversationId: 'conv-1', relay: { url: 'http://127.0.0.1:8020/mcp-relay' }, model: 'claude-sonnet-5-5', ...extra });
  return { fake, logs, session, conn, send, open };
}

const result = { type: 'result', subtype: 'success', is_error: false, result: 'ok', usage: {} };

describe('how a session opens Claude', () => {
  it('opens a new record under the session id, strict, with the wall as the permission list and the model named', async () => {
    const { fake, send, open, conn } = setup();
    await open({ instructions: 'Be brief.', effort: 'high' });
    await send({ op: 'refreshTurnCredentials', id: 'r', token: 'qrt1.abc' });
    await send({ op: 'say', id: 's', text: 'hi' });
    const o = fake.last.options;
    expect(o).toMatchObject({
      sessionId: SESSION_ID,
      model: 'claude-sonnet-5-5',
      effort: 'high',
      strictMcpConfig: true,
      permissionMode: 'bypassPermissions',
      settingSources: ['project'],
      systemPrompt: { type: 'preset', preset: 'claude_code', append: 'Be brief.', snapshot: false },
      cwd: '/work/space',
      pathToClaudeCodeExecutable: '/opt/claude',
    });
    expect(o).not.toHaveProperty('resume');
    expect(o.mcpServers).toEqual({});
    expect(fake.mcpUpdates).toEqual([{ relay: { type: 'http', url: 'http://127.0.0.1:8020/mcp-relay', timeout: 3_600_000, headers: { Authorization: 'Bearer qrt1.abc' } } }]);
    expect(conn.lines.length).toBeGreaterThan(0);
  });

  it('meets no server at all until a turn token has been handed over', async () => {
    const { fake, send, open } = setup();
    await open();
    await send({ op: 'say', id: 's', text: 'hi' });
    expect(fake.last.options.mcpServers).toEqual({});
    expect(fake.mcpUpdates).toEqual([]);
  });

  it('is never in the options a session opens with, a reopening included — it goes on the live session', async () => {
    const { fake, send, open, conn } = setup();
    await open({ instructions: 'one' });
    await send({ op: 'refreshTurnCredentials', id: 'r', token: 'qrt1.SECRET' });
    await send({ op: 'say', id: 's1', text: 'a' });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    await open({ instructions: 'two' });
    await send({ op: 'say', id: 's2', text: 'b' });
    expect(fake.opened).toHaveLength(2);
    for (const o of fake.opened) expect(JSON.stringify(o.options)).not.toContain('SECRET');
    expect(fake.mcpUpdates).toHaveLength(2);
    expect(JSON.stringify(fake.mcpUpdates[1])).toContain('Bearer qrt1.SECRET');
  });

  it('goes back to the default model when a later attach names none', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    await open({ model: undefined });
    await send({ op: 'say', id: 's2', text: 'b' });
    await waitFor(() => fake.models.includes('default'));
    expect(fake.opened).toHaveLength(1);
  });

  it('resumes the record it was named, and names the model on the resume as well', async () => {
    const { fake, send, open } = setup();
    await open({ orchestratorSessionId: SESSION_ID });
    await send({ op: 'say', id: 's', text: 'hi' });
    expect(fake.last.options).toMatchObject({ resume: SESSION_ID, model: 'claude-sonnet-5-5' });
    expect(fake.last.options).not.toHaveProperty('sessionId');
  });

  it('puts only the names it allows into the CLI environment — no key, no token of the person', async () => {
    const { fake, send, open } = setup();
    await open();
    await send({ op: 'say', id: 's', text: 'hi' });
    expect(Object.keys(fake.last.options.env).sort()).toEqual([...Object.keys(CLI_SWITCHES), 'PATH'].sort());
    expect(JSON.stringify(fake.last.options)).not.toContain('human-token');
    expect(JSON.stringify(fake.last.options)).not.toContain('sk-leak');
  });

  it('reopens between turns when the system prompt changes, as a resume', async () => {
    const { fake, send, open, conn } = setup();
    await open({ instructions: 'one' });
    await send({ op: 'say', id: 's1', text: 'a' });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    await open({ instructions: 'two' });
    await send({ op: 'say', id: 's2', text: 'b' });
    expect(fake.opened).toHaveLength(2);
    expect(fake.opened[1].options).toMatchObject({ resume: SESSION_ID, systemPrompt: { append: 'two' } });
    expect(fake.closed).toBe(1);
  });
});

describe('the instructions that come with a turn token', () => {
  // Longer than the 4,096 characters at which Claude Code cuts an MCP server's instructions.
  const long = `${'Memory line.\n'.repeat(1_000)}the last line`;

  it('are the appended system prompt, whole', async () => {
    const { fake, send, open } = setup();
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r', token: 'qrt1.one', instructions: long });
    await send({ op: 'say', id: 's', text: 'hi' });
    expect(fake.last.options.systemPrompt.append).toBe(long);
  });

  it('reopen the session between turns when they change, and only then, putting the new token on the new session', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    const turn = async (n: number, instructions: string) => {
      await send({ op: 'refreshTurnCredentials', id: `r${n}`, token: `qrt1.t${n}`, instructions });
      await send({ op: 'say', id: `s${n}`, text: `turn ${n}` });
      // A result that comes before the words are with Claude is not this turn's end.
      await waitFor(() => fake.last?.userMessages.some((m) => m.message.content === `turn ${n}`) === true);
      await fake.push(result);
      await waitFor(() => conn.lines.filter((l) => l.type === 'turn.completed').length === n);
    };
    await turn(1, 'one');
    await turn(2, 'one');
    expect(fake.opened).toHaveLength(1);
    await turn(3, long);
    expect(fake.opened).toHaveLength(2);
    expect(fake.opened[1].options).toMatchObject({ resume: SESSION_ID, systemPrompt: { append: long } });
    expect(fake.closed).toBe(1);
    // One connection per turn: none was made for the session that was about to close.
    expect(fake.mcpUpdates.map((u) => (u as any).relay.headers.Authorization)).toEqual(['Bearer qrt1.t1', 'Bearer qrt1.t2', 'Bearer qrt1.t3']);
  });

  it('that come during a turn leave it alone and open the next one', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r1', token: 'qrt1.one', instructions: 'one' });
    await send({ op: 'say', id: 's1', text: 'a' });
    await send({ op: 'refreshTurnCredentials', id: 'r2', token: 'qrt1.two', instructions: 'two' });
    expect(fake.opened).toHaveLength(1);
    expect(fake.closed).toBe(0);
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    await send({ op: 'say', id: 's2', text: 'b' });
    await waitFor(() => fake.opened.length === 2);
    expect(fake.opened[1].options).toMatchObject({ resume: SESSION_ID, systemPrompt: { append: 'two' } });
  });
});

// invariant — background work goes on when the next message brings other instructions, and ends only with the person told;
// it keeps the relay token it runs on for as long as the agent holds that token.
// Rule: CCH-I42b · AGH-C5 · AGH-I37
describe('a session with background work', () => {
  const working = async () => {
    const s = setup();
    const { fake, send, open, conn } = s;
    let n = 0;
    const turn = async (text: string, credentials: object) => {
      n += 1;
      await send({ op: 'refreshTurnCredentials', id: `r${n}`, token: `qrt1.t${n}`, ...credentials });
      await send({ op: 'say', id: `s${n}`, text });
      await waitFor(() => fake.last?.userMessages.some((m) => m.message.content.startsWith(text)) === true);
      await fake.push(result);
      await waitFor(() => conn.lines.filter((l) => l.type === 'turn.completed').length === n);
      return fake.last.userMessages.at(-1).message.content as string;
    };
    const tasks = (...list: object[]) => fake.push({ type: 'system', subtype: 'background_tasks_changed', tasks: list });
    await open();
    await turn('first', { instructions: 'one' });
    await tasks({ task_id: 'b1', task_type: 'local_bash' });
    return { ...s, turn, tasks };
  };

  it('is not reopened for changed instructions, which wait for the first turn after the work', async () => {
    const { fake, conn, turn, tasks } = await working();
    expect(await turn('second', { instructions: 'two' })).toBe('second');
    expect(await turn('third', { instructions: 'three' })).toBe('third');
    expect(fake.opened).toHaveLength(1);
    expect(fake.closed).toBe(0);
    const said = conn.lines.filter((l) => l.type === 'item.completed').map((l) => (l.item as any).text);
    expect(said).toEqual(['first', 'second', 'third']);
    await tasks();
    expect(await turn('fourth', { instructions: 'three' })).toBe('fourth');
    expect(fake.opened).toHaveLength(2);
    expect(fake.last.options).toMatchObject({ resume: SESSION_ID, systemPrompt: { append: 'three' } });
  });

  const applied = (fake: FakeClaude) => fake.mcpUpdates.map((u) => (u as any).relay.headers.Authorization);
  const refreshed = (conn: TestConn) => conn.lines.filter((l) => l.type === 'refreshed').map((l) => l.kept === true);

  it('stays on the token the work runs on while the agent holds it, and the first turn after the work puts its own on', async () => {
    const { fake, conn, turn, tasks } = await working();
    await turn('second', { heldTokens: ['qrt1.t1'] });
    await turn('third', { heldTokens: ['qrt1.t1'] });
    expect(applied(fake)).toEqual(['Bearer qrt1.t1']);
    await tasks();
    await turn('fourth', { heldTokens: ['qrt1.t1'] });
    expect(applied(fake)).toEqual(['Bearer qrt1.t1', 'Bearer qrt1.t4']);
    expect(refreshed(conn)).toEqual([false, true, true, false]);
  });

  it('puts the new token on when the agent does not hold the one the work runs on', async () => {
    const { fake, conn, turn } = await working();
    await turn('second', { heldTokens: ['qrt1.other'] });
    expect(applied(fake)).toEqual(['Bearer qrt1.t1', 'Bearer qrt1.t2']);
    expect(refreshed(conn)).toEqual([false, false]);
  });

  it('keeps to what it said when the work ends between the token and the words, a reopening included', async () => {
    const { fake, send, tasks } = await working();
    await send({ op: 'refreshTurnCredentials', id: 'r', token: 'qrt1.t2', instructions: 'two', heldTokens: ['qrt1.t1'] });
    await tasks();
    await send({ op: 'say', id: 's', text: 'second' });
    await waitFor(() => fake.opened.length === 2 && fake.last.userMessages.length === 1);
    expect(applied(fake)).toEqual(['Bearer qrt1.t1', 'Bearer qrt1.t1']);
  });

  it("leaves none of a speaker's Memory in the record that another speaker's session goes on with", async () => {
    const { fake, send, turn } = await working();
    await turn('second', { instructions: '# User memory\nFIRST-SPEAKER-MEMORY' });
    await turn('third', { instructions: '# User memory\nFIRST-SPEAKER-MEMORY, changed' });
    // SBX-I19: the agent closes the session before another person's turn, and a new sidecar resumes its record.
    await send({ op: 'close', id: 'c' });
    // The record holds the words; the system prompt stays out of it.
    expect(JSON.stringify(fake.opened.map((o) => o.userMessages))).not.toContain('FIRST-SPEAKER-MEMORY');
    expect(fake.opened.every((o) => o.options.systemPrompt.snapshot === false)).toBe(true);
    const next = setup();
    await next.open({ orchestratorSessionId: SESSION_ID });
    await next.send({ op: 'refreshTurnCredentials', id: 'r', token: 'qrt1.next', instructions: '# User memory\nNEXT-SPEAKER-MEMORY' });
    await next.send({ op: 'say', id: 's', text: 'hello' });
    await waitFor(() => next.fake.last?.userMessages.length === 1);
    expect(next.fake.last.options).toMatchObject({ resume: SESSION_ID, systemPrompt: { append: '# User memory\nNEXT-SPEAKER-MEMORY' } });
    expect(next.fake.last.userMessages[0].message.content).toBe('hello');
  });

  it('gives a slash command alone, and the news that the work was ended with the next words', async () => {
    const { turn } = await working();
    expect(await turn('/compact', { instructions: 'one', toolsOff: ['Bash'] })).toBe('/compact');
    expect(await turn('then', { instructions: 'one', toolsOff: ['Bash'] })).toMatch(/^then\n\n\[The background work you left running was ended/);
  });

  it('is reopened for a tool newly turned off, and the person and Claude are told that the work was ended', async () => {
    const { fake, conn, turn } = await working();
    expect(await turn('second', { instructions: 'one', toolsOff: ['NoCounterpart'] })).toBe('second');
    expect(fake.opened).toHaveLength(1);
    expect(await turn('third', { instructions: 'one', toolsOff: ['Bash'] })).toMatch(/^third\n\n\[The background work you left running was ended/);
    expect(fake.opened).toHaveLength(2);
    expect(fake.last.options.disallowedTools).toContain('Bash');
    expect(conn.lines.filter((l) => l.type === 'notice')).toMatchObject([{ turnId: 't3', level: 'warn', code: 'background_ended', text: expect.stringContaining('Background work') }]);
    expect(await turn('fourth', { instructions: 'one', toolsOff: ['Bash'] })).toBe('fourth');
  });
});

describe('what goes to Claude as the person says it', () => {
  it('sends a started turn plain and a joined one for the next tool boundary', async () => {
    const { fake, send, open } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'first' });
    await send({ op: 'say', id: 's2', text: 'second' });
    await fake.push({ type: 'assistant', message: { id: 'm', content: [] }, parent_tool_use_id: null });
    expect(fake.last.userMessages).toEqual([
      { type: 'user', message: { role: 'user', content: 'first' }, parent_tool_use_id: null },
      { type: 'user', message: { role: 'user', content: 'second' }, parent_tool_use_id: null, priority: 'next', uuid: 'added-1' },
    ]);
  });
});

describe('words sent into a running turn', () => {
  const echo = (uuid: string) => ({ type: 'user', isReplay: true, uuid, message: { role: 'user', content: 'x' }, parent_tool_use_id: null });
  const words = (conn: TestConn) => conn.lines.filter((l) => (l.item as any)?.type === 'userMessage').map((l) => [l.turnId, (l.item as any).text]);

  it('stay in the conversation, and the person is told, when Claude is gone before it takes them', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'first' });
    await send({ op: 'say', id: 's2', text: 'second' });
    expect(words(conn)).toEqual([['t1', 'first']]);
    fake.failWith = 'gone';
    await fake.push({ type: 'system', subtype: 'status' });
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    expect(words(conn)).toEqual([['t1', 'first'], ['t1', 'second']]);
    expect(conn.lines.slice(-3).map((l) => l.type)).toEqual(['notice', 'untaken', 'turn.completed']);
    expect(conn.lines.at(-3)).toMatchObject({ level: 'warn', code: 'untaken', count: 1 });
  });

  it('stand in the turn whose result names them when no echo came', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'first' });
    await send({ op: 'say', id: 's2', text: 'second' });
    await fake.push({ ...result, user_message_uuids: ['added-1'] });
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    expect(words(conn)).toEqual([['t1', 'first'], ['t1', 'second']]);
  });

  it('are told to an agent that attaches while they wait', async () => {
    const { send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'first' });
    await send({ op: 'say', id: 's2', text: 'second' });
    await open();
    expect(conn.lines.filter((l) => l.type === 'opened').map((l) => l.untaken)).toEqual([undefined, ['second']]);
  });

  const queued = (uuid: string) => ({ type: 'command_lifecycle', command_uuid: uuid, state: 'queued' });
  const dropped = (uuid: string) => ({ type: 'command_lifecycle', command_uuid: uuid, state: 'cancelled' });
  const waiting = (conn: TestConn) => conn.lines.filter((l) => l.type === 'untaken').at(-1)?.texts;
  const outcome = async (conn: TestConn, id: string) => {
    const reply = () => conn.lines.find((l) => l.id === id);
    await waitFor(() => reply() != null);
    return reply();
  };

  // property — the answer is the truth: withdrawn words never reach Claude or the conversation, and the others do.
  it('that are withdrawn before Claude holds them are withdrawn once it does', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'first' });
    await send({ op: 'say', id: 's2', text: 'second' });
    await fake.push({ type: 'system', subtype: 'status' });
    await send({ op: 'withdraw', id: 'w', text: 'second' });
    await fake.push({ type: 'system', subtype: 'status' });
    expect(fake.cancels).toEqual([]);
    await fake.push(queued('added-1'));
    expect(await outcome(conn, 'w')).toEqual({ type: 'withdrawn', id: 'w', withdrawn: true });
    expect(fake.cancels).toEqual(['added-1']);
    expect(waiting(conn)).toEqual([]);
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    expect(words(conn)).toEqual([['t1', 'first']]);
  });

  it('that Claude takes while they are being withdrawn stand in the conversation, and the answer says so', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'first' });
    await send({ op: 'say', id: 's2', text: 'second' });
    await fake.push(queued('added-1'));
    let answer!: (cancelled: boolean) => void;
    fake.cancel = () => new Promise((r) => (answer = r));
    await send({ op: 'withdraw', id: 'w', text: 'second' });
    await waitFor(() => answer != null);
    await fake.push(echo('added-1'));
    await fake.push({ type: 'system', subtype: 'status' });
    answer(false);
    expect(await outcome(conn, 'w')).toEqual({ type: 'withdrawn', id: 'w', withdrawn: false });
    expect(words(conn)).toEqual([['t1', 'first'], ['t1', 'second']]);
  });

  it('that Claude drops after it said it had not are given to it again', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'first' });
    await send({ op: 'say', id: 's2', text: 'second' });
    await fake.push(queued('added-1'));
    fake.cancel = () => false;
    await send({ op: 'withdraw', id: 'w', text: 'second' });
    expect(await outcome(conn, 'w')).toEqual({ type: 'withdrawn', id: 'w', withdrawn: false });
    expect(waiting(conn)).toEqual(['second']);
    await fake.push(dropped('added-1'));
    await waitFor(() => fake.last.userMessages.length === 3);
    expect(fake.last.userMessages[2]).toMatchObject({ uuid: 'added-2', message: { content: 'second' } });
    await fake.push(echo('added-2'));
    await waitFor(() => words(conn).length === 2);
    expect(waiting(conn)).toEqual([]);
  });

  it('are left waiting when Claude does not say what became of them', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'first' });
    await send({ op: 'say', id: 's2', text: 'second' });
    await fake.push({ type: 'system', subtype: 'status' });
    await send({ op: 'withdraw', id: 'w', text: 'second' });
    // The stop does not wait behind it.
    await send({ op: 'interrupt', id: 'i' });
    expect(conn.lines.some((l) => l.type === 'interrupted')).toBe(true);
    expect(await outcome(conn, 'w')).toMatchObject({ type: 'error', code: 'withdraw_failed' });
    expect(fake.cancels).toEqual([]);
    expect(waiting(conn)).toEqual(['second']);
  });

  it('are withdrawn without Claude while the turn still waits for the relay, the last of the same words first', async () => {
    const { fake, send, open, conn } = setup();
    let ready!: () => void;
    fake.relay = new Promise((r) => (ready = r));
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r', token: 'qrt1.a' });
    await send({ op: 'say', id: 's1', text: 'first' });
    for (const text of ['again', 'other', 'again']) await send({ op: 'say', id: text, text });
    await send({ op: 'withdraw', id: 'w', text: 'again' });
    expect(await outcome(conn, 'w')).toMatchObject({ withdrawn: true });
    expect(waiting(conn)).toEqual(['again', 'other']);
    ready();
    await waitFor(() => fake.last.userMessages.length === 3);
    expect(fake.last.userMessages.map((m) => m.message.content)).toEqual(['first', 'again', 'other']);
  });

  it('go to the session that replaces the one they waited in', async () => {
    const { fake, send, open, conn } = setup();
    await open({ instructions: 'one' });
    await send({ op: 'say', id: 's1', text: 'first' });
    await send({ op: 'say', id: 's2', text: 'second' });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    await open({ instructions: 'two' });
    await send({ op: 'say', id: 's3', text: 'third' });
    await waitFor(() => fake.opened.length === 2 && fake.last.userMessages.length === 2);
    expect(fake.last.userMessages.map((m) => m.message.content)).toEqual(['second', 'third']);
  });

  it('are the only echoes that begin a turn', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'first' });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    await fake.push(echo('of-something-else'));
    await fake.push({ type: 'system', subtype: 'status' });
    expect(conn.lines.filter((l) => l.type === 'turn.started')).toHaveLength(1);
  });
});

describe('the turn token', () => {
  it('waits for the turn to end when it comes during one, and goes on the session at the next turn', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r1', token: 'qrt1.one' });
    await send({ op: 'say', id: 's1', text: 'a' });
    await send({ op: 'refreshTurnCredentials', id: 'r2', token: 'qrt1.two' });
    const refreshed = conn.lines.filter((l) => l.type === 'refreshed');
    expect(refreshed.map((l) => l.applied)).toEqual([true, false]);
    expect(fake.mcpUpdates).toHaveLength(1);
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    await send({ op: 'say', id: 's2', text: 'b' });
    expect(fake.mcpUpdates[1]).toEqual({ relay: { type: 'http', url: 'http://127.0.0.1:8020/mcp-relay', timeout: 3_600_000, headers: { Authorization: 'Bearer qrt1.two' } } });
  });

  it('goes on the live session at once between turns', async () => {
    const { fake, send, open } = setup();
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r1', token: 'qrt1.one' });
    await send({ op: 'say', id: 's1', text: 'a' });
    await fake.push(result);
    await waitFor(() => fake.interrupts === 0 && true);
    await new Promise((r) => setTimeout(r, 20));
    await send({ op: 'refreshTurnCredentials', id: 'r2', token: 'qrt1.two' });
    expect(fake.mcpUpdates).toHaveLength(2);
  });
});

describe('a Claude that says nothing', () => {
  it('is told apart from one whose words are no event of their own', async () => {
    const { fake, send, open, conn } = setup(undefined, 0);
    await open();
    await send({ op: 'say', id: 's', text: 'think hard' });
    await fake.push({ type: 'stream_event', parent_tool_use_id: 'task-call', event: { type: 'content_block_delta', delta: { type: 'text_delta', text: 'x' } } });
    expect(conn.lines.at(-1)).toEqual({ type: 'active', turnId: 't1' });
  });

  it('and never answers an interrupt does not keep the session from closing', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's', text: 'a' });
    await waitFor(() => fake.last?.userMessages.length === 1);
    fake.interrupted = new Promise(() => undefined);
    void send({ op: 'interrupt', id: 'i' });
    await waitFor(() => fake.interrupts === 1);
    expect(await send({ op: 'close', id: 'c' })).toBe('exit');
    expect(fake.closed).toBe(1);
    expect(conn.lines.at(-1)).toEqual({ type: 'closed', id: 'c' });
  });
});

describe('a relay that answers late', () => {
  function hold(fake: FakeClaude) {
    let release!: () => void;
    let refuse!: (e: Error) => void;
    fake.relay = new Promise<void>((ok, no) => {
      release = ok;
      refuse = no;
    });
    fake.relay.catch(() => undefined);
    return { release: () => ((fake.relay = null), release()), refuse: (m: string) => ((fake.relay = null), refuse(new Error(m))) };
  }

  /** The request was answered without waiting for the relay. */
  async function answered(p: Promise<unknown>): Promise<boolean> {
    return Promise.race([p.then(() => true), new Promise<boolean>((r) => setTimeout(() => r(false), 200))]);
  }

  it('holds neither the turn’s start nor the person’s words, which reach Claude once the session stands', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r1', token: 'qrt1.one' });
    const relay = hold(fake);
    expect(await answered(send({ op: 'say', id: 's1', text: 'first' }))).toBe(true);
    expect(conn.lines.slice(-3).map((l) => l.type)).toEqual(['said', 'turn.started', 'item.completed']);
    expect(await answered(send({ op: 'say', id: 's2', text: 'second' }))).toBe(true);
    expect(fake.last.userMessages).toEqual([]);
    relay.release();
    await waitFor(() => fake.last.userMessages.length === 2);
    expect(fake.last.userMessages.map((m) => m.message.content)).toEqual(['first', 'second']);
  });

  it('does not hold the hand-over of the next turn’s token, which is on the session before that turn’s words are', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r1', token: 'qrt1.one' });
    await send({ op: 'say', id: 's1', text: 'a' });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    const relay = hold(fake);
    expect(await answered(send({ op: 'refreshTurnCredentials', id: 'r2', token: 'qrt1.two' }))).toBe(true);
    expect(await answered(send({ op: 'say', id: 's2', text: 'b' }))).toBe(true);
    await new Promise((r) => setTimeout(r, 20));
    expect(fake.last.userMessages.map((m) => m.message.content)).toEqual(['a']);
    relay.release();
    await waitFor(() => fake.last.userMessages.length === 2);
    expect(fake.mcpUpdates).toHaveLength(2);
    expect(JSON.stringify(fake.mcpUpdates[1])).toContain('Bearer qrt1.two');
  });

  it('can be stopped: the turn ends at once, its words never reach Claude, and the next message goes on', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r1', token: 'qrt1.one' });
    const relay = hold(fake);
    await send({ op: 'say', id: 's1', text: 'stopped' });
    expect(await answered(send({ op: 'interrupt', id: 'i' }))).toBe(true);
    expect(conn.lines.slice(-2)).toMatchObject([{ type: 'turn.completed', status: 'interrupted' }, { type: 'interrupted', wasRunning: true }]);
    await send({ op: 'say', id: 's2', text: 'next' });
    relay.release();
    await waitFor(() => fake.last.userMessages.length === 1);
    expect(fake.last.userMessages[0].message.content).toBe('next');
  });

  // invariant — a stop sends on what waited, also when Claude had not been given the turn yet.
  it('can be stopped while words wait: they open the next turn, in the order they were sent', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r1', token: 'qrt1.one' });
    const relay = hold(fake);
    await send({ op: 'say', id: 's1', text: 'stopped' });
    await send({ op: 'say', id: 's2', text: 'by month' });
    await send({ op: 'say', id: 's3', text: 'and by region' });
    const before = conn.lines.length;
    await send({ op: 'interrupt', id: 'i' });
    expect(conn.lines.slice(before)).toMatchObject([
      { type: 'turn.completed', status: 'interrupted' },
      { type: 'untaken', texts: [] },
      { type: 'turn.started' },
      { type: 'item.completed', item: { type: 'userMessage', text: 'by month' } },
      { type: 'item.completed', item: { type: 'userMessage', text: 'and by region', joined: true } },
      { type: 'interrupted' },
    ]);
    relay.release();
    await waitFor(() => fake.last.userMessages.length === 1);
    expect(fake.last.userMessages.map((m) => m.message.content)).toEqual(['by month\n\nand by region']);
  });

  it('that cannot be reached fails the turn in its own words, and the next message opens the session again', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'refreshTurnCredentials', id: 'r1', token: 'qrt1.one' });
    const relay = hold(fake);
    await send({ op: 'say', id: 's1', text: 'a' });
    relay.refuse('the relay is away');
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    expect(conn.lines[conn.lines.length - 1]).toMatchObject({ status: 'failed', error: 'the relay is away' });
    await send({ op: 'say', id: 's2', text: 'b' });
    await waitFor(() => fake.last.userMessages.length === 1);
    expect(fake.opened).toHaveLength(2);
    expect(fake.mcpUpdates).toHaveLength(2);
  });
});

describe('when Claude goes away', () => {
  it('fails the turn it was running and resumes the record on the next message', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    fake.failWith = 'the CLI exited';
    await fake.push({ type: 'stream_event', event: { type: 'ping' }, parent_tool_use_id: null });
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    expect(conn.lines.find((l) => l.type === 'turn.completed')).toMatchObject({ status: 'failed', error: 'the CLI exited' });
    await send({ op: 'say', id: 's2', text: 'b' });
    expect(fake.opened[1].options).toMatchObject({ resume: SESSION_ID });
  });

  it('begins the record again on the next message when Claude left before it had written one', async () => {
    const { fake, send, open, conn } = setup(undefined, undefined, () => false);
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    fake.failWith = 'the CLI exited';
    await fake.push({ type: 'stream_event', event: { type: 'ping' }, parent_tool_use_id: null });
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    await send({ op: 'say', id: 's2', text: 'b' });
    expect(fake.opened[1].options).toMatchObject({ sessionId: SESSION_ID });
    expect(fake.opened[1].options).not.toHaveProperty('resume');
  });

  // incident — 2026-12-25: three turns in a row died when the kernel killed the CLI at the container's memory ceiling, and nothing said so.
  it.each([
    ['the kernel killed the CLI at the memory ceiling', 'Claude Code process terminated by signal SIGKILL', 1, 'out_of_memory'],
    ['something else killed the CLI', 'Claude Code process terminated by signal SIGKILL', 0, undefined],
    ['only a command was killed at the ceiling', 'the CLI exited', 1, undefined],
  ])('says whether memory ended the turn: %s', async (_, failWith, killedInTurn, reason) => {
    let kills = 3;
    const { fake, send, open, conn, logs } = setup(() => kills);
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    kills += killedInTurn;
    fake.failWith = failWith;
    await fake.push({ type: 'stream_event', event: { type: 'ping' }, parent_tool_use_id: null });
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    const ended = conn.lines.find((l) => l.type === 'turn.completed');
    expect(ended).toMatchObject({ status: 'failed', error: failWith });
    expect(ended?.reason).toBe(reason);
    expect(logs.some((l) => l.includes('out of memory'))).toBe(reason != null);
  });

  it('says how much Claude keeps running after a turn, also to an agent that attaches later, and opens no turn for it', async () => {
    const { fake, send, open, session, conn } = setup();
    const tasks = (...list: object[]) => fake.push({ type: 'system', subtype: 'background_tasks_changed', tasks: list });
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    await tasks({ task_id: 'b1', task_type: 'local_bash' }, { task_id: 'w1', task_type: 'watcher', ambient: true });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    expect(conn.lines.filter((l) => l.type === 'background')).toEqual([{ type: 'background', tasks: 1 }]);

    const next = new TestConn();
    await session.handle(next, JSON.stringify({ op: 'open', id: 'o2', conversationId: 'conv-1', relay: { url: 'http://127.0.0.1:8020/mcp-relay' } }));
    expect(next.lines.find((l) => l.type === 'opened')).toMatchObject({ state: 'idle', backgroundTasks: 1 });
    await tasks();
    await waitFor(() => next.lines.some((l) => l.type === 'background'));
    expect(next.lines.filter((l) => l.type !== 'opened')).toEqual([{ type: 'background', tasks: 0 }]);
  });

  it('says what each task it keeps running is and has done, and ends only the one that is asked for', async () => {
    const { fake, send, open, conn } = setup();
    const system = (m: object) => fake.push({ type: 'system', ...m });
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    await system({ subtype: 'task_started', task_id: 'a1', task_type: 'local_agent', description: 'survey', subagent_type: 'Explore', prompt: 'look' });
    await system({ subtype: 'task_started', task_id: 'f1', task_type: 'local_bash', description: 'waited for', is_backgrounded: false });
    await system({ subtype: 'background_tasks_changed', tasks: [
      { task_id: 'a1', task_type: 'local_agent', description: 'survey' }, { task_id: 'b1', task_type: 'local_bash', description: 'build' },
      { task_id: 'w1', task_type: 'watcher', description: 'watch', ambient: true }] });
    await system({ subtype: 'task_progress', task_id: 'a1', description: 'Reading a file', usage: { total_tokens: 900, tool_uses: 3, duration_ms: 5 }, last_tool_name: 'Read' });
    await fake.push(result);
    const list = async (id: string) => {
      await send({ op: 'tasks', id });
      return conn.lines.find((l) => l.type === 'tasks' && l.id === id)!.tasks;
    };
    expect(await list('l1')).toEqual([
      { id: 'a1', startedAt: expect.any(Number), kind: 'local_agent', title: 'survey', agent: 'Explore', prompt: 'look', tokens: 900, toolCalls: 3, lastTool: 'Read' },
      { id: 'b1', startedAt: expect.any(Number), kind: 'local_bash', title: 'build' },
    ]);
    fake.stop = async (id) => {
      void system({ subtype: 'task_notification', task_id: id, status: 'stopped' });
    };
    // A call the turn waits for and a watcher are not background work: the turn's own stop is for the first.
    for (const taskId of ['f1', 'w1', 'b1']) await send({ op: 'stopTask', id: `stop-${taskId}`, taskId });
    await waitFor(() => conn.lines.some((l) => l.id === 'stop-b1'));
    expect(conn.lines.filter((l) => l.type === 'taskStopped').map((l) => [l.id, l.stopped])).toEqual([
      ['stop-f1', false], ['stop-w1', false], ['stop-b1', true]]);
    expect(fake.stops).toEqual(['b1']);
    expect((await list('l2') as any[]).map((t) => t.id)).toEqual(['a1']);
  });

  it('puts a new model on the live session at the next turn, background work running, and an empty one back to the default', async () => {
    const { fake, send, open, conn } = setup();
    const turn = async (n: number, model?: string) => {
      await send({ op: 'refreshTurnCredentials', id: `r${n}`, token: `qrt1.t${n}`, ...(model != null ? { model } : {}) });
      await send({ op: 'say', id: `s${n}`, text: `turn ${n}` });
      await waitFor(() => fake.last?.userMessages.length === n);
      await fake.push(result);
      await waitFor(() => conn.lines.filter((l) => l.type === 'turn.completed').length === n);
    };
    await open();
    await turn(1);
    await fake.push({ type: 'system', subtype: 'background_tasks_changed', tasks: [{ task_id: 'b1', task_type: 'local_bash' }] });
    await turn(2, 'claude-opus-5-6');
    await turn(3);
    await turn(4, '');
    expect(fake.models).toEqual(['claude-opus-5-6', 'claude-opus-5-6', 'default']);
    expect(fake.opened).toHaveLength(1);
    expect(fake.closed).toBe(0);
  });

  it('starts a turn of its own when Claude speaks with no turn running', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    conn.lines.length = 0;
    await fake.push({ type: 'assistant', message: { id: 'bg', content: [{ type: 'text', text: 'background done' }] }, parent_tool_use_id: null });
    await fake.push(result);
    await waitFor(() => conn.lines.filter((l) => l.type === 'turn.completed').length === 1);
    expect(conn.lines.map((l) => l.type)).toEqual(['turn.started', 'item.started', 'item.completed', 'turn.completed']);
    expect(conn.lines[0]).toMatchObject({ turnId: 't2' });
  });
});

// invariant — a conversation that comes back from another orchestrator goes on in a new record: the session a resting sidecar still
// holds is ended, and nothing of it reaches the new one. An open that does not ask for a new record finds the session where it was.
//
// Rule: AGH-A8, AGH-I39
describe('a conversation that comes back to a sidecar that still holds its old session', () => {
  async function rested(ids: string[]) {
    const fake = new FakeClaude();
    const session = createSession({ query: fake.query, env: {}, cwd: '/work/space', newSessionId: () => ids.shift()!, now: steppingClock() });
    const attach = () => {
      const conn = new TestConn();
      const send = (o: object) => session.handle(conn, JSON.stringify({ id: 'r', ...o }));
      const open = (extra: object = {}) => send({ op: 'open', conversationId: 'conv-1', relay: { url: 'http://x' }, numbered: true, ...extra });
      return { conn, send, open };
    };
    const first = attach();
    await first.open();
    await first.send({ op: 'refreshTurnCredentials', token: 'qrt1.old' });
    await first.send({ op: 'say', text: 'one' });
    await waitFor(() => fake.last?.userMessages.length === 1);
    return { fake, session, attach, first };
  }

  it.each(['resting', 'still running a turn'])('begins a new record, the old session %s', async (was) => {
    const { fake, session, attach, first } = await rested(['old', 'new']);
    if (was === 'resting') {
      await fake.push(result);
      await waitFor(() => first.conn.lines.some((l) => l.type === 'turn.completed'));
    }
    session.detach(first.conn);

    const back = attach();
    await back.open({ newRecord: true });
    // The old session's unconfirmed events would be taken for an answer of the new one.
    expect(back.conn.lines).toEqual([expect.objectContaining({ type: 'opened', orchestratorSessionId: 'new', attached: false, state: 'idle' })]);
    expect(fake.closed).toBe(1);
    await back.send({ op: 'refreshTurnCredentials', token: 'qrt1.new' });
    await back.send({ op: 'say', text: 'the conversation so far, three' });
    await waitFor(() => fake.opened.length === 2 && fake.last.userMessages.length === 1);
    expect(fake.last.options).toMatchObject({ sessionId: 'new' });
    expect(fake.last.options).not.toHaveProperty('resume');
    expect(JSON.stringify(fake.mcpUpdates.at(-1))).toContain('Bearer qrt1.new');
    await fake.push(result);
    await waitFor(() => back.conn.lines.some((l) => l.type === 'turn.completed'));
  });

  it('keeps the session for an open that names no record and does not ask for a new one', async () => {
    const { fake, session, attach, first } = await rested(['old', 'new']);
    session.detach(first.conn);
    const next = attach();
    await next.open();
    expect(next.conn.lines[0]).toMatchObject({ orchestratorSessionId: 'old', attached: true, state: 'running' });
    expect(fake.closed).toBe(0);
  });
});

describe('the session when nobody is attached', () => {
  it('keeps no more than the bound and hands the newest to the next connection', async () => {
    const { fake, send, open, session, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    session.detach(conn);
    const { KEPT_MAX_EVENTS } = await import('../src/kept.js');
    await fake.push({ type: 'stream_event', event: { type: 'message_start', message: { id: 'm' } }, parent_tool_use_id: null });
    for (let i = 0; i < KEPT_MAX_EVENTS + 5; i++) {
      await fake.push({ type: 'stream_event', event: { type: 'content_block_delta', index: 0, delta: { type: 'text_delta', text: String(i) } }, parent_tool_use_id: null });
    }
    const next = new TestConn();
    await session.handle(next, JSON.stringify({ op: 'open', id: 'o2', conversationId: 'conv-1', orchestratorSessionId: SESSION_ID, relay: { url: 'http://x' } }));
    expect(next.lines[0]).toMatchObject({ type: 'opened', attached: true, state: 'running' });
    expect(next.lines.length - 1).toBeLessThanOrEqual(KEPT_MAX_EVENTS);
    expect(next.lines.at(-1)).toMatchObject({ type: 'item.delta', text: String(KEPT_MAX_EVENTS + 4) });
  });
});

async function waitFor(cond: () => boolean): Promise<void> {
  const deadline = Date.now() + 3000;
  while (!cond()) {
    if (Date.now() > deadline) throw new Error('did not happen');
    await new Promise((r) => setTimeout(r, 5));
  }
}

// invariant — one question is answered once: a second answer, from the other place its card stands, is refused after the turn
// ended too, and so is an answer to a question the person's stop withdrew, while the first answer to a question
// this process never held (it restarted) still reaches the session as a message, and a second one does not.
// Rule: SBS-C7 · AGH-C5
describe('an answer that comes twice', () => {
  it('is refused once the turn has ended, and an unknown one becomes a message', async () => {
    const { fake, send, open, conn } = setup();
    const said = () => fake.last.userMessages.length;
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    void fake.push({ ask: { toolUseID: 'q1', input: { questions: [{ question: 'Which month?', header: 'Month', options: [] }] } } });
    await waitFor(() => conn.lines.some((l) => l.type === 'item.started'));
    await send({ op: 'answer', id: 'a1', questionId: 'q1', text: 'March' });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));
    const before = said();

    await send({ op: 'answer', id: 'a2', questionId: 'q1', text: 'April' });
    expect(conn.lines.find((l) => l.id === 'a2')).toMatchObject({ type: 'error', code: 'unknown_question' });
    expect(said()).toBe(before);

    await send({ op: 'answer', id: 'a3', questionId: 'q0', text: 'May' });
    expect(conn.lines.find((l) => l.id === 'a3')).toMatchObject({ type: 'said', mode: 'started' });
    await waitFor(() => said() === before + 1);
    await fake.push(result);
    await waitFor(() => conn.lines.filter((l) => l.type === 'turn.completed').length === 2);

    await send({ op: 'answer', id: 'a4', questionId: 'q0', text: 'June' });
    expect(conn.lines.find((l) => l.id === 'a4')).toMatchObject({ type: 'error', code: 'unknown_question' });
    expect(said()).toBe(before + 1);
  });

  it('is refused when the person stopped the turn that asked', async () => {
    const { fake, send, open, conn } = setup();
    await open();
    await send({ op: 'say', id: 's1', text: 'a' });
    void fake.push({ ask: { toolUseID: 'q1', input: { questions: [{ question: 'Which month?', header: 'Month', options: [] }] } } });
    await waitFor(() => conn.lines.some((l) => l.type === 'item.started'));
    await send({ op: 'interrupt', id: 'i1' });
    await fake.push(result);
    await waitFor(() => conn.lines.some((l) => l.type === 'turn.completed'));

    await send({ op: 'answer', id: 'a1', questionId: 'q1', text: 'March' });
    expect(conn.lines.find((l) => l.id === 'a1')).toMatchObject({ type: 'error', code: 'unknown_question' });
    expect(fake.last.userMessages).toHaveLength(1);
  });
});

// invariant — words said while a question waits are never its answer: the call ends unanswered with the card open, and only once
// Claude holds the words, so the model does not go on before it reads them. A Claude that never tells holds the turn no longer
// than the wait.
// Rule: AGH-I26
describe('words said while a question waits', () => {
  const asks = { ask: { toolUseID: 'q1', input: { questions: [{ question: 'Which month?', header: 'Month', options: [] }] } } };

  async function saidWhileAsking() {
    const s = setup();
    await s.open();
    await s.send({ op: 'say', id: 's1', text: 'a' });
    void s.fake.push(asks);
    await waitFor(() => s.conn.lines.some((l) => l.type === 'item.started'));
    await s.send({ op: 'say', id: 's2', text: 'something else' });
    return s;
  }

  it('leave the card open and end the call once Claude holds them', async () => {
    const { fake, conn } = await saidWhileAsking();
    const card = conn.lines.map((l) => (l.type === 'item.completed' ? (l.item as Record<string, unknown>) : null)).find((i) => i?.id === 'q1');
    expect(card).toMatchObject({ type: 'question', async: true });
    expect(card).not.toHaveProperty('answer');
    expect(fake.permissions).toEqual([]);

    await fake.push({ type: 'command_lifecycle', command_uuid: 'added-1', state: 'queued' });
    await waitFor(() => fake.permissions.length === 1);
    expect(fake.permissions[0]).toEqual({ behavior: 'deny', message: NOT_YET });
  });

  it('end the call all the same when Claude never tells', async () => {
    const { fake } = await saidWhileAsking();
    await waitFor(() => fake.permissions.length === 1);
    expect(fake.permissions[0].behavior).toBe('deny');
  });

  it('do not keep a stop waiting', async () => {
    const { fake, send, conn } = await saidWhileAsking();
    await send({ op: 'interrupt', id: 'i1' });
    expect(fake.interrupts).toBe(1);
    expect(conn.lines.find((l) => l.id === 'i1')).toMatchObject({ type: 'interrupted', wasRunning: true });
  });
});

describe('yield', () => {
  const call = (id: string, name: string) => ({
    type: 'assistant', parent_tool_use_id: null, message: { id: `m-${id}`, role: 'assistant', content: [{ type: 'tool_use', id, name, input: {} }] },
  });
  async function running(...calls: [string, string][]) {
    const s = setup();
    await s.open();
    await s.send({ op: 'say', id: 's1', text: 'first' });
    for (const [id, name] of calls) await s.fake.push(call(id, name));
    const ask = async () => {
      await s.send({ op: 'yield', id: 'y' });
      await expect.poll(() => s.conn.lines.find((l) => l.id === 'y'), { timeout: 5_000 }).toBeDefined();
      return s.conn.lines.find((l) => l.id === 'y')!.yielded;
    };
    return { ...s, ask };
  }
  const queued = { type: 'command_lifecycle', command_uuid: 'added-1', state: 'queued' };

  it('moves every call the turn waits for, once the words are in the queue', async () => {
    const { fake, send, ask } = await running(['b1', 'Bash'], ['a1', 'Agent']);
    await send({ op: 'say', id: 's2', text: 'now' });
    await fake.push(queued);
    expect(await ask()).toBe(true);
    expect(fake.moves).toEqual(['b1', 'a1']);
    expect(fake.interrupts).toBe(0);
  });

  it.each([
    ['nothing runs but the answer being written', [], true],
    ['a call that cannot be moved runs beside one that can', [['b1', 'Bash'], ['t1', 'mcp__relay__ExecuteSql']], true],
    ['no words wait', [['b1', 'Bash']], false],
  ] as [string, [string, string][], boolean][])('moves nothing when %s', async (_, calls, waiting) => {
    const { fake, send, ask } = await running(...calls);
    if (waiting) {
      await send({ op: 'say', id: 's2', text: 'now' });
      await fake.push(queued);
    }
    expect(await ask()).toBe(false);
    expect(fake.moves).toEqual([]);
  });

  // incident — CI, 2026-12-29: the call ended by itself before the words were queued, and the answer went on without them.
  it('says so when the call ended by itself and Claude went on without the words', async () => {
    const { fake, send, ask } = await running(['b1', 'Bash']);
    await send({ op: 'say', id: 's2', text: 'now' });
    fake.move = () => false;
    const asked = ask();
    await fake.push({ type: 'user', parent_tool_use_id: null, message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'b1', content: 'x' }] } });
    await fake.push(queued);
    expect(await asked).toBe(false);
  });

  it('says so when Claude does not move one', async () => {
    const { fake, send, ask } = await running(['b1', 'Bash']);
    fake.move = () => false;
    await send({ op: 'say', id: 's2', text: 'now' });
    await fake.push(queued);
    expect(await ask()).toBe(false);
  });
});
