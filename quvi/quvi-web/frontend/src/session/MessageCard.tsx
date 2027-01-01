import { useState, type ReactNode } from 'react';
import { ReplyQuote } from '../messages/ReplyQuote';
import { RoomFace } from '../messages/RoomFace';
import { t } from '../i18n';
import { Button } from '../components/Button';
import { formatDateTime, formatTimestamp, useTimePrefs } from '../time';
import { linkify } from './chat/linkify';
import { useTagLabels } from './chat/useTagLabels';
import type { Decide } from './ConfirmationCard';
import type { ConfirmationEntry, ConfirmationMessage } from './types';

interface Props {
  confirmation: ConfirmationEntry;
  message: ConfirmationMessage;
  onDecide: Decide;
  fileCard?: (name: string, size?: number) => ReactNode;
}

/** 답한 메시지 카드의 끝을 말하는 글. */
export function messageOutcome(c: ConfirmationEntry): string {
  const result = c.message?.result;
  return result === 'sent' ? t('confirm.message.sent')
    : result === 'failed' ? t('confirm.message.failed')
      : c.state === 'rejected' ? t('confirm.message.notSent')
        : c.state === 'expired' ? t('confirm.state.expired')
          : c.state === 'cancelled' ? t('confirm.state.cancelled')
            : c.state === 'approved' || c.state === 'done' ? t('confirm.message.sending') : t('confirm.state.closed');
}

/**
 * 방에 보낼 메시지의 확인 — 받는 쪽·첨부·본문을 보이고 사람이 [보내기]를 눌러야 나간다. [수정하기]는 본문을 입력 칸으로 바꾸고,
 * 고친 글은 그 결정에만 실려 간다.
 */
export function MessageCard({ confirmation: c, message: m, onDecide, fileCard }: Props) {
  const prefs = useTimePrefs();
  const [draft, setDraft] = useState<string | null>(null);
  const { shown, write } = useTagLabels(draft ?? '', setDraft);
  const [busy, setBusy] = useState(false);
  const waiting = c.state === 'waiting';
  const text = waiting && draft !== null ? draft : m.text;

  async function press(decision: 'approve' | 'reject') {
    setBusy(true);
    const rewritten = decision === 'approve' && draft !== null && draft !== m.text ? draft : undefined;
    if (await onDecide(c.id, decision, undefined, undefined, rewritten) === false) setBusy(false);
  }

  const sent = m.result === 'sent';
  const title = m.kind === 'direct'
    ? t(sent ? 'confirm.message.sentToPerson' : 'confirm.message.toPerson', { name: m.to })
    : t(sent ? 'confirm.message.sentToRoom' : 'confirm.message.toRoom', { name: m.to });
  const at = c.decidedAt === undefined ? '' : ` · ${formatTimestamp(c.decidedAt, prefs)}`;
  const outcome = `${messageOutcome(c)}${sent ? at : ''}`;

  return (
    <div className="cv-confirm" data-state={c.state} data-testid={`confirm-${c.id}`}>
      <div className="cv-confirm-head cv-confirm-to">
        <RoomFace id={c.id} kind={m.kind} name={m.to} personId={m.personId} />
        <b>{title}</b>
      </div>
      {m.replyTo && <ReplyQuote quote={{ authorName: m.replyTo.author, text: m.replyTo.text, files: m.replyTo.files }} />}
      {fileCard && m.files?.map((f) => <div key={f.name}>{fileCard(f.name, f.size)}</div>)}
      {waiting && draft !== null ? (
        <textarea className="cv-confirm-body" aria-label={t('confirm.message.body')} data-testid="confirm-message-input" data-voice-writes="card"
          rows={Math.min(12, draft.split('\n').length + 1)} value={shown} disabled={busy} autoFocus
          onChange={(e) => write(e.target.value, e.target.selectionStart)} />
      ) : (
        <p className="cv-confirm-body" data-testid="confirm-message-text">{linkify(text)}</p>
      )}
      {waiting ? (
        <>
          <div className="cv-confirm-acts">
            <Button variant="secondary" disabled={busy} data-testid="confirm-amend"
              onClick={() => setDraft(draft === null ? m.text : null)}>
              {t(draft === null ? 'confirm.amend' : 'confirm.message.revert')}
            </Button>
            <Button variant="primary" busy={busy} disabled={busy || text.trim() === ''} data-testid="confirm-run" data-answers="approve"
              onClick={() => void press('approve')}>
              {t('confirm.message.send')}
            </Button>
          </div>
          <div className="cv-confirm-foot">
            {c.expiresAt !== undefined && <span className="cv-confirm-meta">{t('confirm.until', { time: formatDateTime(c.expiresAt, prefs) })}</span>}
            <button type="button" className="cv-confirm-reject" data-answers="reject" disabled={busy} onClick={() => void press('reject')}>
              {t('confirm.message.dontSend')}
            </button>
          </div>
        </>
      ) : (
        <p className="cv-confirm-done" data-testid="confirm-done">{outcome}</p>
      )}
    </div>
  );
}
