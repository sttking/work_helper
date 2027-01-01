import { accountItemOf } from '../account/AccountCard';
import type { Row } from './reducer';
import { isSilent } from './turnRows';
import type { AgentMessageEntry, ToolCallEntry, UserMessageEntry, WorkReport } from './types';

// 사람이 모르고 지나가면 안 되는 소식 — 서버는 이런 소식의 턴을 말없이 끝내지 않는다. 질문은 그 카드가 말한다.
const MUST_TELL = new Set<WorkReport['status']>(['failed', 'interrupted']);

const WORKINGS = new Set(['task', 'plan', 'compaction']);

/** 실패·중단·파일 첨부처럼 답변 글이 없어도 바로 알려야 하는 소식인가. */
const mustTellReport = (said: UserMessageEntry): boolean =>
  (said.reports ?? []).some((report) => MUST_TELL.has(report.status) || (report.files ?? []).length > 0);

/** 답이 없으면 혼자 설 까닭이 없는 줄인가 — 소식의 제목과 에이전트가 일한 흔적. 사람에게 보이려고 선 것(카드·파일·질문·합류한 말)은 아니다. */
function meansNothingAlone(row: Row): boolean {
  const { entry } = row;
  switch (entry.type) {
    case 'userMessage': {
      const said = entry as UserMessageEntry;
      return said.origin === 'report' && !mustTellReport(said);
    }
    case 'agentMessage':
      return (entry as AgentMessageEntry).text.trim() === '';
    case 'toolCall': {
      const call = entry as ToolCallEntry;
      return call.screen === undefined && call.resultKept !== true && accountItemOf(call) === null;
    }
    default:
      return isSilent(row) || WORKINGS.has(entry.type);
  }
}

const isEmptyAnswer = ({ entry }: Row): boolean => entry.type === 'agentMessage' && (entry as AgentMessageEntry).text.trim() === '';

const asksOnly = ({ entry }: Row): boolean => {
  const reports = entry.type === 'userMessage' ? (entry as UserMessageEntry).reports ?? [] : [];
  return reports.length > 0 && reports.every((report) => report.status === 'asking');
};

/** 질문만 전하고 빈 답을 남긴 턴 — 서버가 이런 턴을 말없이 끝내기 전의 것이다. 제목만 남으면 카드마다 한 줄씩 쌓인다. */
function emptyQuestions(rows: Row[], running: string | null): ReadonlySet<string> {
  const asking = new Set(rows.filter(asksOnly).map((row) => row.workflowId));
  rows.forEach((row) => { if (row.entry.type === 'userMessage' && !asksOnly(row)) asking.delete(row.workflowId); });
  return new Set(rows.filter((row) => row.workflowId !== running && asking.has(row.workflowId) && isEmptyAnswer(row)).map((row) => row.workflowId));
}

/**
 * 소식이 연 턴 가운데 대화에 세우지 않을 것 — 말없이 끝난 턴과, 아직 말이 없어 그렇게 끝날 수 있는 도는 턴. 도는 턴을 미리 세우면 말없이
 * 끝날 때 섰던 줄이 사라지며 대화가 튄다: 첫 말이 오거나 다르게 끝나면 그때 선다.
 *
 * @param ended 서버가 말없이 끝났다고 알린 턴
 * @param opened 맡긴 일의 카드가 서는 턴
 */
export function quietNews(rows: Row[], running: string | null, ended: ReadonlySet<string>, opened: ReadonlySet<string>): ReadonlySet<string> {
  const out = new Set<string>();
  const empty = emptyQuestions(rows, running);
  if (running === null && ended.size === 0 && empty.size === 0) return out;
  const shown = new Set<string>();
  for (const row of rows) {
    const { workflowId, entry } = row;
    if (workflowId !== running && !ended.has(workflowId) && !empty.has(workflowId) || opened.has(workflowId)) continue;
    if (!meansNothingAlone(row)) shown.add(workflowId);
    else if (entry.type === 'userMessage') out.add(workflowId);
  }
  shown.forEach((workflowId) => out.delete(workflowId));
  return out;
}

/**
 * 소식의 제목이 설 자리 — 그 소식 뒤의 첫 답 바로 위다. 답보다 먼저 사람에게 남긴 것(카드·파일·질문·맡긴 일)이 있으면 소식이 온 자리에
 * 그대로 선다: 그것이 어느 일의 것인지 제목이 말한다. 도는 턴에 둘 다 없으면 아직 서지 않는다 — 사람이 꼭 알아야 하는 소식은 곧바로 선다.
 *
 * @param rows 한데 이어 그리는 줄. 입력창 위에 서서 여기 그리지 않는 카드도 든다
 * @param placed 맡긴 일의 카드가 아래에 서는 줄
 * @returns above 답의 key → 그 위에 설 소식, moved 온 자리에 서지 않는 소식의 key
 */
export function newsPlaces(rows: readonly Row[], placed: ReadonlyMap<string, unknown>, running: string | null): {
  above: ReadonlyMap<string, Row[]>; moved: ReadonlySet<string>;
} {
  const above = new Map<string, Row[]>();
  const moved = new Set<string>();
  const open = new Map<string, Row[]>();
  for (const row of rows) {
    const { workflowId, entry, key } = row;
    const isNews = entry.type === 'userMessage' && (entry as UserMessageEntry).origin === 'report';
    if (isNews) open.set(workflowId, [...(open.get(workflowId) ?? []), row]);
    const news = open.get(workflowId);
    if (news === undefined) continue;
    if (entry.type === 'agentMessage') {
      above.set(key, news);
      news.forEach((r) => moved.add(r.key));
      open.delete(workflowId);
    } else if (placed.has(key) || entry.type !== 'userMessage' && !meansNothingAlone(row)) open.delete(workflowId);
  }
  for (const r of open.get(running ?? '') ?? []) if (!mustTellReport(r.entry as UserMessageEntry)) moved.add(r.key);
  return { above, moved };
}
