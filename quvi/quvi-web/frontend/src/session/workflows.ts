import { plainTags } from './chat/personTags';
import { answerTextOf } from './data/data-response';
import { isStopMark, type Row } from './reducer';

/** 사람이 둘 이상인 대화에서 에이전트 턴 하나 — 그 턴을 연 사람의 말과, 그 턴이 만든 나머지 항목. */
export interface WorkflowGroup {
  workflowId: string;
  opener?: Row;
  rows: Row[];
}

export type TimelineLine = { kind: 'row'; row: Row } | { kind: 'workflow'; group: WorkflowGroup };

/**
 * 대화의 줄 — 턴이 없는 말은 그대로 서고, 에이전트 턴은 연 사람의 말 한 줄과 그 밑의 답 줄 하나로 접힌다. 턴의 나머지(에이전트
 * 메시지·도구 호출·질문·확인)는 그 턴을 열었을 때만 보인다. 서브에이전트 안에 접힌 항목(`folded`)은 어디에도 따로 서지 않는다.
 */
export function timelineOf(rows: Row[], folded: Set<string>): { lines: TimelineLine[]; groups: Map<string, WorkflowGroup> } {
  const lines: TimelineLine[] = [];
  const groups = new Map<string, WorkflowGroup>();
  for (const row of rows) {
    if (folded.has(row.key)) continue;
    if (row.workflowId === '') {
      lines.push({ kind: 'row', row });
      continue;
    }
    let group = groups.get(row.workflowId);
    if (!group) {
      group = { workflowId: row.workflowId, rows: [] };
      groups.set(row.workflowId, group);
      lines.push({ kind: 'workflow', group });
    }
    if (group.opener === undefined && group.rows.length === 0 && row.entry.type === 'userMessage') {
      group.opener = row;
    } else {
      group.rows.push(row);
    }
  }
  return { lines, groups };
}

/** 이 사람에게 온 그 턴의 항목 — 멈췄다는 줄은 턴을 볼 수 없는 사람에게도 서므로 세지 않는다. */
export function itemsOf(group: WorkflowGroup): Row[] {
  return group.rows.filter((r) => !isStopMark(r));
}

/** 줄에 미리 보일 한 줄 — 마지막 에이전트 메시지, 없으면 마지막 항목의 이름. */
export function previewOf(group: WorkflowGroup): string {
  const rows = itemsOf(group);
  for (let i = rows.length - 1; i >= 0; i--) {
    const entry = rows[i].entry as { type: string; text?: unknown; name?: unknown; prompt?: unknown; tool?: unknown };
    // 답 글의 `[[data_response:…]]` 표지는 글이 아니다 — 카드만 있는 답은 미리 보일 글이 없다.
    if (entry.type === 'agentMessage' && typeof entry.text === 'string' && answerTextOf(entry.text) !== '') return firstLine(answerTextOf(entry.text));
  }
  const last = rows[rows.length - 1]?.entry as { name?: unknown; prompt?: unknown; tool?: unknown } | undefined;
  const label = last?.name ?? last?.prompt ?? last?.tool;
  return typeof label === 'string' ? firstLine(label) : '';
}

export function firstLine(text: string): string {
  return plainTags(text).split('\n').find((l) => l.trim() !== '')?.trim() ?? '';
}

/** 턴의 항목 중 요청한 사람에게만 보이는 것이 있는가. */
export function requesterOnly(group: WorkflowGroup): boolean {
  return group.rows.some((r) => (r.entry as { visibility?: string }).visibility === 'requester');
}
