import { useRef, useState, type KeyboardEvent } from 'react';
import { t } from '../i18n';
import { cx } from './cx';

const SPLIT = /[\s,;]+/;

/** Drops blanks and case-insensitive repeats, keeping the first spelling. */
function unique(values: string[]): string[] {
  const seen = new Set<string>();
  return values.map((v) => v.trim()).filter((v) => {
    const k = v.toLowerCase();
    if (!v || seen.has(k)) return false;
    seen.add(k);
    return true;
  });
}

interface Props {
  value: string[];
  onChange: (next: string[]) => void;
  /** Goes on the text input, so a `<label htmlFor>` lands the caret in the box. */
  id?: string;
  placeholder?: string;
  disabled?: boolean;
  className?: string;
}

/** Short typed values (mail addresses) stacked as chips — typed values, so not `.pill`. Enter, comma, semicolon, space and blur add. */
export function TagsInput({ value, onChange, id, placeholder, disabled, className }: Props) {
  const [draft, setDraft] = useState('');
  const input = useRef<HTMLInputElement>(null);

  const add = (parts: string[]) => {
    const next = unique([...value, ...parts]);
    if (next.length !== value.length) onChange(next);
  };
  const commit = () => {
    if (draft.trim() === '') return;
    add(draft.split(SPLIT));
    setDraft('');
  };

  const onKeyDown = (ev: KeyboardEvent<HTMLInputElement>) => {
    // Enter while composing (Korean IME) only settles the syllable — taking it would cut the word and submit a form.
    if (ev.nativeEvent.isComposing) return;
    if ((ev.key === 'Enter' || ev.key === ',' || ev.key === ';') && draft.trim() !== '') {
      // An empty box's Enter still submits the form around it.
      ev.preventDefault();
      commit();
    } else if (ev.key === 'Backspace' && draft === '' && value.length > 0) {
      onChange(value.slice(0, -1));
    }
  };

  return (
    <div className={cx('form__tags', disabled && 'form__tags--disabled', className)}>
      <div className="form__tags-box" onClick={() => input.current?.focus()}>
        {value.map((tag) => (
          <span key={tag} className="form__tag">
            <span className="form__tag-text" title={tag}>{tag}</span>
            {!disabled && (
              <button type="button" className="form__tag-remove" aria-label={t('part.tags.remove', { value: tag })}
                onClick={(e) => { e.stopPropagation(); onChange(value.filter((v) => v !== tag)); input.current?.focus(); }}>
                &times;
              </button>
            )}
          </span>
        ))}
        <input ref={input} id={id} type="text" className="form__tags-input" autoComplete="off" placeholder={placeholder}
          disabled={disabled} value={draft} onChange={(e) => setDraft(e.target.value)} onKeyDown={onKeyDown} onBlur={commit}
          onPaste={(e) => {
            const text = e.clipboardData.getData('text');
            if (!SPLIT.test(text.trim())) return;
            e.preventDefault();
            add((draft + text).split(SPLIT));
            setDraft('');
          }} />
      </div>
    </div>
  );
}
