import type { Row } from '../reducer';
import type { AgentMessageEntry, TableHead, ToolCallEntry } from '../types';
import { lastSuccessItem } from './result-page';

/** 호출의 `n` 번째 표의 「조회 정보」 이름 — 「이렇게 이해했어요」의 「조회 기준 전체 ›」 가 찾아간다. */
export function tableFoldId(toolId: string, n: number): string {
  return `${toolId}-${n}`;
}

export interface AnswerTable {
  head: TableHead;
  /** 그 표의 「조회 정보」 이름. */
  foldId: string;
}

/**
 * 턴마다 답(마지막 에이전트 메시지, 중간 말은 빼고)의 열쇠 → 그 턴의 데이터 도구 호출이 낸 표 중 마지막 성공 항목. 「이렇게 이해했어요」
 * 줄이 그 답 맨 위에 선다 — 표와 줄이 같은 항목을 가리키도록 판정은 `lastSuccessItem` 하나다.
 */
export function answerTables(entries: Row[]): Map<string, AnswerTable> {
  const byWorkflow = new Map<string, { answerKey?: string; tables: AnswerTable[] }>();
  for (const row of entries) {
    if (row.workflowId === '') continue;
    let turn = byWorkflow.get(row.workflowId);
    if (!turn) {
      turn = { tables: [] };
      byWorkflow.set(row.workflowId, turn);
    }
    if (row.entry.type === 'agentMessage' && (row.entry as AgentMessageEntry).phase !== 'commentary') {
      turn.answerKey = row.key;
    } else if (row.entry.type === 'toolCall') {
      const tool = row.entry as ToolCallEntry;
      (tool.tables ?? []).forEach((head, n) => turn.tables.push({ head, foldId: tableFoldId(tool.id, n) }));
    }
  }
  const out = new Map<string, AnswerTable>();
  for (const turn of byWorkflow.values()) {
    if (turn.answerKey === undefined) continue;
    const head = lastSuccessItem(turn.tables.map((x) => x.head));
    const found = head && turn.tables.find((x) => x.head === head);
    if (found) out.set(turn.answerKey, found);
  }
  return out;
}
