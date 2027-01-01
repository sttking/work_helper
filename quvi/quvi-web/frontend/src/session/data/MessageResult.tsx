// web_quvi chat-js/chat/message-result.js 를 옮긴 것 — 답변 카드 안의 결과 표. 행은 보이는 순간 받는다(IntersectionObserver):
// 화면 밖의 옛 답은 행을 받지 않아, 이력이 긴 대화를 열어도 답의 수만큼 묻지 않는다. 행은 펼친 사람의 권한으로 다시 읽은 것이다.
import './data.css';
import { useEffect, useRef, useState } from 'react';
import { t, type StringKey } from '../../i18n';
import { Alert } from '../../components/Alert';
import { Button } from '../../components/Button';
import { Loading } from '../../components/Loading';
import { TableError } from '../api';
import type { TableHead, TablePage } from '../types';
import { tn } from './breakdown';
import { DbGrid } from './DbGrid';
import { DbInfoFold } from './DbInfoFold';
import { toGridResult, type GridColumn } from './result-page';

interface Props {
  head: TableHead;
  /** `offset` 부터 한 쪽을 지금 보는 사람으로 읽는다. */
  read: (offset: number) => Promise<TablePage>;
  testId: string;
  /** 「조회 기준 전체 ›」 가 이 표의 「조회 정보」를 찾는 이름. */
  foldId: string;
}

/** 답의 SQL 항목 하나 — 실패한 항목은 실패 줄, 성공한 항목은 결과 표. 둘 다 아래에 「조회 정보」가 선다. */
export function ResultItem({ head, read, testId, foldId }: Props) {
  return (
    <div className="message-result-item">
      {head.error != null
        ? <FailedItem error={head.error} testId={testId} />
        : <MessageResult head={head} read={read} testId={testId} />}
      <DbInfoFold foldId={foldId} head={head} />
    </div>
  );
}

// quvi 항목의 error.code → 실패한 까닭의 종류. 실패 문구만으로는 둘 다 '실행하지 못했습니다' 라, 규칙이 막은 것과 문장이 Semantic
// Layer 밖을 짚은 것이 같은 까닭으로 읽힌다. 여기 없는 code(DB 오류·compile 실패 등)도 실패로 서고, 종류만 '실패' 로 뭉뚱그린다.
const FAILURE_KINDS: Record<string, StringKey> = {
  guard_rule_refused: 'chat_conversation.result.failure.guardRule',
  predicted_timeout: 'chat_conversation.result.failure.queryGuard',
  unknown_table: 'chat_conversation.result.failure.outsideSemanticLayer',
  unknown_column: 'chat_conversation.result.failure.outsideSemanticLayer',
  access_rejected: 'chat_conversation.result.failure.accessRule',
  access_column_denied: 'chat_conversation.result.failure.accessRule',
  statement_refused: 'chat_conversation.result.failure.statementRule',
  SQL_EXECUTION_ERROR: 'chat_conversation.result.failure.dbError',
};

/**
 * 실패 한 줄(`code: message`) → 종류와 엔진이 준 원문. 아는 code 만 떼어 종류로 읽는다 — 모르는 앞머리는 원문의 일부일 수 있다.
 */
export function failureOf(error: string): { failure: string; message: string } {
  const m = /^([A-Za-z_]*): ([\s\S]*)$/.exec(error);
  const known = m !== null && (m[1] === '' || FAILURE_KINDS[m[1]] !== undefined);
  const message = known ? m[2] : error;
  return {
    failure: t((m && FAILURE_KINDS[m[1]]) || 'chat_conversation.result.failure.other'),
    message: message.trim() === '' ? t('chat_conversation.result.failedItem') : message,
  };
}

function FailedItem({ error, testId }: { error: string; testId: string }) {
  const { failure, message } = failureOf(error);
  const title = t('chat_db.dbTableView.runFailed');
  return (
    <div className="message-result" data-testid={testId} data-state="error">
      <div className="db-view-error">
        <div className="db-view-error-title">{`${title} · ${failure}`}</div>
        <div className="db-view-error-message">{message}</div>
      </div>
    </div>
  );
}

type Body =
  | { kind: 'wait' }
  | { kind: 'empty'; text: string }
  | { kind: 'grid'; columns: GridColumn[]; rows: unknown[][]; more: boolean; next: number; totalRows: number | null };

