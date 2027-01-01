import type { HTMLAttributes } from 'react';
import { cx } from './cx';

interface Props extends HTMLAttributes<HTMLElement> {
  /** `block` is a scrolling box for long text; without it the value sits inline in a line of text. */
  block?: boolean;
  /** In a place whose parent scrolls (a modal body) — no 200px box of its own. */
  fill?: boolean;
  resizable?: boolean;
  diff?: 'old' | 'new';
  /** A value a person copies or types elsewhere — body size, one click selects all of it. */
  value?: boolean;
  /** One line cut with … — the full text goes into `title`. */
  clip?: boolean;
}

export function CodePreview({ block, fill, resizable, diff, value, clip, className, title, children, ...rest }: Props) {
  const cls = cx('code-preview', block ? 'code-preview--block' : 'code-preview--inline', fill && 'code-preview--fill',
    resizable && 'code-preview--resizable', diff && `code-preview--diff-${diff}`, value && 'code-preview--value', clip && 'code-preview--clip', className);
  const full = title ?? (clip && typeof children === 'string' ? children : undefined);
  return block
    ? <pre className={cls} title={full} {...rest}>{children}</pre>
    : <code className={cls} title={full} {...rest}>{children}</code>;
}
