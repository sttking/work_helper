import { useEffect, useRef, type ReactNode } from 'react';
import { t } from '../i18n';
import { Button } from '../components/Button';
import { Icon } from '../components/Icon';
import { formatDateTime, useTimePrefs } from '../time';
import { AnswerText } from './answer/AnswerText';
import { ESC_OWNERS } from './chat/keybindings';
import { answerTextOf } from './data/data-response';
import type { Row } from './reducer';
import type { AgentMessageEntry, NoticeEntry, TaskEntry, ToolCallEntry, UserMessageEntry } from './types';
import { ConnectCards, useConsentSplit, WithConnectCards } from './connect/ConnectCard';
import { noticeText } from './format';
import { CallMark, callStatus, type CallStatus } from './ToolCard';
import { firstLine } from './workflows';

/** 작업 기록에 설 줄 — 턴의 도구 호출 모두(서브에이전트가 부른 것도)와, 그 사이에 에이전트가 한 말·경고. 마지막 호출 뒤의 말은 답이라 빠진다. */
export function logRows(entries: Row[], workflowId: string): Row[] {
  const mine = entries.filter((r) => r.workflowId === workflowId);
  const last = mine.map((r) => r.entry.type).lastIndexOf('toolCall');
  return mine.slice(0, last + 1).filter((r) => r.entry.type === 'toolCall' || r.entry.type === 'task' || r.entry.type === 'notice'
    || (r.entry.type === 'agentMessage' && answerTextOf((r.entry as AgentMessageEntry).text) !== ''));
}

/** 잇달아 선 같은 도구의 호출을 한 묶음으로 — 다른 줄은 저마다 한 묶음이다. 부른 이(서브에이전트)나 서버가 다르면 같은 도구가 아니다. */
export function groupCalls(rows: Row[]): Row[][] {
  const groups: Row[][] = [];
  for (const row of rows) {
    const group = groups[groups.length - 1];
    if (group !== undefined && sameTool(group[0], row)) group.push(row);
    else groups.push([row]);
  }
  return groups;
}

function sameTool(a: Row, b: Row): boolean {
  if (a.entry.type !== 'toolCall' || b.entry.type !== 'toolCall') return false;
  const [x, y] = [a.entry as ToolCallEntry, b.entry as ToolCallEntry];
  return x.name === y.name && x.server === y.server && x.parentId === y.parentId;
}

/** 그 턴의 답이 온 때 — 도는 중이면 첫 호출이 시작한 때. */
function timeOf(entries: Row[], workflowId: string): number | undefined {
  const mine = entries.filter((r) => r.workflowId === workflowId);
  const answers = mine.filter((r) => r.entry.type === 'agentMessage').map((r) => (r.entry as AgentMessageEntry).at);
  const starts = mine.filter((r) => r.entry.type === 'toolCall').map((r) => (r.entry as ToolCallEntry).startedAt);
  return answers[answers.length - 1] ?? starts[0];
}

/** 작업의 제목 — 그 턴을 연 말의 첫 줄. 맡긴 첫 일로 연 턴은 대화의 제목, 작업의 소식으로 연 턴은 그 작업들의 제목, 기다리던 일의 소식으로 연 턴은 그 말이다. */
function titleOf(entries: Row[], workflowId: string, sessionTitle: string | undefined): string {
  const opener = entries.find((r) => r.workflowId === workflowId && r.entry.type === 'userMessage')?.entry as UserMessageEntry | undefined;
  if (opener === undefined) return '';
  if (opener.origin === 'brief') return sessionTitle ?? '';
  if (opener.origin === 'report') return (opener.reports ?? []).map((report) => report.title).filter(Boolean).join(', ');
  if (opener.origin === 'waited') return t('session.message.waited');
  if (opener.origin === 'again') return '';
  return firstLine(opener.text);
}

/** Esc 로 닫는다 — 그 Esc 를 먼저 쓴 곳(도는 답 멈추기, 열린 메뉴·창, 고치는 중인 다른 칸)이 있으면 그쪽 것이다. */
export function useEscToClose(onClose: () => void) {
  const close = useRef(onClose);
  close.current = onClose;
  // 한 번만 건다 — 나중에 열린 메뉴보다 먼저 들어야 그 메뉴가 닫히기 전에 본다.
  useEffect(() => {
    let owned = false;
    const capture = (e: KeyboardEvent) => {
      if (e.key === 'Escape') owned = document.querySelector(ESC_OWNERS) !== null;
    };
    const handle = (e: KeyboardEvent) => {
      if (e.key !== 'Escape' || e.isComposing || e.keyCode === 229 || e.defaultPrevented || owned) return;
      const target = e.target as Element | null;
      if (target?.id !== 'questionInput' && target?.closest?.('input, textarea, select, [contenteditable="true"]')) return;
      e.preventDefault();
      close.current();
    };
    document.addEventListener('keydown', capture, true);
    document.addEventListener('keydown', handle);
    return () => {
      document.removeEventListener('keydown', capture, true);
      document.removeEventListener('keydown', handle);
    };
  }, []);
}

