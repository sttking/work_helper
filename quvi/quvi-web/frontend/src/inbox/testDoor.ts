import { vi } from 'vitest';

/**
 * Test support: a fake of the app tool door for app `inbox` — quvi-data's screen tools as the contract states them. A write's
 * first call comes back as quvi's own question (`confirm`); the same call carrying the person's decision runs it or, on
 * a rejection, answers that nothing was written.
 */
export interface ToolCall { server: string; name: string; arguments: Record<string, unknown>; confirmation?: string; decision?: string }

export interface Door {
  calls: ToolCall[];
  /** The writes that actually ran (approved) — each with its arguments. */
  written: Array<{ name: string; args: Record<string, unknown> }>;
  /** What the confirm answers carried as the lines to show. */
  asked: string[][];
  issues: Array<Record<string, unknown>>;
  canAnswer: boolean;
  branches: Array<Record<string, unknown>>;
  people: Array<Record<string, unknown>>;
  /** Total reported by ListOpenQuestions; defaults to the rows. */
  total?: number;
  /** Tool name → the sentence quvi refuses with. */
  refused: Record<string, string>;
  /** Tool name → extra fields of its successful answer. */
  answers: Record<string, Record<string, unknown>>;
  open: boolean;
}

export const door: Door = { calls: [], written: [], asked: [], issues: [], canAnswer: true, branches: [], people: [], refused: {}, answers: {}, open: true };

export function resetDoor() {
  Object.assign(door, { calls: [], written: [], asked: [], issues: [], canAnswer: true, branches: [], people: [], total: undefined, refused: {}, answers: {}, open: true });
}

export const question = (id: number, extra: Record<string, unknown> = {}, q: Record<string, unknown> = {}) => ({
  id, universeId: 1, title: `Question title ${id}`, kind: 'SEMANTIC_LAYER', state: 'OPEN', closeReason: null, assigneeId: null,
  createdBy: 'agent1', createdByName: 'Agent', createdAt: '2026-12-01T09:00:00', links: [], events: [],
  question: {
    source: 'QUVI_BOT', runId: 'run1', target: 'ORDERS.STATUS', header: 'Status code', question: `What does S mean in ${id}?`,
    options: [{ label: 'Shipped', description: 'Left the warehouse' }, { label: 'Stocked' }, { label: 'Cancelled' }],
    multiSelect: false,
    evidence: { sql: 'SELECT status, COUNT(*) FROM orders GROUP BY 1', columns: ['status', 'n'], rows: [['S', 3]], note: 'S is the most common value' },
    ...q,
  },
  ...extra,
});

const WRITES = ['AnswerQuestion', 'ForwardQuestion', 'CloseWrongQuestion'];

function run(call: ToolCall): unknown {
  const id = Number(call.arguments.id);
  switch (call.name) {
    case 'ListOpenQuestions': {
      const size = Number(call.arguments.size ?? 50);
      return { content: door.issues.slice(0, size), totalElements: door.total ?? door.issues.length, canAnswer: door.canAnswer };
    }
    case 'GetIssue': return { issue: door.issues.find((i) => i.id === id), canAnswer: door.canAnswer };
    case 'ListAnswerBranches': return { branches: door.branches };
    case 'ListIssueAssignees': return { assignees: door.people };
    case 'AnswerQuestion': return { answered: true, issueId: id, state: 'CLOSED', ...door.answers.AnswerQuestion };
    case 'ForwardQuestion': return { forwarded: true, ...door.answers.ForwardQuestion };
    case 'CloseWrongQuestion': return { closed: true, ...door.answers.CloseWrongQuestion };
    default: return undefined;
  }
}

function tool(call: ToolCall): [number, unknown] {
  if (!door.open) return [404, { code: 'appTool.notFound', message: 'this deployment attaches no MCP server to apps' }];
  if (door.refused[call.name]) return [200, { status: 'error', text: door.refused[call.name] }];
  if (WRITES.includes(call.name)) {
    if (call.confirmation === undefined) {
      const lines = [`quvi asks: ${call.name} #${String(call.arguments.id)}?`];
      door.asked.push(lines);
      return [200, { status: 'confirm', confirmation: `c-${door.calls.length}`, summary: lines, asker: 'server' }];
    }
    if (call.decision !== 'approve') return [200, { status: 'rejected', text: 'The person rejected this. Nothing was written.' }];
    door.written.push({ name: call.name, args: call.arguments });
  }
  const out = run(call);
  if (out === undefined) return [404, { code: 'appTool.notFound', message: `no tool ${call.name}` }];
  return [200, { status: 'done', text: 'ok', structured: out }];
}

/** Stubs `fetch` for the shell and the door. */
export function stubFetch() {
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit = {}) => {
    let status = 200;
    let out: unknown = {};
    if (url === '/api/apps/inbox/tool-calls') {
      const call = JSON.parse(String(init.body)) as ToolCall;
      door.calls.push(call);
      [status, out] = tool(call);
    } else if (url === '/api/auth/token') out = { accessToken: 'tok', expiresIn: 300 };
    else if (url === '/api/settings') out = { settings: {}, applied: { language: 'en', theme: 'light', timeDisplay: 'absolute', clock: '24h' } };
    else if (url === '/api/auth/account') out = { loginId: 'ada', name: 'Ada', passwordSignIn: true, authenticator: { enabled: false, requiredByPolicy: false, recoveryCodesLeft: 0 }, adminActions: [] };
    else if (url === '/api/sessions') out = { items: [] };
    else if (url === '/health') out = { status: 'UP' };
    else if (url === '/api/apps') out = { items: [] };
    return new Response(JSON.stringify(out), { status });
  }));
}
