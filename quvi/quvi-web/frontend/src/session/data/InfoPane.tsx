// web_quvi chat-js/chat/db-info-pane.js 를 옮긴 것 — 「조회 정보」의 칸(적용된 권한·조회 기준·SQL)이 함께 쓰는 틀과 조각. 칸들은
// 같은 CSS class 를 일부러 나눠 쓴다 — 칸의 틀(`qb-details` · `qb-summary` · `qb-caret` · `qb-title`)을 바꿀 때는 여기 한 곳만 고친다.
import { Fragment, type ReactNode } from 'react';
import { ICONS } from '@vendor/chat-js/chat/icons.js';
import { t, type StringKey } from '../../i18n';
import { cx } from '../../components/cx';

interface PaneProps {
  /** `qb`, 근거 줄 모양을 쓰는 칸은 `qb ev`. */
  className?: string;
  label: string;
  title: string;
  summaryParts?: ReactNode[];
  /** 탭으로 골라지지 않은 칸. */
  off?: boolean;
  children: ReactNode;
}

export function Pane({ className = 'qb', label, title, summaryParts = [], off, children }: PaneProps) {
  return (
    <section className={cx(className, off && 'is-pane-off')} aria-label={label}>
      {/* 접고 펴는 것은 「조회 정보」(DbInfoFold)가 정한다 — 칸은 탭으로 골라졌을 때 늘 펼쳐 보인다. */}
      <details className="qb-details" open>
        <summary className="qb-summary">
          <span className="qb-caret" dangerouslySetInnerHTML={{ __html: ICONS.chevronRight }} />
          <span className="qb-title">{title}</span>
          {summaryParts.map((part, i) => <Fragment key={i}>{part}</Fragment>)}
        </summary>
        {children}
      </details>
    </section>
  );
}

/** 요약 줄 조각 사이에 가운뎃점을 끼운다. */
export function withDots(parts: ReactNode[]): ReactNode[] {
  return parts.flatMap((p, i) => i > 0 ? [<span key={`dot-${i}`} className="ev-dot">·</span>, p] : [p]);
}

/** 상태 칩 — 앞의 점과 이름. kind 는 `ev-st--{kind}` 색을 고른다. */
export function Status({ kind, label }: { kind: string; label: string }) {
  return <span className={`ev-st ev-st--${kind}`}><i />{label}</span>;
}

/**
 * 문구 속 `{0}` 자리에 node 를 세운다 — 값의 앞뒤 어느 쪽에 말이 붙는지는 언어마다 다르다. partOf 는 말 조각을 node 로 바꾸고,
 * null 을 돌려주면 그 조각은 빠진다.
 */
export function phrase(key: StringKey, node: ReactNode, partOf: (part: string) => ReactNode | null = (part) => part): ReactNode[] {
  const out: ReactNode[] = [];
  t(key).split('{0}').forEach((part, i) => {
    if (i > 0) out.push(<Fragment key={`v${i}`}>{node}</Fragment>);
    const piece = part ? partOf(part) : null;
    if (piece) out.push(<Fragment key={`p${i}`}>{piece}</Fragment>);
  });
  return out;
}
