// orchestrator-wire v1 — what the agent's `claude` adapter and this sidecar say to each other, one JSON object per line.
// The examples under contracts/fixtures/orchestrator-wire are the contract; this file only reads and writes the shapes
// they show. A reader ignores a field or a kind it does not know.

export type Json = null | boolean | number | string | Json[] | { [key: string]: Json };
export type JsonObject = { [key: string]: Json };

export const OPS = ['open', 'say', 'answer', 'interrupt', 'yield', 'refreshTurnCredentials', 'withdraw', 'tasks', 'stopTask', 'close', 'status', 'ack'] as const;
export type Op = (typeof OPS)[number];

/** A request the agent sends. Every request has an `id`, which its reply carries back. */
export interface Request {
  op: Op;
  id: string;
  [field: string]: unknown;
}

export interface BadRequest {
  /** The request's own id when the line had one — the error reply carries it. */
  id?: string;
  code: 'bad_json' | 'bad_request' | 'unknown_op';
  message: string;
}

function isObject(v: unknown): v is Record<string, unknown> {
  return v != null && typeof v === 'object' && !Array.isArray(v);
}

function text(v: unknown): v is string {
  return typeof v === 'string' && v.trim() !== '';
}

/** One request line, or why it is not one. */
export function parseRequest(line: string): Request | BadRequest {
  let node: unknown;
  try {
    node = JSON.parse(line);
  } catch {
    return { code: 'bad_json', message: 'the line is not JSON' };
  }
  if (!isObject(node)) return { code: 'bad_request', message: 'a request is a JSON object' };
  const id = typeof node.id === 'string' && node.id !== '' ? node.id : undefined;
  if (id == null) return { code: 'bad_request', message: 'id is required' };
  if (typeof node.op !== 'string') return { id, code: 'bad_request', message: 'op is required' };
  if (!(OPS as readonly string[]).includes(node.op)) return { id, code: 'unknown_op', message: `unknown op ${node.op}` };
  const need = (ok: boolean, what: string): BadRequest | null => (ok ? null : { id, code: 'bad_request', message: what });
  const op = node.op as Op;
  const problem =
    op === 'open'
      ? (need(text(node.conversationId), 'conversationId is required') ??
        need(isObject(node.relay) && text(node.relay.url), 'relay.url is required'))
      : op === 'say' || op === 'withdraw'
        ? need(text(node.text), 'text is required')
        : op === 'answer'
          ? need(text(node.questionId), 'questionId is required')
          : op === 'stopTask'
            ? need(text(node.taskId), 'taskId is required')
            : op === 'refreshTurnCredentials'
              ? need(text(node.token), 'token is required')
              : op === 'ack'
                ? need(Number.isSafeInteger(node.seq) && (node.seq as number) >= 0, 'seq is required')
                : null;
  return problem ?? ({ ...node, op, id } as Request);
}

export function isBad(r: Request | BadRequest): r is BadRequest {
  return 'code' in r;
}

/** An error reply. `id` is absent when the line had none. */
export function errorReply(id: string | undefined, code: string, message: string): JsonObject {
  return { type: 'error', ...(id != null ? { id } : {}), code, message };
}
