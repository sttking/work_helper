// web_quvi chat-js/chat/result-box.js(데이터 상자)와 response-display.js 의 dataBoxFor·directSqlGoneNote 를 옮긴 것 — 답이 낸 SQL
// 결과가 대화 안에 서는 상자. 누르면 결과 패널이 그 답의 탭(마지막 성공 항목)을 연다.
//
// 패널은 저절로 열리지 않으므로 상자가 곧 도착의 표시다 — 답이 여럿 쌓여도 어느 답이 무엇을 냈는지가 대화 안에서 읽힌다. 패널이
// 지금 그 상자의 것을 보이고 있으면 상자가 켜진 모양으로 선다.
import { ICONS } from '@vendor/chat-js/chat/icons.js';
import { t } from '../../i18n';
import { Icon } from '../../components/Icon';
import { tn } from '../data/breakdown';
import { isSuccessItem, lastSuccessItem, toGridResult } from '../data/result-page';
import type { TableHead } from '../types';
import { positionOf, type Turn } from './chat-result';
import { SqlTabs } from './db-sql-tabs';
import { eventBus } from './event-bus';
import { ChatState } from './state';
import { useWorkspaceVersion } from './store';
import { Workspace } from './workspace';

/** 탭 줄에서 지금 활성인 탭의 답 묶음(turn) — 데이터 상자의 켜짐은 이것과 비교한다. */
let activeTurn: string | null = null;

export const ResultBoxes = {
  unsubscribe: null as (() => void) | null,
  init(): void {
    this.unsubscribe?.();
    this.unsubscribe = eventBus.on('workspace:tabs-rendered', ({ activeTurn: turn }: { activeTurn: string | null }) => {
      activeTurn = turn || null;
    });
  },
};

/** 그 turn 에서 답이 와도 남은 과정 탭(직접 실행한 SQL)의 수. */
export function keptStepCount(turn: string): number {
  return turn ? SqlTabs.keptOf(turn).length : 0;
}

// 직접 실행한 SQL 은 답의 기록에 서지 않아 대화를 다시 열면 사라진다 — 답의 표 수에 섞으면 같은 카드의 수가 받은 직후와 다시 연
// 뒤에 갈린다. 실행하지 못한 조회는 표가 없어 표 수와 따로 적는다.
export function framesMeta({ count, failedCount, directCount, primary }: DataBoxSpec, stopped: boolean): string {
  const parts: string[] = [];
  if (count > 0 && stopped) {
    parts.push(tn('chat_conversation.resultBox.stoppedFrames', count));
  } else if (count > 0) {
    parts.push(answerTableMeta(primary));
    if (count > 1) parts.push(tn('chat_db.dbSqlTabs.midQueries', count - 1));
  }
  if (failedCount > 0) parts.push(tn('chat_conversation.resultBox.notRun', failedCount));
  if (directCount > 0) parts.push(tn('chat_conversation.resultBox.directRuns', directCount));
  return parts.join(' · ');
}

function answerTableMeta(primary: TableHead | null): string {
  if (primary?.rowCount == null) return t('chat_db.dbSqlTabs.answerTable');
  // 소스가 앞 행만 준 항목의 rowCount 는 받은 행 수라 전체 행 수로 말하지 않는다.
  return tn(primary.more ? 'chat_conversation.resultBox.answerRowsMore' : 'chat_conversation.resultBox.answerRows',
    primary.rowCount.toLocaleString());
}

/** 표의 열 이름들 — 패널의 표 머리와 같은 이름이다. */
function columnsTitle(primary: TableHead | null): string {
  const columns = (primary?.columns ?? []).map((c) => ({ column: c.name, label: c.label }));
  return toGridResult(columns, null).columns.map((c) => oneLine(c.name)).filter(Boolean).join(' · ');
}

export interface DataBoxSpec {
  count: number;
  failedCount: number;
  directCount: number;
  /** 답의 표 — 마지막 성공 항목. 성공한 항목이 없으면 null. */
  primary: TableHead | null;
  target: { workflowId: string; index: number | null; kept?: boolean };
}