function MessageResult({ head, read, testId }: Omit<Props, 'foldId'>) {
  const block = useRef<HTMLDivElement>(null);
  const total = head.rowCount;
  const [body, setBody] = useState<Body>(() => total === 0 ? { kind: 'empty', text: t('chat_conversation.messageResult.noRows') } : { kind: 'wait' });
  const [moreBusy, setMoreBusy] = useState(false);
  const [moreError, setMoreError] = useState('');
  const readRef = useRef(read);
  readRef.current = read;

  // 쪽의 열에는 형이 없다 — 머리가 든 형을 이름으로 짝지어 숫자 정렬·쉼표를 가른다.
  const gridOf = (page: TablePage) => toGridResult(
    (page.columns || []).map((c) => ({ ...c, column: c.name, type: head.columns.find((h) => h.name === c.name)?.type })),
    page.rows || [],
  );

  useEffect(() => {
    if (body.kind !== 'wait') return;
    const el = block.current;
    let live = true;
    const fill = async () => {
      let page: TablePage;
      try {
        page = await readRef.current(0);
      } catch (e) {
        // 데이터 서버의 거절은 쓴 그대로 보인다 — 무엇이 막았는지는 그 글이 말한다.
        if (live) {
          setBody({ kind: 'empty', text: e instanceof TableError && e.code === 'table.refused' ? e.message : t('chat_conversation.messageResult.loadFailed') });
        }
        return;
      }
      if (!live) return;
      const grid = gridOf(page);
      if (!grid.columns.length) {
        setBody({ kind: 'empty', text: t('chat_conversation.messageResult.noColumns') });
        return;
      }
      setBody({
        kind: 'grid', columns: grid.columns, rows: grid.rows, more: !!page.more,
        next: (page.offset ?? 0) + (page.rows || []).length, totalRows: page.rowCount ?? null,
      });
    };
    if (typeof IntersectionObserver === 'undefined' || !el) {
      void fill();
      return () => { live = false; };
    }
    const observer = new IntersectionObserver((entries) => {
      if (!entries.some((entry) => entry.isIntersecting)) return;
      observer.disconnect();
      void fill();
    });
    observer.observe(el);
    return () => {
      live = false;
      observer.disconnect();
    };
    // 첫 쪽은 한 번만 받는다 — 기다리는 동안에만 지켜본다.
  }, [body.kind]);

  async function readMore() {
    if (body.kind !== 'grid') return;
    setMoreBusy(true);
    setMoreError('');
    try {
      const page = await read(body.next);
      const grid = gridOf(page);
      setBody({
        ...body, rows: [...body.rows, ...grid.rows], more: !!page.more,
        next: (page.offset ?? body.next) + (page.rows || []).length, totalRows: page.rowCount ?? body.totalRows,
      });
    } catch (e) {
      setMoreError(e instanceof TableError && e.code === 'table.refused' ? e.message : t('chat_conversation.messageResult.loadFailed'));
    } finally {
      setMoreBusy(false);
    }
  }

  // 소스가 앞 행만 준 항목은 받은 행 수라 "이상" 을 붙인다 — 전체 행 수로 읽히지 않게.
  const more = head.more === true;
  let count = total === undefined || total === 0 ? ''
    : tn(more ? 'chat_conversation.messageResult.rowsMore' : 'chat_conversation.messageResult.rows', total.toLocaleString());
  if (body.kind === 'grid') {
    const shown = body.rows.length;
    const all = body.totalRows ?? total ?? shown;
    // 쪽의 more 는 "이 쪽 뒤에 행이 있다" 라 잘린 항목인지는 답의 항목이 말한다.
    if (all > shown) {
      count = tn(more ? 'chat_conversation.messageResult.rowsShownMore' : 'chat_conversation.messageResult.rowsShown',
        all.toLocaleString(), shown.toLocaleString());
    }
  }

  return (
    <>
      <div ref={block} className="message-result" data-testid={testId}>
        <div className="message-result-body">
          {body.kind === 'wait' && <div className="message-result-empty"><Loading /></div>}
          {body.kind === 'empty' && <div className="message-result-empty">{body.text}</div>}
          {body.kind === 'grid' && <DbGrid columns={body.columns} rows={body.rows} />}
        </div>
        <div className="message-result-foot">
          <div className="message-result-count" title={t('table.asViewer')}>{count}</div>
        </div>
      </div>
      {moreError && <Alert tone="error" compact>{moreError}</Alert>}
      {body.kind === 'grid' && body.more && (
        <div className="message-result-actions">
          <Button variant="dark" size="sm" busy={moreBusy} onClick={readMore}>{t('part.showMore')}</Button>
        </div>
      )}
    </>
  );
}
