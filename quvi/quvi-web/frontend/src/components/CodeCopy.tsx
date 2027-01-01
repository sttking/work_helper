import { useEffect, useRef, useState, type HTMLAttributes, type MouseEvent } from 'react';
import { t } from '../i18n';
import { CodePreview } from './CodePreview';
import { cx } from './cx';
import { Icon } from './Icon';
import { showAlert } from './Toast';

const DONE_MS = 1500;

interface BarProps extends HTMLAttributes<HTMLDivElement> {
  /** Shown at the left in mono; empty leaves the place blank. */
  lang?: string;
  /** What is copied. Without it, the text of the box right after the bar (`innerText`, so highlighted lines keep their breaks). */
  text?: string;
  /** What the button is called, when it copies something other than the box as it stands. */
  label?: string;
  onCopied?: () => void;
}

/** The [language · copy] bar. Must stand right before its `<pre>` — the two are drawn as one box by the sibling rule. */
export function CodeCopyBar({ lang, text, label = t('part.copy'), onCopied, className, ...rest }: BarProps) {
  const ref = useRef<HTMLDivElement>(null);
  const [done, setDone] = useState(false);
  const timer = useRef<ReturnType<typeof setTimeout>>(undefined);
  useEffect(() => () => clearTimeout(timer.current), []);

  function copy(e: MouseEvent) {
    // The box may sit inside an expanding row or a card head — the press must not reach their click.
    e.stopPropagation();
    const box = ref.current?.nextElementSibling as HTMLElement | null;
    const value = text ?? (box?.innerText ?? box?.textContent ?? '').replace(/\n$/, '');
    copyText(value).then(() => {
      setDone(true);
      onCopied?.();
      clearTimeout(timer.current);
      timer.current = setTimeout(() => setDone(false), DONE_MS);
    }, () => showAlert(t('part.copyFailed'), 'error'));
  }

  return (
    <div ref={ref} className={cx('code-copy-bar', className)} {...rest}>
      <span className="code-copy-bar__lang">{lang ?? ''}</span>
      <button type="button" className={cx('code-copy-bar__btn', done && 'code-copy-bar__btn--done')} title={label} aria-label={label}
        onClick={copy}>
        <Icon name={done ? 'check' : 'copy'} />
      </button>
    </div>
  );
}

interface Props extends HTMLAttributes<HTMLElement> {
  lang?: string;
  children: string;
  fill?: boolean;
  resizable?: boolean;
  onCopied?: () => void;
}

/** A `CodePreview` block with its copy bar — the common case of a copyable SQL·JSON·log box. */
export function CodeCopy({ lang, children, onCopied, ...rest }: Props) {
  return (
    <>
      <CodeCopyBar lang={lang} text={children} onCopied={onCopied} />
      <CodePreview block {...rest}>{children}</CodePreview>
    </>
  );
}

// navigator.clipboard exists only on HTTPS (and localhost) — elsewhere it falls back to execCommand.
export function copyText(text: string): Promise<void> {
  if (navigator.clipboard?.writeText) return navigator.clipboard.writeText(text);
  const area = document.createElement('textarea');
  area.value = text;
  area.style.position = 'fixed';
  area.style.opacity = '0';
  document.body.appendChild(area);
  area.select();
  const ok = document.execCommand('copy');
  area.remove();
  return ok ? Promise.resolve() : Promise.reject(new Error('execCommand copy failed'));
}