/**
 * 셀 수는 패널에 설 탭 수다 — 한 답의 SQL 을 다 보이는 자리(sqlSteps)가 없는 사람에게는 마지막 성공 항목 하나만 선다. 누르면 그
 * 마지막 성공 항목의 탭으로, 성공이 없으면 마지막 시도로 간다. 항목 없이 직접 실행한 SQL 의 과정 탭만 남은 답은 그 마지막 탭으로 간다.
 */
export function dataBoxFor(turn: Turn): DataBoxSpec | null {
  const all = turn.tables.map((x) => x.head);
  const primary = lastSuccessItem(all);
  const itemCount = ChatState.policy.sqlSteps ? all.length : (primary ? 1 : 0);
  // 막히거나 실패한 항목도 탭은 서지만 표가 없다 — 표 수에 섞으면 열어 본 사람이 표가 사라진 줄 안다.
  const failedCount = ChatState.policy.sqlSteps ? all.filter((item) => !isSuccessItem(item)).length : 0;
  // 직접 실행한 SQL 은 답에 항목이 없어 과정 탭으로만 남는다 — 이 상자가 알리지 않으면 그 탭으로 가는 길이 없다.
  const directCount = keptStepCount(turn.workflowId);
  if (itemCount + directCount === 0) return null;
  const target = itemCount > 0
    ? { workflowId: turn.workflowId, index: positionOf(turn, primary || all[all.length - 1]) }
    : { workflowId: turn.workflowId, index: null, kept: true };
  return { count: itemCount - failedCount, failedCount, directCount, primary, target };
}

/** 한 답의 SQL 결과 상자와, 다시 연 대화에 남지 않은 직접 실행 SQL 의 줄. 되물음은 아직 답이 아니라 서지 않는다(부르는 쪽이 가린다). */
export function DataBoxes({ turn }: { turn: Turn }) {
  useWorkspaceVersion();
  const spec = dataBoxFor(turn);
  // 직접 실행한 SQL 이 이 화면에 없다는 줄 — 받는 중에 서 있는 탭(상자가 이미 센 것)은 빼고 센다.
  const gone = ChatState.policy.sqlSteps ? turn.directSqls.length - keptStepCount(turn.workflowId) : 0;
  if (!spec && gone <= 0) return null;
  return (
    <div className="message-boxes">
      {spec && <DataBox question={oneLine(turn.question)} spec={spec} stopped={turn.stopped} turn={turn.workflowId} />}
      {gone > 0 && <p className="message-boxes__note">{tn('chat_conversation.resultBox.directGone', gone)}</p>}
    </div>
  );
}

function DataBox({ question, spec, stopped, turn }: { question: string; spec: DataBoxSpec; stopped: boolean; turn: string }) {
  const shown = Workspace.isOpen() && Workspace.isSqlActive() && !!turn && activeTurn === turn;
  const columns = columnsTitle(spec.primary);
  // 열 이름을 댈 표가 없으면 질문이 이름이다.
  const name = columns || question || t('chat_conversation.resultBox.dataTitle');
  const asked = columns && question ? question : '';
  return (
    <button type="button" data-looks="keeps" className={shown ? 'result-box is-open' : 'result-box'} title={t('chat_conversation.resultBox.open')}
      aria-pressed={shown} data-testid={`data-box-${turn}`} data-called={asked ? `${name} — ${asked}` : name}
      onClick={() => eventBus.emit('chat:open-result-tab', spec.target)}>
      <span className="result-box__icon" aria-hidden="true" dangerouslySetInnerHTML={{ __html: ICONS.fileChart }} />
      <span className="result-box__text">
        <span className="result-box__title" title={asked ? `${name}\n${asked}` : name}>{name}</span>
        <span className="result-box__meta">{framesMeta(spec, stopped)}</span>
      </span>
      <Icon name="openPane" className="result-box__go" />
    </button>
  );
}

function oneLine(text: string): string {
  return (text || '').trim().replace(/\s+/g, ' ');
}
