import { useState } from 'react';
import { Button } from '../components/Button';
import { FormGroup } from '../components/FormGroup';
import { Modal } from '../components/Modal';
import { t } from '../i18n';
import { closeWrongQuestion, forwardQuestion, sentenceOf, type Assignee } from './api';

/** `onDone(true)` when the card is settled by this modal; `onDone(false)` leaves it as it was. */
interface Props {
  id: number;
  onDone: (settled: boolean) => void;
}

function failed(e: unknown): string {
  return `${t('inbox.answer.failed')}: ${sentenceOf(e, e instanceof Error ? e.message : '')}`;
}

function personLabel(p: Assignee): string {
  return p.name && p.name !== p.userId ? `${p.name} (${p.userId})` : p.userId;
}

/**
 * Hand the question to someone who knows. One asked write assigns it and leaves the remark; if only the remark fails the
 * hand-over still counts — the modal says so and closing it settles the card as handed over.
 */
export function ForwardModal({ id, people, onDone }: Props & { people: Assignee[] }) {
  const [assignee, setAssignee] = useState('');
  const [note, setNote] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | undefined>();
  const [handedOver, setHandedOver] = useState(false);

  async function submit() {
    if (assignee === '') { setMessage(t('inbox.answer.forwardRequired')); return; }
    setBusy(true);
    setMessage(undefined);
    try {
      const done = await forwardQuestion(id, assignee, note.trim());
      // Null is the person's own rejection: nothing was written, the modal stays as it is.
      if (done === null) return;
      if (done.noteFailed) {
        setHandedOver(true);
        setMessage(t('inbox.answer.forwardNoteFailed', { reason: done.noteFailed }));
        return;
      }
      onDone(true);
    } catch (e) {
      setMessage(failed(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal open title={t('inbox.answer.forwardTitle')} onClose={() => onDone(handedOver)} message={message}
      footer={handedOver
        ? <Button variant="primary" onClick={() => onDone(true)}>{t('inbox.answer.forwardNoteClose')}</Button>
        : <>
          <Button variant="secondary" onClick={() => onDone(false)}>{t('part.cancel')}</Button>
          <Button variant="primary" busy={busy} disabled={busy} onClick={() => void submit()}>{t('inbox.answer.forwardSubmit')}</Button>
        </>}>
      <p className="settings-hint">{t('inbox.answer.forwardNotice')}</p>
      <FormGroup label={t('inbox.col.assignee')} htmlFor="iq-forward-assignee" required>
        <select id="iq-forward-assignee" className="form__input" value={assignee} disabled={handedOver} onChange={(ev) => setAssignee(ev.target.value)}>
          <option value="">{t('inbox.answer.forwardPick')}</option>
          {people.map((p) => <option key={p.userId} value={p.userId}>{personLabel(p)}</option>)}
        </select>
      </FormGroup>
      <FormGroup label={t('inbox.answer.forwardNote')} htmlFor="iq-forward-note">
        <textarea id="iq-forward-note" className="form__textarea" rows={3} value={note} disabled={handedOver} onChange={(ev) => setNote(ev.target.value)} />
      </FormGroup>
    </Modal>
  );
}

/** The question is wrong: close it as not planned, with what is wrong as the reason. */
export function WrongModal({ id, onDone }: Props) {
  const [reason, setReason] = useState('');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | undefined>();

  async function submit() {
    if (reason.trim() === '') { setMessage(t('inbox.answer.wrongRequired')); return; }
    setBusy(true);
    setMessage(undefined);
    try {
      if (await closeWrongQuestion(id, reason.trim())) onDone(true);
    } catch (e) {
      setMessage(failed(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <Modal open title={t('inbox.answer.wrongTitle')} onClose={() => onDone(false)} message={message}
      footer={<>
        <Button variant="secondary" onClick={() => onDone(false)}>{t('part.cancel')}</Button>
        <Button variant="primary" busy={busy} disabled={busy} onClick={() => void submit()}>{t('inbox.answer.wrongSubmit')}</Button>
      </>}>
      <p className="settings-hint">{t('inbox.answer.wrongNotice')}</p>
      <FormGroup label={t('inbox.answer.wrongReason')} htmlFor="iq-wrong-reason" required>
        <textarea id="iq-wrong-reason" className="form__textarea" rows={3} value={reason} onChange={(ev) => setReason(ev.target.value)} />
      </FormGroup>
    </Modal>
  );
}
