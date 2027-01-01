import { readdirSync, readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { describe, expect, test, vi } from 'vitest';
vi.mock('../auth/token', () => ({ authFetch: (url: string, init?: RequestInit) => globalThis.fetch(url, init) }));
import { chooseModel, chooseOrchestrator, createSession, offersOf } from './api';
import { applyEvent, childrenOfTask, emptySession, foldedIntoTasks, isRetracted, type SessionState } from './reducer';
import { parseSse } from './sse';
import type { SessionSummary, Entry, StreamEvent, TaskEntry, ToolCallEntry } from './types';
import { readingOf } from './data/answer-reading';
import { isSuccessItem, lastSuccessItem } from './data/result-page';
import { turnsOf } from './workspace/chat-result';
import { screenFile, shapedSql, shapedSqlRequest } from './workspace/data-api';
import { linkOf } from './workspace/db-export';
import { toQueryResult } from './workspace/db-sql-pane';
import type { SqlPage } from './workspace/data-api';

// 계약 예제(contracts/fixtures)를 agent 테스트와 같은 파일로 읽는다 — 저장소에서는 ../../contracts, 이미지의 js-test 스테이지에서는 /contracts.
const FIXTURES = resolve(process.cwd(), '../../contracts/fixtures');
const PHASES = ['idle', 'running', 'background', 'asking'];

interface Fixture {
  file: string;
  forwardCompat: boolean;
  area: string;
  name: string;
  json: any;
}

function load(dir: string): Fixture[] {
  return readdirSync(resolve(FIXTURES, dir)).filter((f) => f.endsWith('.json')).sort().map((file) => {
    const forwardCompat = file.startsWith('forward-compat-');
    const [area, name] = (forwardCompat ? file.slice('forward-compat-'.length) : file).split('.');
    return { file, forwardCompat, area, name, json: JSON.parse(readFileSync(resolve(FIXTURES, dir, file), 'utf8')) };
  });
}

const valid = load('valid');
const events = valid.filter((f) => f.area === 'web-agent' && (f.name === 'event' || f.name.startsWith('event-')));
const entries = valid.filter((f) => f.area === 'web-agent' && (f.name === 'entry' || (f.name.startsWith('entry-') && f.name !== 'entry-page')));

const fold = (state: SessionState, event: StreamEvent) => applyEvent(state, event, 0);
const withEntry = (entry: Entry, workflowId = 't1'): SessionState =>
  ({ ...emptySession, entries: [{ key: entry.id as string, workflowId, entry }] });

describe('the fixtures the agent also reads', () => {
  test('the scan finds the examples (a wrong path would make every test below vacuous)', () => {
    expect(events.length).toBeGreaterThan(15);
    expect(entries.length).toBeGreaterThan(15);
    expect(events.some((f) => f.forwardCompat)).toBe(true);
    expect(entries.some((f) => f.forwardCompat)).toBe(true);
  });

  test.each(events.map((f) => [f.file, f] as const))('event %s survives the SSE cut and makes the state it means', (_file, f) => {
    const event = f.json as StreamEvent;
    const { events: parsed, rest } = parseSse(`id: ${event.seq}\ndata: ${JSON.stringify(event)}\n\n`);
    expect(parsed).toEqual([event]);
    expect(rest).toBe('');

    switch (event.type) {
      case 'workflow.started':
        expect(fold(emptySession, event).workflowId).toBe(event.workflowId);
        break;
      case 'workflow.completed': {
        const ended = fold({ ...emptySession, workflowId: event.workflowId ?? null }, event);
        expect(ended.workflowId).toBeNull();
        expect([...ended.quietWorkflows]).toEqual(event.quiet ? [event.workflowId] : []);
        break;
      }
      case 'message.started':
      case 'message.completed':
      case 'node.started':
      case 'node.completed': {
        const s = fold(emptySession, event);
        expect(s.entries).toHaveLength(1);
        expect(s.entries[0].entry).toEqual(event.message ?? event.node);
        expect(s.entries[0].workflowId).toBe(event.workflowId);
        break;
      }
      case 'message.delta': {
        const s = fold(withEntry({ type: 'agentMessage', id: event.messageId as string, text: '>' }), event);
        expect((s.entries[0].entry as { text: string }).text).toBe(`>${event.text}`);
        break;
      }
      case 'session.updated': {
        const s = fold({ ...emptySession, title: 'before' }, event);
        expect(s.phase).toBe(event.state);
        expect(s.title).toBe(event.title ?? 'before');
        break;
      }
      case 'usage':
        expect(fold(emptySession, event).context).toEqual(event.context);
        break;
      case 'tool.progress': {
        const tool: Entry = { type: 'toolCall', id: event.nodeId as string, name: 'x', state: 'run' };
        const s = fold({ ...withEntry(tool), workflowId: event.workflowId ?? null }, event);
        expect(s.signals[event.nodeId as string]).toEqual({ elapsedMs: event.elapsedMs, receivedAt: 0 });
        // The data agent's steps ride the signal; a signal without them leaves none.
        expect(s.steps[event.nodeId as string]).toEqual(event.steps);
        break;
      }
      case 'words.waiting':
        expect(fold(emptySession, event)).toEqual({ ...emptySession, waiting: event.texts, waitingFiles: (event.texts ?? []).map((_, i) => event.attachments?.[i] ?? []), spoken: event.spoken ?? [], withdrawable: event.withdrawable ?? false });
        break;
      case 'messages.retracted': {
        const question: Entry = { type: 'userMessage', id: event.entryId as string, text: 'q' };
        const s = fold(withEntry(question, event.workflowIds?.[0]), event);
        expect(s.entries.map(isRetracted)).toEqual([true]);
        expect(s.retractedWorkflows).toEqual(event.workflowIds);
        break;
      }
      case 'history.earlier':
        expect(fold(emptySession, event)).toEqual({ ...emptySession, lastSeq: event.seq, earlier: event.seq });
        break;
      case 'ping':
        expect(fold(emptySession, event)).toEqual({ ...emptySession, lastSeq: event.seq });
        break;
      default:
        // a type this screen does not know: only the replay point moves
        expect(fold(emptySession, event)).toEqual({ ...emptySession, lastSeq: event.seq });
        expect(f.forwardCompat).toBe(true);
    }
  });

  test.each(entries.map((f) => [f.file, f] as const))('entry %s is kept as it came, an unknown type included', (_file, f) => {
    const entry = f.json as Entry;
    const s = fold(emptySession, { seq: 1, type: 'node.completed', workflowId: 't1', node: entry });
    expect(s.entries).toHaveLength(1);
    expect(s.entries[0].entry).toEqual(entry);
    expect(s.entries[0].key).toBe(entry.id ?? 'unknown-0');
  });

  test('every entry of an entry page goes through the reducer', () => {
    for (const f of valid.filter((v) => v.name === 'entry-page')) {
      const page = f.json as { entries: Entry[] };
      const s = page.entries.reduce(
        (state, entry, i) => fold(state, { seq: i + 1, type: 'node.completed', workflowId: 't1', node: entry }),
        emptySession,
      );
      expect(s.entries.map((e) => e.entry)).toEqual(page.entries);
    }
  });

  test('a session summary is what the list reads', () => {
    const summaries = valid.filter((f) => f.name === 'session-summary' || f.name === 'session')
      .map((f) => f.json as SessionSummary)
      .concat(valid.filter((f) => f.name === 'session-list').flatMap((f) => f.json.items as SessionSummary[]));
    expect(summaries.length).toBeGreaterThan(3);
    for (const s of summaries) {
      expect(typeof s.id).toBe('string');
      expect(PHASES).toContain(s.state);
      expect(typeof s.updatedAt).toBe('number');
    }
  });
});

describe('the data tables a tool call carries', () => {
  const tables = valid.filter((f) => f.area === 'web-agent' && f.name === 'entry-tool-call')
    .flatMap((f) => (f.json as ToolCallEntry).tables ?? []);

  test('the example has a failed item and a successful one (a renamed example would make the checks below vacuous)', () => {
    expect(tables.some((h) => h.error !== undefined)).toBe(true);
    expect(tables.some(isSuccessItem)).toBe(true);
  });

  test('a failed item carries its error and no columns; a successful one names its columns, a label and a type riding along', () => {
    for (const head of tables) {
      if (head.error !== undefined) {
        expect(typeof head.error).toBe('string');
        expect(head.columns).toEqual([]);
        expect(isSuccessItem(head)).toBe(false);
      } else {
        expect(head.columns.length).toBeGreaterThan(0);
        for (const c of head.columns) {
          expect(typeof c.name).toBe('string');
          expect(['undefined', 'string']).toContain(typeof c.label);
          expect(['undefined', 'string']).toContain(typeof c.type);
        }
      }
    }
  });

  test('the answer line reads the breakdown as the chat screen did, and an applied Access Rule names its table and kind', () => {
    for (const head of tables) {
      if (head.queryBreakdown !== undefined) expect(readingOf(head.queryBreakdown)?.chips.length).toBeGreaterThan(0);
      for (const rule of head.accessRules ?? []) {
        expect(typeof rule.table).toBe('string');
        expect(typeof rule.type).toBe('string');
      }
    }
    expect(lastSuccessItem(tables)).not.toBeNull();
  });
});

describe('the workspace reads quvi as the viewer', () => {
  const one = (name: string, kind: string) => valid.find((f) => f.area === 'web-agent' && f.name === name && f.file.includes(`.${kind}.`))!.json;

  test('a SQL page names its columns, carries rows in column order, and a cursor only while rows remain', () => {
    const first = toQueryResult(one('sql-page', 'first') as SqlPage);
    expect(first.columns.map((c) => c.name)).toEqual(['region', 'sales']);
    expect(first.rows.every((r) => r.length === first.columns.length)).toBe(true);
    expect(first.hasMore).toBe(true);
    expect(first.resolvedNames?.length).toBeGreaterThan(0);
    expect(toQueryResult(one('sql-page', 'last') as SqlPage).hasMore).toBe(false);
  });

  test('a run request carries exactly one of sql, cursor and table', () => {
    for (const kind of ['sql', 'cursor', 'table']) {
      const req = one('sql-run-request', kind) as Record<string, unknown>;
      expect(['sql', 'cursor', 'table'].filter((k) => typeof req[k] === 'string')).toEqual([kind]);
    }
  });

  test('a lookup is quvi\'s answer as written — the table list names tables, the schema their columns', () => {
    const tables = (one('data-lookup', 'list-tables') as { result: { tables: { name: string }[] } }).result.tables;
    expect(tables.every((t) => typeof t.name === 'string' && t.name !== '')).toBe(true);
    const schema = (one('data-lookup', 'table-schema') as { result: { tables: { columns: { name: string }[] }[] } }).result;
    expect(schema.tables.every((t) => t.columns.length > 0)).toBe(true);
  });

  test('the SQL the Orchestrator ran itself rides on its ExecuteSql call and becomes the turn\'s direct statement', () => {
    const call = one('entry-tool-call', 'execute-sql') as ToolCallEntry & { sql: string };
    const turn = turnsOf([{ key: call.id, workflowId: 't1', entry: call }], 't1').get('t1')!;
    expect(turn.directSqls).toEqual([call.sql]);
  });

  test('a successful answer item carries its file links; a failed one has none', () => {
    const heads = (one('entry-tool-call', 'tables') as ToolCallEntry).tables ?? [];
    const ok = heads.filter((h) => !h.error && (h as { downloads?: unknown }).downloads);
    expect(ok.length).toBeGreaterThan(0);
    expect(linkOf((ok[0] as { downloads?: Record<string, string> }).downloads ?? null, 'csv')).toMatch(/^https?:/);
    expect(heads.filter((h) => h.error).every((h) => !(h as { downloads?: unknown }).downloads)).toBe(true);
  });

  test('a refusal names its code and passes quvi\'s words in message', () => {
    const refused = valid.find((f) => f.area === 'common' && f.file.includes('data-refused'))!.json as { code: string; message: string };
    expect(refused.code).toBe('data.refused');
    expect(refused.message.length).toBeGreaterThan(0);
  });
});

describe('the recorded stream', () => {
  const lines = readFileSync(resolve(FIXTURES, 'stream/basic-workflow.ndjson'), 'utf8').split('\n').filter((l) => l !== '');
  const recorded = lines.map((l) => JSON.parse(l) as StreamEvent);

  test('read through the SSE parser in awkward chunks, it gives the same events', () => {
    const wire = recorded.map((e) => `id: ${e.seq}\ndata: ${JSON.stringify(e)}\n\n`).join('');
    const out: StreamEvent[] = [];
    let rest = '';
    for (let i = 0; i < wire.length; i += 37) {
      const cut = parseSse(rest + wire.slice(i, i + 37));
      out.push(...cut.events);
      rest = cut.rest;
    }
    expect(rest).toBe('');
    expect(out).toEqual(recorded);
  });

  test('folded whole, it ends idle with every workflow closed and the entries of all four scenarios', () => {
    const s = recorded.reduce(fold, emptySession);
    expect(s.lastSeq).toBe(recorded.length);
    expect(s.phase).toBe('idle');
    expect(s.workflowId).toBeNull();
    expect(s.signals).toEqual({});
    expect(s.context).toEqual({ used: 1200, window: 200000 });

    const byId = Object.fromEntries(s.entries.map((e) => [e.entry.id, e.entry as Record<string, unknown>]));
    expect(byId.q1.state).toBe('answered');
    // 질문 카드의 질문과 카드로 받은 답이 끝난 질문에 그대로 남는다.
    expect(byId.q1.questions).toEqual([{ header: 'Universe', question: 'Which universe?',
      options: [{ label: 'Sales', description: 'orders and invoices' }, { label: 'Ops' }] }]);
    expect(byId.q1.answer).toBe('Sales');
    expect(byId.u3.joined).toBe(true);
    expect([byId.k1.state, byId.k2.state]).toEqual(['approved', 'rejected']);
    expect(byId.tk1.state).toBe('stopped');
    expect(byId.tc1.state).toBe('ok');
    expect(byId.tc2).toMatchObject({ state: 'fail', stopReason: 'person' });
    expect(byId.a1.text).toBe('Three tables.');
  });

  test('replaying the whole stream a second time changes nothing', () => {
    const once = recorded.reduce(fold, emptySession);
    expect(recorded.reduce(fold, once)).toBe(once);
  });
});

describe('the recorded stream of a session with two people', () => {
  const lines = readFileSync(resolve(FIXTURES, 'stream/two-people.ndjson'), 'utf8').split('\n').filter((l) => l !== '');
  const recorded = lines.map((l) => JSON.parse(l) as StreamEvent);

  test('a message that called no agent has no workflow, and every entry names who wrote it', () => {
    const s = recorded.reduce(fold, emptySession);
    expect(s.lastSeq).toBe(recorded.length);
    expect(s.phase).toBe('idle');
    expect(s.workflowId).toBeNull();

    const byId = Object.fromEntries(s.entries.map((e) => [e.entry.id, e]));
    expect(byId.u1.workflowId).toBe('');
    expect(byId.u2.workflowId).toBe('');
    expect(byId.u3.workflowId).toBe('t1');
    for (const e of s.entries) {
      const author = (e.entry as { author?: { kind: string; id: string } }).author;
      expect(author, e.key).toBeDefined();
    }
    expect((byId.u1.entry as { author: { name: string } }).author.name).toBe('Ada');
    expect((byId.u3.entry as { author: { name: string } }).author.name).toBe('Bo');
    expect((byId.a1.entry as { author: { kind: string } }).author.kind).toBe('agent');
  });

  test('the members the participants fixture carries are the authors of the stream', () => {
    const detail = valid.find((f) => f.file === 'web-agent.session.participants.json')!.json as {
      members: { id: string; kind: string }[];
    };
    const authors = new Set(
      recorded.flatMap((e) => (e.message ?? e.node ? [((e.message ?? e.node) as { author?: { id: string } }).author?.id] : [])).filter((id) => id !== undefined),
    );
    const ids = detail.members.map((m) => m.id);
    for (const id of authors) expect(ids).toContain(id);
    expect(detail.members.filter((m) => m.kind === 'person')).toHaveLength(2);
  });
});

describe('the recorded streams of one session as its two people read it', () => {
  const read = (file: string) =>
    readFileSync(resolve(FIXTURES, 'stream', file), 'utf8').split('\n').filter((l) => l !== '').map((l) => JSON.parse(l) as StreamEvent);
  const ada = read('requester-scope.ada.ndjson');
  const bo = read('requester-scope.bo.ndjson');

  test('the person who started the workflow reads all of it and the agent messages are marked for them alone until the share', () => {
    const before = ada.slice(0, 10).reduce(fold, emptySession);
    const byId = Object.fromEntries(before.entries.map((e) => [e.entry.id, e.entry as Record<string, unknown>]));
    expect(byId.tc1).toMatchObject({ state: 'ok', visibility: 'requester' });
    expect(byId.a1).toMatchObject({ visibility: 'requester' });

    const after = ada.reduce(fold, emptySession);
    const shared = after.entries.find((e) => e.entry.id === 'a1')!.entry as Record<string, unknown>;
    expect(shared.visibility).toBeUndefined();
    expect((after.entries.find((e) => e.entry.id === 'tc1')!.entry as Record<string, unknown>).visibility).toBe('requester');
    expect(after.lastSeq).toBe(ada.length);
  });

  test('the other person has no workflow, no tool call and no hole in the numbers, and the share is one more event', () => {
    bo.forEach((e, i) => expect(e.seq).toBe(i + 1));
    const s = bo.reduce(fold, emptySession);
    expect(s.lastSeq).toBe(bo.length);
    expect(s.workflowId).toBeNull();
    expect(s.entries.map((e) => e.entry.id)).toEqual(['u1', 'u2', 'a1']);
    expect(s.entries.every((e) => (e.entry as { visibility?: string }).visibility === undefined)).toBe(true);
    expect(bo.some((e) => e.type === 'workflow.started' || e.node?.type === 'toolCall')).toBe(false);
  });

  test('replayed from a number the other person had before the share, the share still arrives', () => {
    const seenBeforeShare = bo.slice(0, 5).reduce(fold, emptySession);
    const s = bo.slice(5).reduce(fold, seenBeforeShare);
    expect(s.entries.map((e) => e.entry.id)).toEqual(['u1', 'u2', 'a1']);
  });
});

describe('the recorded stream of a workflow with subagents', () => {
  const lines = readFileSync(resolve(FIXTURES, 'stream/subagent-workflow.ndjson'), 'utf8').split('\n').filter((l) => l !== '');
  const recorded = lines.map((l) => JSON.parse(l) as StreamEvent);

  test('a task is one row that is updated in place, and ends in the state the stream gave it', () => {
    const s = recorded.reduce(fold, emptySession);
    const tasks = s.entries.filter((e) => e.entry.type === 'task');
    expect(tasks.map((e) => [e.entry.id, (e.entry as { state: string }).state])).toEqual([['tk1', 'ok'], ['tk2', 'fail']]);
    expect((tasks[0].entry as { lastTool?: string }).lastTool).toBe('ListTables');
  });

  test('a child tool call is folded under its task and is not a top-level entry', () => {
    const s = recorded.reduce(fold, emptySession);
    const tk1 = s.entries.find((e) => e.entry.id === 'tk1')!.entry as TaskEntry;
    expect(childrenOfTask(s.entries, tk1).map((e) => e.entry.id)).toEqual(['c1']);
    const folded = foldedIntoTasks(s.entries);
    expect([...folded]).toEqual(['c1']);
    expect(s.entries.filter((e) => !folded.has(e.key)).map((e) => e.entry.id)).toEqual(['u1', 'd1', 'tk1', 'tk2', 'a1']);
  });
});

describe('editing a question', () => {
  const named = (name: string) => valid.filter((f) => f.area === 'web-agent' && f.name === name);

  test('a taken-back message arrives marked and folds as taken back; one without the mark does not', () => {
    const marked = entries.filter((f) => f.file.includes('.retracted.'));
    expect(marked.map((f) => f.json.type).sort()).toEqual(['agentMessage', 'userMessage']);
    for (const f of marked) {
      const s = fold(emptySession, { seq: 1, type: 'message.completed', workflowId: 't1', message: f.json as Entry });
      expect(isRetracted(s.entries[0])).toBe(true);
    }
    const plain = entries.find((f) => f.file === 'web-agent.entry-user-message.basic.json')!;
    expect(isRetracted(fold(emptySession, { seq: 1, type: 'message.completed', workflowId: 't1', message: plain.json as Entry }).entries[0]))
      .toBe(false);
  });

  test('the retraction answer counts messages and workflows', () => {
    expect(named('retract-response').length).toBeGreaterThan(0);
    for (const f of named('retract-response')) {
      expect(typeof f.json.messages).toBe('number');
      expect(typeof f.json.workflows).toBe('number');
    }
  });
});

describe('the capabilities the composer reads', () => {
  const capabilities = valid.filter((f) => f.area === 'web-agent' && f.name === 'capabilities');

  test('images and dictation are offered only where the server says so', () => {
    expect(capabilities.length).toBeGreaterThan(3);
    for (const f of capabilities) {
      const offers = offersOf(f.json);
      expect(offers.images, f.file).toBe(f.json.features.attachments === true && f.json.features.imageInput === true);
      expect(offers.dictationMaxSeconds, f.file).toBe(f.json.features.dictation ? f.json.features.dictation.maxSeconds ?? Infinity : 0);
    }
    expect(capabilities.some((f) => f.json.features.dictation && !f.json.features.dictation.maxSeconds)).toBe(true);
    const both = capabilities.find((f) => f.file === 'web-agent.capabilities.image-input-dictation.json');
    expect(offersOf(both?.json)).toEqual({ orchestrators: { available: ['native', 'claude'], default: 'native' }, attachments: true, images: true,
      imageAttachments: true,
      imagesBy: { native: true, claude: false },
      dictationMaxSeconds: 120,
      attachmentLimits: { maxFiles: 20, maxFileBytes: 5242880, maxTotalBytes: 20971520, maxMediaBytes: 104857600, maxRoomFiles: 5, roomBytes: 53687091200, blockedExtensions: ['exe'] } });
  });
});

// 화면 도구 요청의 모양은 agent 가 읽는 계약 예제와 같다 — 도구 인자를 맨 위에 두면 agent 는 인자가 없다고 거절한다.
test('the shaped SQL request the screen sends is the contract example', () => {
  const example = JSON.parse(readFileSync(resolve(FIXTURES, 'valid/web-agent.screen-request.shaped-sql.json'), 'utf8'));
  expect(shapedSqlRequest(example.arguments.sql, example.workflowId)).toEqual(example);
  const bare = JSON.parse(readFileSync(resolve(FIXTURES, 'valid/web-agent.screen-request.no-workflow.json'), 'utf8'));
  expect(shapedSqlRequest(bare.arguments.sql)).toEqual(bare);
});

test('a tool call that names a screen carries its address and its own arguments, and no result', () => {
  const call = JSON.parse(readFileSync(resolve(FIXTURES, 'valid/web-agent.entry-tool-call.screen.json'), 'utf8')) as ToolCallEntry;
  expect(call.screen).toEqual({ uri: 'ui://acme-data/table-preview', input: { table: 'Orders', sort: { column: 'sales', direction: 'desc' } } });
  expect(Object.keys(call)).not.toContain('outputHead');
});

test('the shaped SQL answer carries the screen that draws it, as the contract example does', async () => {
  const example = JSON.parse(readFileSync(resolve(FIXTURES, 'valid/web-agent.screen-result.shaped-sql.json'), 'utf8'));
  vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(example), { status: 200 })));
  try {
    await expect(shapedSql('s1', example.result.sql)).resolves.toEqual({ result: example.result, resourceUri: example.resourceUri });
  } finally {
    vi.unstubAllGlobals();
  }
});

