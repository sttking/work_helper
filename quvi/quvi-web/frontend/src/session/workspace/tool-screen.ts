// 도구의 화면(ui://)이 부르는 도구 — 화면은 도구 이름을 알아도 이 면은 모른다: 서버가 앱이 부른다고 밝힌 도구만 agent 가 부르고, 사람에게 물어야
// 하면 이 화면의 물음 창이 묻는다. 화면은 사람의 승인도 토큰도 보지 못한다.
import { DeniedCall } from '../../host/toolFrame';
import type { CallToolResult } from '../../host/session';
import { DataError, screenCall, type ScreenArguments } from './data-api';
import { answerPending } from './screen-ask';

export function screenToolCaller(sessionId: string, workflowId?: string):
  (name: string, args: Record<string, unknown>) => Promise<CallToolResult> {
  return async (name, args) => {
    const given = args as ScreenArguments;
    try {
      const first = await screenCall<unknown>(sessionId, name, given, workflowId);
      const result = first.pending ? await answerPending<unknown>(sessionId, name, given, first, workflowId) : first.result;
      if (first.pending && result === null) throw new DeniedCall('The person did not approve this');
      return { content: [{ type: 'text', text: JSON.stringify(result ?? null) }], structuredContent: result ?? undefined, isError: false };
    } catch (error) {
      // The data server's own refusal is the tool's failure the screen can show; anything else is the call's.
      if (error instanceof DataError) return { content: [{ type: 'text', text: error.message }], isError: true };
      throw error;
    }
  };
}