interface Props {
  entries: Row[];
  workflowId: string;
  sessionTitle?: string;
  /** 이 턴이 도는 중인가. */
  live: boolean;
  renderTool: (row: Row) => ReactNode;
  onClose: () => void;
}

/** 오른쪽 판의 「작업 기록」 — 한 턴이 부른 도구와 인자, 성공·실패, 도중의 진행 상황을 한 순서대로. */
export function WorkLog({ entries, workflowId, sessionTitle, live, renderTool, onClose }: Props) {
  const prefs = useTimePrefs();
  const at = timeOf(entries, workflowId);
  const title = titleOf(entries, workflowId, sessionTitle);
  useEscToClose(onClose);
  return (
    <aside className="cv-turn cv-log" aria-label={t('workLog.title')} data-testid="work-log">
      <header className="cv-turn-head">
        <b className="cv-turn-title">{t('workLog.title')}</b>
        <Button variant="ghost" size="sm" square data-looks="keeps" onClick={onClose} aria-label={t('workLog.close')} data-tooltip={t('workLog.close')} data-tooltip-pos="left">
          <Icon name="close" />
        </Button>
      </header>
      <div className="cv-turn-items cv-log__items">
        {title !== '' ? <h3 className="cv-log__title">{title}</h3>
          : at !== undefined && <p className="cv-log__of">{t('workLog.of', { time: formatDateTime(at, prefs) })}</p>}
        {groupCalls(logRows(entries, workflowId)).map((group) => {
          const row = group[0];
          const entry = row.entry;
          if (entry.type === 'toolCall') return <Calls key={row.key} rows={group} live={live} renderTool={renderTool} />;
          if (entry.type === 'task') {
            const task = entry as TaskEntry;
            return <p key={row.key} className="cv-log__task">{t(task.kind === 'background' ? 'workLog.background' : 'workLog.task', { title: task.title })}</p>;
          }
          if (entry.type === 'notice') {
            return (
              <WithConnectCards key={row.key} text={noticeText(entry as NoticeEntry)}>
                {(text) => <p className="cv-log__notice">{text}</p>}
              </WithConnectCards>
            );
          }
          return <LoggedAnswer key={row.key} text={answerTextOf((entry as AgentMessageEntry).text)} />;
        })}
      </div>
    </aside>
  );
}

/** 같은 도구를 잇달아 부른 묶음 — 이름과 횟수는 머리에 한 번, 아래에는 호출마다 다른 인자. 한 번뿐이면 그 호출의 줄 그대로다. */
function Calls({ rows, live, renderTool }: { rows: Row[]; live: boolean; renderTool: (row: Row) => ReactNode }) {
  const many = rows.length > 1;
  const calls = rows.map((r) => r.entry as ToolCallEntry);
  const statuses = calls.map((call) => callStatus(call, live));
  const status = (['running', 'fail', 'ended'] as CallStatus[]).find((s) => statuses.includes(s)) ?? 'ok';
  const failed = statuses.filter((s) => s === 'fail').length;
  // 하나이던 호출이 묶음이 되어도 같은 자리의 같은 요소다 — 사람이 펴 둔 하위 단계가 접히지 않는다.
  return (
    <div className={many ? 'cv-log__calls' : undefined} data-testid={many ? 'call-group' : undefined}>
      {many && (
        <div className={`tool-call tool-call--${status}`}>
          <div className="tool-call-row">
            <CallMark status={status} />
            <span className="tool-call-name">{calls[0].name}</span>
            <span className="cv-log__count">
              {t('workLog.times', { n: rows.length })}
              {failed > 0 && <span className="cv-log__failed">{` · ${t('trace.failed', { n: failed })}`}</span>}
            </span>
          </div>
        </div>
      )}
      <div className={many ? 'cv-log__each' : undefined} role={many ? 'list' : undefined}>
        {rows.map((row) => <div key={row.key} role={many ? 'listitem' : undefined}>{renderTool(row)}</div>)}
      </div>
    </div>
  );
}

function LoggedAnswer({ text: whole }: { text: string }) {
  const { text, links } = useConsentSplit(whole);
  return <div className="cv-log__said">{text !== '' && <AnswerText text={text} settled connect />}<ConnectCards links={links} /></div>;
}
