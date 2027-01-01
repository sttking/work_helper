import { Fragment, useId, useRef } from 'react';
import type { HTMLAttributes, ReactNode } from 'react';
import { t } from '../i18n';
import { Button } from './Button';
import { cx } from './cx';
import { Modal } from './Modal';
import { StatusBadge } from './StatusBadge';

const PRINTING = 'integration-guide-printing';
const PRINTING_MODAL = 'integration-guide-modal--printing';

export interface IntegrationGuideSection {
  /** Unique within the guide; the contents link points at it. */
  id: string;
  title: string;
  content: ReactNode;
}

interface Props {
  open: boolean;
  onClose: () => void;
  title: ReactNode;
  lead?: ReactNode;
  sections: IntegrationGuideSection[];
  /** Drawn in place instead of over the page — for a specimen page. */
  inline?: boolean;
}

/**
 * A long how-to opened from the operations screen that does that job. Its reader usually has no quvi account, so the
 * operator prints it or saves it as PDF — printing leaves only this window on paper.
 */
export function IntegrationGuide({ open, onClose, title, lead, sections, inline }: Props) {
  const prefix = useId();
  const bodyRef = useRef<HTMLDivElement>(null);
  const anchor = (id: string) => `${prefix}-${id}`;

  // The contents move only inside the window — changing the address's #fragment would mix with the screen's own state.
  const jump = (id: string) => {
    const root = bodyRef.current;
    const section = root && Array.from(root.querySelectorAll<HTMLElement>('[data-guide-section]')).find((s) => s.id === anchor(id));
    section?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  };

  const print = () => {
    const overlay = bodyRef.current?.closest('.modal');
    if (!overlay) return;
    const root = document.documentElement;
    root.classList.add(PRINTING);
    overlay.classList.add(PRINTING_MODAL);
    window.addEventListener('afterprint', () => {
      root.classList.remove(PRINTING);
      overlay.classList.remove(PRINTING_MODAL);
    }, { once: true });
    window.print();
  };

  return (
    <Modal open={open} onClose={onClose} title={title} scroll size="xl" inline={inline}
      footerLeft={<Button variant="dark" size="sm" onClick={print}>{t('part.integrationGuide.print')}</Button>}
      footer={<Button variant="primary" size="sm" onClick={onClose}>{t('part.close')}</Button>}>
      <div className="integration-guide" ref={bodyRef}>
        <nav className="integration-guide__toc" aria-label={t('part.integrationGuide.toc')}>
          {sections.map((s) => (
            <a key={s.id} href={`#${anchor(s.id)}`} onClick={(e) => { e.preventDefault(); jump(s.id); }}>{s.title}</a>
          ))}
        </nav>
        <div className="integration-guide__body">
          {lead !== undefined && <p className="integration-guide__lead">{lead}</p>}
          {sections.map((s) => (
            <section key={s.id} className="integration-guide__section" id={anchor(s.id)} data-guide-section>
              <h3 className="integration-guide__title">{s.title}</h3>
              {s.content}
            </section>
          ))}
        </div>
      </div>
    </Modal>
  );
}

export function IntegrationGuideSubtitle({ className, ...rest }: HTMLAttributes<HTMLHeadingElement>) {
  return <h4 className={cx('integration-guide__subtitle', className)} {...rest} />;
}

/** `check` is a list the reader ticks off on paper. */
export function IntegrationGuideList({ ordered, check, items }: { ordered?: boolean; check?: boolean; items: ReactNode[] }) {
  const cls = cx('integration-guide__list', ordered && 'integration-guide__list--ordered', check && 'integration-guide__list--check');
  const lis = items.map((item, i) => <li key={i}>{item}</li>);
  return ordered ? <ol className={cls}>{lis}</ol> : <ul className={cls}>{lis}</ul>;
}

/** Code the reader copies as written (headers, JSON, env vars) — not translated. */
export function IntegrationGuideCode({ children }: { children: string }) {
  return <pre className="code-preview code-preview--block integration-guide__code">{children}</pre>;
}

/** This deployment's value(s) for the reader to copy, each as code. */
export function IntegrationGuideValue({ label, values }: { label: ReactNode; values?: string | string[] | null }) {
  return (
    <div className="integration-guide__value">
      <span className="integration-guide__fill-label">{label}</span>
      <IntegrationGuideFill values={values} />
    </div>
  );
}

// A missing value says so — an empty slot reads as "the value is empty" and gets copied into the other system as that.
export function IntegrationGuideFill({ values }: { values?: string | string[] | null }) {
  const list = Array.isArray(values) ? values : values ? [values] : [];
  return (
    <span className="integration-guide__fill">
      {list.length ? list.map((v, i) => <code key={i}>{v}</code>) : t('part.integrationGuide.unknown')}
    </span>
  );
}

export interface IntegrationGuideStateRow { on: boolean; text: ReactNode }

/** What is switched on in this deployment now — `rows` null or empty means it could not be read. */
export function IntegrationGuideState({ rows }: { rows?: IntegrationGuideStateRow[] | null }) {
  return (
    <div className="integration-guide__state">
      {rows && rows.length
        ? rows.map((r, i) => (
          <Fragment key={i}>
            <StatusBadge tone={r.on ? 'success' : 'neutral'}>{t(r.on ? 'part.integrationGuide.on' : 'part.integrationGuide.off')}</StatusBadge>
            <span>{r.text}</span>
          </Fragment>
        ))
        : t('part.integrationGuide.unknown')}
    </div>
  );
}
