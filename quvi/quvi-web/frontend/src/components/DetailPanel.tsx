import type { HTMLAttributes, ReactNode, TextareaHTMLAttributes } from 'react';
import { cx } from './cx';

interface PanelProps extends Omit<HTMLAttributes<HTMLDivElement>, 'title'> {
  title?: ReactNode;
}

/** One section of an item's detail — a bordered block with a heading; sections stack down the page. */
export function DetailPanel({ title, className, children, ...rest }: PanelProps) {
  return (
    <div className={cx('voc-detail-section', className)} {...rest}>
      {title !== undefined && <h2>{title}</h2>}
      {children}
    </div>
  );
}

/** Label-over-value cells that flow into as many columns as fit. */
export function DetailMeta({ items, className }: { items: Array<{ label: ReactNode; value: ReactNode }>; className?: string }) {
  return (
    <div className={cx('voc-detail-meta', className)}>
      {items.map((item, i) => (
        <div key={i} className="voc-detail-meta-row">
          <span className="voc-detail-meta-label">{item.label}</span>
          <span className="voc-detail-meta-value">{item.value}</span>
        </div>
      ))}
    </div>
  );
}

/** A body of text kept as written (line breaks, spacing); `empty` draws the placeholder look for "nothing here". */
export function DetailText({ empty, className, ...rest }: HTMLAttributes<HTMLDivElement> & { empty?: boolean }) {
  return <div className={cx('voc-detail-text', empty && 'voc-detail-text--empty', className)} {...rest} />;
}

export interface ThreadEntry {
  /** The operator's lines stand in a brand-tinted box; the other side's in a plain one. */
  operator?: boolean;
  who: ReactNode;
  when: ReactNode;
  body: ReactNode;
}

export function DetailThread({ entries }: { entries: ThreadEntry[] }) {
  return (
    <ol className="voc-thread">
      {entries.map((e, i) => (
        <li key={i} className={cx('voc-thread-entry', e.operator && 'voc-thread-entry--operator')}>
          <div className="voc-thread-entry-head"><strong>{e.who}</strong><span>{e.when}</span></div>
          <div className="voc-detail-text">{e.body}</div>
        </li>
      ))}
    </ol>
  );
}

interface AnswerProps extends TextareaHTMLAttributes<HTMLTextAreaElement> {
  short?: boolean;
  /** The send button(s), at the right end. */
  actions: ReactNode;
}

/** A reply box under the thread. */
export function DetailAnswer({ short, actions, className, ...rest }: AnswerProps) {
  return (
    <div className="voc-answer-form">
      <textarea className={cx('voc-answer-textarea', short && 'voc-answer-textarea--short', className)} {...rest} />
      <div className="voc-answer-actions">{actions}</div>
    </div>
  );
}
