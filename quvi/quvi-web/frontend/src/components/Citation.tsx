import type { AnchorHTMLAttributes, HTMLAttributes } from 'react';
import { t } from '../i18n';
import { cx } from './cx';
import { showAlert } from './Toast';

/** Table and column citations take the default colour; the rest have their own. */
export type CitationKind = 'table' | 'column' | 'expr' | 'join' | 'context';

interface Props extends AnchorHTMLAttributes<HTMLAnchorElement> {
  kind?: CitationKind;
  /** `broken` — nothing by that name; `inactive` — it exists but is off the query surface. */
  state?: 'broken' | 'inactive';
  /** Judged to point at nothing: struck through and not a link. */
  struck?: boolean;
  /** Why it is broken or inactive — the hover label. */
  tooltip?: string;
}

/** A `[[name]]` citation. A link when it has `href`; without one (unresolved, struck) it is a span. */
export function Citation({ kind, state, struck, tooltip, href, className, children, ...rest }: Props) {
  const cls = cx('cite', kind && `cite--${kind}`, state && `cite--${state}`, struck && 'cite--struck', className);
  if (href && !struck) return <a className={cls} href={href} data-tooltip={tooltip} {...rest}>{children}</a>;
  return <span className={cls} data-tooltip={tooltip} {...(rest as HTMLAttributes<HTMLSpanElement>)}>{children}</span>;
}

export interface CitationWarning {
  kind: 'UNCITED' | 'MEMORY' | 'INACTIVE' | 'BROKEN' | string;
  text: string;
  suggestions?: string[];
}

const SHOWN = 5;
const SUGGESTIONS = 3;
// A toast with something to read — the default closes before it is read through.
const WARNING_MS = 12000;

function line(w: CitationWarning): string {
  switch (w.kind) {
    case 'UNCITED':
      return t('part.citationWarning.uncited', {
        text: w.text, suggestion: (w.suggestions ?? []).slice(0, SUGGESTIONS).join(' / ') || `[[${w.text}]]`,
      });
    case 'MEMORY': return t('part.citationWarning.memory', { text: w.text });
    case 'INACTIVE': return t('part.citationWarning.inactive', { text: w.text });
    default: return t('part.citationWarning.broken', { text: w.text });
  }
}

/** The save response's citation warnings as one sentence; empty when there are none. */
export function citationWarningText(saved: { descriptionWarnings?: CitationWarning[] | null } | null | undefined): string {
  const warnings = saved?.descriptionWarnings ?? [];
  if (warnings.length === 0) return '';
  const lines = warnings.slice(0, SHOWN).map(line);
  if (warnings.length > SHOWN) lines.push(t('part.citationWarning.more', { count: warnings.length - SHOWN }));
  return t('part.citationWarning.head', { count: warnings.length, lines: lines.join(' · ') });
}

/** The save already happened — `message` says so, and any citation warnings follow it in one warning toast. */
export function announceSave(saved: Parameters<typeof citationWarningText>[0], message: string): void {
  const warning = citationWarningText(saved);
  if (warning) showAlert(`${message} ${warning}`, 'warning', WARNING_MS);
  else showAlert(message, 'success');
}
