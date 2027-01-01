import { authFetch } from '../auth/token';
import type { CallToolResult } from './session';

/** One answer of `POST /api/apps/{id}/tool-calls` (contract `web-agent.app-tool-call-result`). */
export interface CallAnswer {
  status: 'done' | 'error' | 'confirm' | 'rejected' | 'expired' | 'actionRequired';
  text?: string | null;
  structured?: unknown;
  confirmation?: string | null;
  summary?: string[] | null;
  asker?: 'quring' | 'server' | null;
  /** Seconds an answer is still taken. A span, not a moment: the clock of the person's computer may be off. */
  expiresIn?: number | null;
}

/**
 * Puts one confirmation to the person; true when they approve, null when the time to answer passed. `asker` says whose lines
 * these are. An `expiresIn` of 0 puts it up as one whose time passed.
 */
export type AskPerson = (summary: string[], asker: 'quring' | 'server', expiresIn?: number) => Promise<boolean | null>;

const TIME_PASSED: CallAnswer = {
  status: 'expired',
  text: 'The time to answer passed. The person neither approved nor rejected this. Nothing was written.',
};

async function post(appId: string, body: Record<string, unknown>): Promise<CallAnswer> {
  const res = await authFetch(`/api/apps/${encodeURIComponent(appId)}/tool-calls`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  });
  if (!res.ok) {
    const said = (await res.json().catch(() => null)) as { code?: unknown } | null;
    throw new Error(typeof said?.code === 'string' ? said.code : `HTTP ${res.status}`);
  }
  return (await res.json()) as CallAnswer;
}

/**
 * Runs one tool call an app made, as the signed-in person. Every `confirm` is put to the person before anything runs, and
 * each approval is spent on that one call — the next call asks again.
 */
export async function callAppTool(appId: string, server: string, name: string, args: Record<string, unknown>,
  ask: AskPerson): Promise<CallToolResult> {
  const call = { server, name, arguments: args };
  let answer = await post(appId, call);
  while (answer.status === 'confirm' && answer.confirmation) {
    const summary = answer.summary ?? [name];
    const asker = answer.asker ?? 'quring';
    const approved = await ask(summary, asker, answer.expiresIn ?? undefined);
    if (approved === null) return toToolResult(TIME_PASSED);
    answer = await post(appId, { ...call, confirmation: answer.confirmation, decision: approved ? 'approve' : 'reject' });
    // Pressed in time here, too late at the server: without this the card would have closed as if the answer had been taken.
    if (answer.status === 'expired') await ask(summary, asker, 0);
  }
  return toToolResult(answer);
}

/** The `CallToolResult` an app receives for a call that ended; anything but `done` is an error it can read. */
export function toToolResult(answer: CallAnswer): CallToolResult {
  const text = answer.text ?? '';
  if (answer.status === 'done') {
    return answer.structured == null
      ? { content: [{ type: 'text', text }], isError: false }
      : { content: [{ type: 'text', text }], structuredContent: answer.structured, isError: false };
  }
  return { content: [{ type: 'text', text }], isError: true };
}
