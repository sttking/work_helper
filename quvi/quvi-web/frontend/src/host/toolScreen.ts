import { authFetch } from '../auth/token';
import type { CallToolResult } from './session';

/** The Tool Screen attached to one call's tool, with the call's kept result (`web-agent.tool-screen`). The head has no page and no result. */
export interface AttachedScreen {
  server: string;
  tool: string;
  version: number;
  input: Record<string, unknown>;
  html?: string;
  content?: CallToolResult['content'];
  structuredContent?: unknown;
}

function pathOf(sessionId: string, workflowId: string, callId: string): string {
  return `/api/sessions/${encodeURIComponent(sessionId)}/workflows/${encodeURIComponent(workflowId)}/nodes/${encodeURIComponent(callId)}/tool-screen`;
}

/** null when no Tool Screen draws this call for this person — none is attached now, or somebody else started the turn. */
export async function readToolScreen(sessionId: string, workflowId: string, callId: string, head: boolean): Promise<AttachedScreen | null> {
  const res = await authFetch(pathOf(sessionId, workflowId, callId) + (head ? '?head=true' : ''));
  if (res.status === 404) return null;
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return (await res.json()) as AttachedScreen;
}

/** Hands the page to the agent for an address the frame opens once — a srcdoc page would inherit the console's policy and run no script. */
export async function handToolScreen(sessionId: string, workflowId: string, callId: string, page: string): Promise<string> {
  const res = await authFetch(`${pathOf(sessionId, workflowId, callId)}/frame`, {
    method: 'POST', headers: { 'Content-Type': 'text/html;charset=UTF-8' }, body: page,
  });
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return ((await res.json()) as { path: string }).path;
}

/** Tells the agent this version could not draw — never what it was drawing. */
export async function reportToolScreenFailure(sessionId: string, workflowId: string, callId: string, version: number): Promise<void> {
  await authFetch(`${pathOf(sessionId, workflowId, callId)}/failure`, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ version }),
  });
}

/** The result as text: its text blocks, or its structured content when it has none. */
export function resultText(screen: Pick<AttachedScreen, 'content' | 'structuredContent'>): string {
  const text = (screen.content ?? []).filter((block) => block.type === 'text' && typeof block.text === 'string').map((block) => block.text).join('\n');
  return text !== '' || screen.structuredContent === undefined ? text : JSON.stringify(screen.structuredContent, null, 2);
}
