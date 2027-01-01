import { useEffect, useRef, useState, type KeyboardEvent } from 'react';
import { t } from '../i18n';
import { Button } from '../components/Button';
import { cx } from '../components/cx';
import type { Row } from './reducer';
import './question-edit.css';
import { enterSends } from './chat/enterKey';
import { linkify } from './chat/linkify';
import { useTagLabels } from './chat/useTagLabels';

/**
 * 말풍선 아래의 편집기(web_quvi message-renderer.js `openEditor`) — Enter 보내기, Shift+Enter 줄바꿈, Esc 그만두기(질문 입력창과 같은 손놀림이라
 * 따로 안내하지 않는다). 보내도 여기서 끝나지 않는다 — 이 자리부터 걷어내고 고친 문장을 새로 묻는 일은 부른 쪽의 것이다.
 */
export function QuestionEditor({ original, onCancel, onSend, note = t('session.edit.hint'), sendLabel = t('session.edit.send'), label = t('session.edit.button') }: {
  original: string; onCancel: () => void; onSend: (text: string) => void;
  /** 보내면 무엇이 달라지는지의 한 줄 — null 이면 없다. */
  note?: string | null;
  sendLabel?: string;
  /** 칸의 이름 — 화면 낭독기가 읽는다. */
  label?: string;
}) {
  const [draft, setDraft] = useState(original);
  const { shown, write } = useTagLabels(draft, setDraft);
  const area = useRef<HTMLTextAreaElement>(null);
  useEffect(() => {
    const el = area.current;
    if (!el) return;
    el.focus();
    el.setSelectionRange(el.value.length, el.value.length);
  }, []);

  const send = () => {
    const edited = draft.trim();
    if (edited !== '') onSend(edited);
  };

  function onKeyDown(e: KeyboardEvent<HTMLTextAreaElement>) {
    if (e.key === 'Escape') {
      onCancel();
      return;
    }
    if (enterSends(e)) {
      e.preventDefault();
      send();
    }
  }

  return (
    <div className="message-edit-form" data-testid="question-editor">
      <textarea ref={area} className="form__input message-edit-input" aria-label={label}
        rows={Math.min(8, Math.max(2, original.split('\n').length + 1))}
        value={shown} onChange={(e) => write(e.target.value, e.target.selectionStart)} onKeyDown={onKeyDown} />
      {note !== null && <p className="message-edit-hint">{note}</p>}
      <div className="message-edit-buttons">
        <Button variant="secondary" size="sm" className="message-edit-cancel" onClick={onCancel}>{t('session.edit.cancel')}</Button>
        <Button variant="primary" size="sm" className="message-edit-submit" disabled={draft.trim() === ''} onClick={send}>
          {sendLabel}
        </Button>
      </div>
    </div>
  );
}

/**
 * 걷어낸 대화가 남기는 접힌 줄 — 연달아 물러난 말을 한 줄로 접는다(말마다 접힌 줄을 내면 걷어낸 자리가 걷어내기 전보다 길어진다).
 * 펼쳐도 질문만 보인다 — 답까지 되살리면 화면 어디에도 없는 실행의 것이 다시 선다.
 */
export function RetractedTrace({ rows }: { rows: Row[] }) {
  const [open, setOpen] = useState(false);
  const questions = rows.filter((r) => r.entry.type === 'userMessage');
  const answers = rows.length - questions.length;
  return (
    <div className={cx('message-retracted', open && 'message-retracted--open')} data-testid="retracted">
      <button type="button" data-looks={questions.length > 0 ? 'keeps' : undefined} className="message-retracted-toggle" aria-expanded={questions.length > 0 ? open : undefined}
        onClick={() => setOpen((o) => !o)}>
        {t('session.retracted', { questions: questions.length, answers })}
      </button>
      {questions.length > 0 && open && (
        <div className="message-retracted-detail">
          {questions.map((q) => <p key={q.key}>{linkify((q.entry as { text?: string }).text ?? '')}</p>)}
        </div>
      )}
    </div>
  );
}
