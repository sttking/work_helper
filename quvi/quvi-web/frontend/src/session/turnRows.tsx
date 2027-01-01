import { t } from '../i18n';
import type { Row } from './reducer';
import type { CanvasEntry, UserMessageEntry } from './types';

// 줄에 아무것도 그리지 않는 항목 — 화면이 대신 답하는 Canvas 보기 요청, 마지막 답 아래에 따로 서는 이어서 물을 문장. 빈 칸이 목록의
// 간격만 남기지 않게 줄에서 뺀다.
const SILENT = new Set(['canvasLook', 'followUps']);

/** 답 탭을 연 줄도 그리지 않는다 — 그 답이 바로 거기 서 있다. 말이 없던 에이전트에게 앱이 다시 물은 말은 사람에게 하는 말이 아니다. */
export const isSilent = ({ entry }: Row): boolean => SILENT.has(entry.type) || (entry.type === 'canvas' && (entry as CanvasEntry).answer === true)
  || (entry.type === 'userMessage' && (entry as UserMessageEntry).origin === 'again');

/**
 * 잇달아 선 도구 호출(같은 턴)은 한 묶음, 나머지는 하나씩.
 *
 * @param apart 지금까지의 묶음에 그 호출을 잇지 않는가
 */
export function runsOf(rows: Row[], apart: (run: Row[], next: Row) => boolean = () => false): { tools: boolean; rows: Row[] }[] {
  const out: { tools: boolean; rows: Row[] }[] = [];
  for (const row of rows) {
    if (isSilent(row)) continue;
    const isTool = row.entry.type === 'toolCall';
    const last = out[out.length - 1];
    if (isTool && last?.tools && last.rows[0].workflowId === row.workflowId && !apart(last.rows, row)) last.rows.push(row);
    else out.push({ tools: isTool, rows: [row] });
  }
  return out;
}

/** 모델이 생각하는 동안 — 점 세 개 말풍선. 글은 화면 읽기에만 있다. */
export function Thinking() {
  return (
    <div className="message-agent animate-fade-in" data-testid="thinking">
      <div className="thinking-dots" role="status">
        <span className="visually-hidden">{t('chat.thinking')}</span>
        <i aria-hidden="true" /><i aria-hidden="true" /><i aria-hidden="true" />
      </div>
    </div>
  );
}
