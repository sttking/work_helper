import { useId, useState } from 'react';
import type { KeyboardEvent } from 'react';
import { useHoldsUnsent } from '../desktop/unsent';
import { t } from '../i18n';
import { Button } from './Button';
import { isHeld, isHeldOff } from './heldPick';
import { cx } from './cx';

export interface AskQuestionOption {
  label: string;
  description?: string;
  /** Text to read before picking (a draft in full) — drawn as plain text under the tile, line breaks kept. */
  preview?: string;
  /** Hard to undo — the tile wears the danger colour before it is picked. */
  danger?: boolean;
}

export interface AskQuestionItem {
  /** One word naming what is asked; also prefixes this question's line in a multi-question answer. Empty when the agent gave none. */
  header: string;
  question: string;
  /** None means a free-text question. */
  options?: AskQuestionOption[];
  multiSelect?: boolean;
}

export interface AskQuestionPick {
  labels: string[];
  other: string;
}

function answerOf(pick: AskQuestionPick): string {
  const other = pick.other.trim();
  return (other ? [...pick.labels, other] : pick.labels).join(', ');
}

/**
 * The one text the answer goes back as — the server takes it as if the person had typed it. One question: the picked labels
 * (comma-joined) and the typed words. Several: one `header: answer` line each.
 */
export function answerText(questions: AskQuestionItem[], picks: AskQuestionPick[]): string {
  if (questions.length === 1) return answerOf(picks[0]);
  return questions.map((q, i) => `${q.header}: ${answerOf(picks[i])}`).join('\n');
}

interface Props {
  questions: AskQuestionItem[];
  /**
   * Called when the person sends, with the one answer text and each question's picks; the card locks meanwhile. Return
   * `false` (the screen cannot take it now) to reopen it.
   */
  onAnswer: (text: string, picks: AskQuestionPick[]) => boolean | void;
  /** Answered elsewhere — the card closes for good. */
  locked?: boolean;
  className?: string;
}

/**
 * A question card: choice tiles and a free-text field per question, progress and send at the foot.
 * The picks are read from `questions` once — a new set of questions needs a new `key`.
 */
export function AskQuestion({ questions, onAnswer, locked, className }: Props) {
  const baseId = useId();
  const [picks, setPicks] = useState<AskQuestionPick[]>(() => questions.map(() => ({ labels: [], other: '' })));
  const [sent, setSent] = useState(false);
  const closed = locked || sent;
  useHoldsUnsent(!closed && picks.some((p) => p.labels.length > 0), true);

  // One question with one pick goes the moment it is picked — no second press on a send button.
  const instant = questions.length === 1 && (questions[0].options?.length ?? 0) > 0 && questions[0].multiSelect !== true;
  const answered = picks.filter((p) => answerOf(p) !== '').length;
  const complete = answered === picks.length;

  const send = (next: AskQuestionPick[], force: boolean) => {
    if (closed || next.some((p) => answerOf(p) === '')) return;
    if (!force && !instant) return;
    setSent(true);
    if (onAnswer(answerText(questions, next), next) === false) setSent(false);
  };

  const update = (index: number, pick: AskQuestionPick) => {
    const next = picks.map((p, i) => (i === index ? pick : p));
    setPicks(next);
    return next;
  };

  return (
    <div className={cx('ask-question', className)} data-state={closed ? 'locked' : 'open'} role="group">
      {questions.map((q, index) => {
        const options = q.options ?? [];
        const multi = options.length > 0 && q.multiSelect === true;
        const pick = picks[index];
        const headId = `${baseId}-${index}`;
        const placeholder = options.length > 0 ? t('part.askQuestion.other') : t('part.askQuestion.answer');
        const onOtherKey = (ev: KeyboardEvent<HTMLInputElement>) => {
          // 229 is the key a Korean IME reports while composing; Enter there ends the syllable, not the answer.
          if (ev.key !== 'Enter' || ev.nativeEvent.isComposing || ev.keyCode === 229) return;
          ev.preventDefault();
          send(picks, true);
        };
        // Typing drops a single pick — only a multi-pick question takes tiles and words together.
        const write = (text: string) => { update(index, { labels: multi ? pick.labels : [], other: text }); };
        return (
          <fieldset key={index} className="ask-question__item" aria-labelledby={headId}>
            <div className="ask-question__head" id={headId}>
              {(questions.length > 1 || q.header !== '') && (
                <span className="ask-question__header">
                  {questions.length > 1 && <span className="ask-question__no">{`${index + 1}/${questions.length}`}</span>}
                  {q.header}
                </span>
              )}
              <span className="ask-question__text">{q.question}</span>
              {multi && <span className="ask-question__hint">{t('part.askQuestion.multiHint')}</span>}
            </div>
            {options.length > 0 && (
              <ul className="ask-question__options">
                {options.map((option, at) => (
                  <li key={option.label}>
                    <label className={cx('ask-question__option', option.danger && 'ask-question__option--danger')}>
                      <span className="ask-question__option-text">
                        <span className="ask-question__label" id={`${headId}-${at}`}>{option.label}</span>
                        {option.description && <span className="ask-question__desc">{option.description}</span>}
                      </span>
                      <input className="ask-question__input" type={multi ? 'checkbox' : 'radio'} name={`${headId}-group`}
                        checked={pick.labels.includes(option.label)} disabled={closed}
                        onChange={(ev) => {
                          if (multi) {
                            const labels = pick.labels.filter((l) => l !== option.label);
                            update(index, { ...pick, labels: ev.target.checked ? [...labels, option.label] : labels });
                          } else {
                            const next = update(index, { labels: [option.label], other: '' });
                            if (!isHeld(ev.target)) send(next, false);
                          }
                        }}
                        onClick={(ev) => { if (!multi && isHeldOff(ev.currentTarget)) update(index, { ...pick, labels: [] }); }} />
                      <span className="ask-question__check" />
                    </label>
                    {/* Outside the label: a press here is reading (scrolling, selecting), and a pick may send at once. */}
                    {option.preview && (
                      <pre className="ask-question__preview" role="group" aria-labelledby={`${headId}-${at}`} tabIndex={0}>{option.preview}</pre>
                    )}
                  </li>
                ))}
              </ul>
            )}
            <label className="ask-question__write">
              <input className="ask-question__other" type="text" placeholder={placeholder} aria-label={placeholder} data-voice-writes="card"
                value={pick.other} disabled={closed} onKeyDown={onOtherKey} onChange={(ev) => write(ev.target.value)} />
            </label>
          </fieldset>
        );
      })}
      {/* A card that sends on pick needs the button only once the person starts typing, or when the screen did not take the pick. */}
      <div className="ask-question__foot" hidden={instant && picks[0].other.trim() === '' && (closed || answered === 0)}>
        <span className="ask-question__status" aria-live="polite">
          {picks.length > 1 ? t('part.askQuestion.progress', { answered, total: picks.length }) : ''}
        </span>
        <Button variant="primary" size="sm" className="ask-question__submit" disabled={closed || !complete}
          onClick={() => send(picks, true)}>
          {t('part.askQuestion.submit')}
        </Button>
      </div>
    </div>
  );
}
