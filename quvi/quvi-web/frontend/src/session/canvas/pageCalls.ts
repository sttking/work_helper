import { AppToolError, type AppTools } from '../../host/appTools';

// 페이지가 알려 준 동작을 에이전트의 `call` 단계로 부르는 일 — 대화의 Canvas 와, 보이스가 띄워 둔 앱이 함께 쓴다.

/** 요청이 기다리는 시간을 싣지 않았을 때의 값 — 배포 설정의 기본값과 같다. */
export const CONTROL_WAIT_MS = 10000;
/** 페이지의 동작 하나와 동작 목록을 기다리는 몫 — 에이전트가 기다리는 시간(`waitMs`) 안에 답할 시간이 남아야 한다. */
export const callMs = (waitMs: number) => waitMs / 2;
export const listMs = (waitMs: number) => waitMs / 10;
const PAGE_TEXT_MAX = 8000;

export type Step = Record<string, unknown>;
export interface PageHost { tools: Pick<AppTools, 'list' | 'call'> }

export function notDone(step: Step): Record<string, unknown> {
  return { action: step.action, ok: false, reason: 'not-done', ...(step.qid ? { qid: step.qid } : {}), ...(step.tool ? { tool: step.tool } : {}) };
}

export async function callPage(host: PageHost | null | undefined, step: Step, ms: number): Promise<Record<string, unknown>> {
  const base = { action: 'call', tool: step.tool };
  try {
    if (!host) throw new AppToolError('unknown-tool');
    const result = await host.tools.call(String(step.tool), (step.args ?? {}) as Record<string, unknown>, ms);
    const said = textOf(result);
    return result.isError ? { ...base, ok: false, reason: 'tool-failed', result: said } : { ...base, ok: true, result: said };
  } catch (error) {
    if (!(error instanceof AppToolError)) throw error;
    return { ...base, ok: false, reason: error.reason, ...(error.message ? { result: error.message } : {}) };
  }
}

/** 페이지가 준 글 — 글이 없고 값만 있으면 그 값을 글로. */
export function textOf(from: unknown): string {
  const { content, structuredContent } = (from ?? {}) as { content?: unknown; structuredContent?: unknown };
  const text = (Array.isArray(content) ? content : [])
    .map((c: { type?: unknown; text?: unknown } | null) => (c?.type === 'text' && typeof c.text === 'string' ? c.text : '')).filter(Boolean).join('\n');
  return (text || (structuredContent === undefined ? '' : JSON.stringify(structuredContent))).slice(0, PAGE_TEXT_MAX);
}