test('opening a conversation and choosing its model send the contract examples', async () => {
  const example = (name: string) => JSON.parse(readFileSync(resolve(FIXTURES, `valid/web-agent.${name}.json`), 'utf8'));
  const fetchMock = vi.fn(async (_url: string, _init: RequestInit) => new Response('{"id":"s-1"}'));
  vi.stubGlobal('fetch', fetchMock);
  const sent = () => JSON.parse(String(fetchMock.mock.calls.at(-1)![1].body));

  const full = example('session-create-request.full');
  await createSession(full.firstMessage, full.effort, full.model, full.universeId, full.orchestrator);
  expect(fetchMock.mock.calls.at(-1)![0]).toBe('/api/sessions');
  expect({ ...sent(), clientRequestId: full.clientRequestId }).toEqual(full);
  await createSession();
  expect(Object.keys(sent())).toEqual(Object.keys(example('session-create-request.basic')));

  const chosen = example('session-model-request.chosen');
  await chooseModel('s-1', { model: chosen.model, effort: chosen.effort });
  expect(fetchMock.mock.calls.at(-1)![0]).toBe('/api/sessions/s-1/model');
  expect(sent()).toEqual(chosen);
  await chooseModel('s-1', { model: null, effort: null });
  expect(sent()).toEqual(example('session-model-request.empty'));

  const moved = example('session-orchestrator-request.claude');
  await chooseOrchestrator('s-1', moved.orchestrator);
  expect(fetchMock.mock.calls.at(-1)![0]).toBe('/api/sessions/s-1/orchestrator');
  expect(sent()).toEqual(moved);
  vi.unstubAllGlobals();
});

