// web_quvi chat-js/chat/db-info-fold.js 를 옮긴 것 — 「조회 정보」. 적용된 권한·조회 기준·SQL 칸을 접이식 하나에 탭으로 묶는다. 칸이
// 각자 한 줄씩 세로로 쌓이면 결과표가 아래로 밀린다. 보이는 칸만 탭으로 서고, 보이는 칸이 없으면 줄 자체가 없다.
//
// 접힌 채로도 보여야 하는 것: 「조회 기준」의 부분 결과 딱지. 접어서 가려진 부분 표시는 조용한 오독이다.
import '@vendor/chat-css/vendor/github-dark.min.css';
import { useEffect, useId, useRef, useState } from 'react';
import { ICONS } from '@vendor/chat-js/chat/icons.js';
import { t, type StringKey } from '../../i18n';
import { loadMarkdown } from '../answer/vendor';
import type { TableHead } from '../types';
import { AppliedAccessPane, appliedRules } from './AppliedAccess';
import { hasContent } from './breakdown';
import { Pane } from './InfoPane';
import { PartialBadge, QueryBreakdownPane } from './QueryBreakdown';

type PaneId = 'dbAppliedAccess' | 'dbQueryBreakdown' | 'dbSql';

const LABELS: Record<PaneId, StringKey> = {
  dbAppliedAccess: 'chat_db.access.title',
  dbQueryBreakdown: 'chat_db.qb.title',
  dbSql: 'data.info.sql',
};

/** 사람이 펼쳐 두었나. 표마다 접힘으로 되돌리면 매번 다시 펼쳐야 한다 — 페이지 수명 동안 기억한다. */
let remembered = false;

const REVEAL = 'quvi:reveal-breakdown';

/** 「조회 기준 전체 ›」 — 그 표의 「조회 정보」를 펼치고 「조회 기준」 칸을 고른다. */
export function revealBreakdown(foldId: string): void {
  window.dispatchEvent(new CustomEvent(REVEAL, { detail: foldId }));
}

export function DbInfoFold({ foldId, head }: { foldId: string; head: TableHead }) {
  const [open, setOpen] = useState(remembered);
  const [active, setActive] = useState<PaneId | null>(null);
  const root = useRef<HTMLElement>(null);
  const bodyId = useId();
  const rules = appliedRules(head.accessRules);
  const breakdown = hasContent(head.queryBreakdown) ? head.queryBreakdown : null;
  const sql = head.sql || '';
  const shown: PaneId[] = [
    ...(rules.length ? ['dbAppliedAccess' as const] : []),
    ...(breakdown ? ['dbQueryBreakdown' as const] : []),
    ...(sql ? ['dbSql' as const] : []),
  ];
  const hasBreakdown = breakdown !== null;

  useEffect(() => {
    const onReveal = (e: Event) => {
      if ((e as CustomEvent<string>).detail !== foldId) return;
      remembered = true;
      setOpen(true);
      // 서지 않는 칸이면 고르지 않는다.
      if (hasBreakdown) setActive('dbQueryBreakdown');
      root.current?.scrollIntoView?.({ block: 'nearest' });
    };
    window.addEventListener(REVEAL, onReveal);
    return () => window.removeEventListener(REVEAL, onReveal);
  }, [foldId, hasBreakdown]);

  if (!shown.length) return null;
  const current = active !== null && shown.includes(active) ? active : shown[0];

  return (
    <section ref={root} className={open ? 'db-info-fold is-open' : 'db-info-fold'} data-testid={`info-${foldId}`}>
      <button type="button" data-looks="keeps" className="db-info-fold-head" aria-expanded={open} aria-controls={bodyId}
        onClick={() => { remembered = !open; setOpen(!open); }}>
        <span className="qb-caret" dangerouslySetInnerHTML={{ __html: ICONS.chevronRight }} />
        <span className="qb-title">{t('chat_page.data.info')}</span>
        <span className="qb-digest">{shown.map((p) => t(LABELS[p])).join(' · ')}</span>
        {/* 부분 결과 딱지를 접힌 머리 줄에 비춘다 — 「조회 기준」 칸이 안 보이는 탭에 있어도 읽힌다. */}
        {breakdown?.partial && <PartialBadge />}
      </button>
      <div className="db-info-fold-body" id={bodyId} hidden={!open}>
        {/* 칸이 하나뿐이면 탭을 세우지 않는다 — 고를 것이 없다. */}
        <div className="db-info-fold-tabs" role="tablist" hidden={shown.length < 2}>
          {shown.map((p) => (
            <button key={p} type="button" className={p === current ? 'db-info-fold-tab on' : 'db-info-fold-tab'} role="tab"
              aria-selected={p === current} onClick={() => setActive(p)}>
              {t(LABELS[p])}
            </button>
          ))}
        </div>
        <AppliedAccessPane rules={rules} off={current !== 'dbAppliedAccess'} />
        {breakdown && <QueryBreakdownPane breakdown={breakdown} sqlShown={sql !== ''} off={current !== 'dbQueryBreakdown'} />}
        {sql && <SqlPane sql={sql} off={current !== 'dbSql'} />}
      </div>
    </section>
  );
}

/** 데이터 에이전트가 쓴 문장을 읽기 전용으로 — 강조는 답 글과 같은 hljs 이고, 실리기 전에는 글자로 선다. */
function SqlPane({ sql, off }: { sql: string; off: boolean }) {
  const [html, setHtml] = useState<string | null>(null);
  useEffect(() => {
    let live = true;
    setHtml(null);
    loadMarkdown().then(() => {
      const hljs = (window as unknown as { hljs?: { highlight(code: string, o: { language: string }): { value: string } } }).hljs;
      if (!live || hljs === undefined) return;
      try {
        setHtml(hljs.highlight(sql, { language: 'sql' }).value);
      } catch {
        // 강조하지 못하면 글자로 둔다.
      }
    }, () => undefined);
    return () => { live = false; };
  }, [sql]);
  return (
    <Pane label={t('data.info.sql')} title={t('data.info.sql')} off={off}>
      <div className="qb-body">
        <pre className="qb-sql">
          {html === null
            ? <code className="hljs language-sql">{sql}</code>
            : <code className="hljs language-sql" dangerouslySetInnerHTML={{ __html: html }} />}
        </pre>
      </div>
    </Pane>
  );
}
