import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import { t } from '../i18n';
import { Avatar } from '../shell/avatar';
import { cx } from './cx';
import { ON_TOP, useOnTop } from './onTop';

const FIND_AFTER_MS = 200;

export interface PickedPerson {
  id: string;
  name: string;
}

interface Props {
  value: PickedPerson[];
  onChange: (next: PickedPerson[]) => void;
  /** 이름의 한 부분으로 사람을 찾는다. 이미 고른 사람은 이 부품이 뺀다. */
  find: (words: string) => Promise<PickedPerson[]>;
  id?: string;
  placeholder?: string;
  disabled?: boolean;
  autoFocus?: boolean;
  /** 화면의 첫 칸으로 홀로 설 때 — 둥글고 큰 상자다. */
  large?: boolean;
}

const sharedNames = (people: PickedPerson[]) => people.filter((p, i) => people.some((q, j) => j !== i && q.id !== p.id && q.name === p.name)).map((p) => p.name);

/** 계정 id — 좁으면 `@` 앞이 먼저 줄어 뒤가 남는다. 이름이 곧 id 인 계정에는 되풀이하지 않는다. */
function Address({ person }: { person: PickedPerson }) {
  if (person.id === person.name) return null;
  const cut = person.id.lastIndexOf('@');
  return (
    <span className="form__people-address" title={person.id}>
      <span className="form__people-local">{cut < 0 ? person.id : person.id.slice(0, cut)}</span>
      {cut >= 0 && <span className="form__people-domain">{person.id.slice(cut)}</span>}
    </span>
  );
}

/** People picked by name — typing drops the candidates below; Enter or a press takes one, Backspace in the empty box drops the last. */
export function PeopleInput({ value, onChange, find, id, placeholder, disabled, autoFocus, large }: Props) {
  const [draft, setDraft] = useState('');
  const [found, setFound] = useState<{ words: string; people: PickedPerson[] } | null>(null);
  const [at, setAt] = useState(0);
  // 찾은 목록에서 본 같은 이름들 — 하나만 골라도 그 이름표가 어느 계정인지 말해야 한다.
  const [namesakes, setNamesakes] = useState<string[]>([]);
  const input = useRef<HTMLInputElement>(null);
  const box = useRef<HTMLDivElement>(null);
  const list = useRef<HTMLUListElement>(null);
  const listId = useId();
  const latest = useRef(find);
  latest.current = find;

  const words = draft.trim();
  useEffect(() => {
    if (words === '') return;
    let live = true;
    const timer = setTimeout(() => {
      latest.current(words).then(
        (people) => {
          if (!live) return;
          setFound({ words, people });
          setAt(0);
          setNamesakes((seen) => [...new Set([...seen, ...sharedNames(people)])]);
        },
        () => { if (live) setFound({ words, people: [] }); },
      );
    }, FIND_AFTER_MS);
    return () => {
      live = false;
      clearTimeout(timer);
    };
  }, [words]);

  const chosen = new Set(value.map((p) => p.id));
  const shared = new Set([...namesakes, ...sharedNames(value)]);
  // 다음 답이 올 때까지 앞의 후보를 그대로 둔다 — 글자마다 목록이 깜빡이지 않게.
  const options = words === '' || found === null ? [] : found.people.filter((p) => !chosen.has(p.id));
  const open = words !== '' && found !== null;
  const nobody = open && options.length === 0 && found.words === words;

  useOnTop({ open: options.length > 0 || nobody, anchor: box, list, start: true, gap: 8, fill: true, onAway: () => setFound(null) });

  const take = (person: PickedPerson) => {
    onChange([...value, person]);
    setDraft('');
    setFound(null);
    input.current?.focus();
  };

  const onKeyDown = (ev: KeyboardEvent<HTMLInputElement>) => {
    // Enter while composing (Korean IME) only settles the syllable.
    if (ev.nativeEvent.isComposing || ev.keyCode === 229) return;
    if (ev.key === 'Backspace' && draft === '' && value.length > 0) {
      onChange(value.slice(0, -1));
    } else if (ev.key === 'Escape' && draft !== '') {
      ev.preventDefault();
      setDraft('');
    } else if (ev.key === 'Enter' && words !== '') {
      // 찾는 중의 Enter 가 둘레의 form 을 보내지 않는다. 옛 후보는 고르지 않는다.
      ev.preventDefault();
      if (options.length > 0 && found?.words === words) take(options[Math.min(at, options.length - 1)]);
    } else if ((ev.key === 'ArrowDown' || ev.key === 'ArrowUp') && options.length > 0) {
      ev.preventDefault();
      setAt((i) => (i + (ev.key === 'ArrowDown' ? 1 : -1) + options.length) % options.length);
    }
  };

  return (
    <div className={cx('form__tags form__people', large && 'form__people--large', disabled && 'form__tags--disabled')}>
      <div ref={box} className="form__tags-box" onClick={() => input.current?.focus()}>
        {value.map((person) => (
          <span key={person.id} className="form__tag form__person">
            <Avatar id={person.id} name={person.name} size="sm" />
            <span className="form__tag-text" title={person.id}>{person.name}</span>
            {shared.has(person.name) && <>{' '}<Address person={person} /></>}
            {!disabled && (
              <button type="button" className="form__tag-remove" aria-label={t('part.tags.remove', { value: shared.has(person.name) ? `${person.name} ${person.id}` : person.name })}
                onClick={(e) => { e.stopPropagation(); onChange(value.filter((p) => p.id !== person.id)); input.current?.focus(); }}>
                &times;
              </button>
            )}
          </span>
        ))}
        <input ref={input} id={id} type="text" className="form__tags-input" autoComplete="off" autoFocus={autoFocus} disabled={disabled}
          placeholder={value.length === 0 ? placeholder : undefined} value={draft} role="combobox" aria-expanded={options.length > 0}
          aria-controls={listId} aria-autocomplete="list"
          aria-activedescendant={options.length > 0 ? `${listId}-${Math.min(at, options.length - 1)}` : undefined}
          onChange={(e) => setDraft(e.target.value)} onKeyDown={onKeyDown} onBlur={() => setDraft('')} />
      </div>
      {(options.length > 0 || nobody) && (
        <ul ref={list} className="form__people-list" id={listId} role="listbox" popover={ON_TOP} aria-label={t('part.people.found')}>
          {options.map((person, i) => (
            <li key={person.id} id={`${listId}-${i}`} role="option" aria-selected={i === at} className="form__people-option"
              // 누르는 동안 칸이 포커스를 잃으면 후보가 먼저 사라진다.
              onMouseDown={(e) => { e.preventDefault(); take(person); }} onMouseEnter={() => setAt(i)}>
              <Avatar id={person.id} name={person.name} />
              <span className="form__people-who">
                <span className="form__people-name">{person.name}</span>{' '}
                <Address person={person} />
              </span>
            </li>
          ))}
          {nobody && <li className="form__people-none" role="presentation">{t('part.people.none')}</li>}
        </ul>
      )}
    </div>
  );
}