// 파일을 내는 화면 도구의 요청도 같은 예제다 — 답의 항목은 화면의 자리(node·table)로만 가리키고 quvi-data 의 좌표를 싣지 않는다.
test('the export requests the screen sends are the contract examples, and the file name is read from the disposition', async () => {
  const cases: [string, string][] = [['export-answer-item', 'ExportAnswerItem'], ['export-query', 'ExportQuery']];
  for (const [name, tool] of cases) {
    const example = JSON.parse(readFileSync(resolve(FIXTURES, `valid/web-agent.screen-request.${name}.json`), 'utf8'));
    const fetchMock = vi.fn().mockResolvedValue(new Response('a', {
      headers: { 'Content-Disposition': "attachment; filename=\"x.csv\"; filename*=UTF-8''%EB%A7%A4%EC%B6%9C_first100000.csv" },
    }));
    vi.stubGlobal('fetch', fetchMock);
    const file = await screenFile('s-1', tool, example.arguments, example.workflowId);
    expect(fetchMock.mock.calls[0][0], name).toBe(`/api/sessions/s-1/screen/${tool}/file`);
    expect(JSON.parse(fetchMock.mock.calls[0][1].body), name).toEqual(example);
    expect(file.filename).toBe('\uB9E4\uCD9C_first100000.csv');
    expect(example.arguments, name).not.toHaveProperty('index');
    vi.unstubAllGlobals();
  }
});
