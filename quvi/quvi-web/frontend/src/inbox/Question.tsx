import type { ReactNode, RefObject } from 'react';
import { Button } from '../components/Button';
import { ChoicePicks } from '../components/ChoiceList';
import { CodeCopy } from '../components/CodeCopy';
import { DetailText } from '../components/DetailPanel';
import { FormGroup } from '../components/FormGroup';
import { Pill } from '../components/Pill';
import { ResultPreview } from '../components/ResultPreview';
import { StatusBadge } from '../components/StatusBadge';
import { t } from '../i18n';
import { formatDateTime, stampMs, useTimePrefs, type Stamp } from '../time';
import type { AnswerBody, AnswerBranch, Issue, IssueLink } from './api';

/** The pieces of a Question Issue the answer queue and the Issue screen both draw. */

/** Keys 1–4 pick the first four options; the chip is drawn only where the key works. */
export const PICK_KEYS = 4;

export const EMPTY_DRAFT: AnswerBody = { labels: [], text: '', branch: '' };

export function hasAnswer(draft: AnswerBody): boolean {
  return draft.labels.length > 0 || draft.text.trim() !== '';
}

export function whenOf(at: Stamp): string {
  const ms = stampMs(at);
  return ms === undefined ? '' : formatDateTime(ms);
}

/** Who opened the Issue — a Survey run is named as such, not by its execution account. */
export function OpenerName({ issue }: { issue: Issue }) {
  if (issue.question?.source === 'SURVEY') return <>{t('inbox.opener.SURVEY')}</>;
  return <>{issue.createdByName && issue.createdByName !== issue.createdBy ? issue.createdByName : issue.createdBy ?? ''}</>;
}

/** The question itself: header chip, target, text, why, and the aggregate evidence folded away. */
export function QuestionBlock({ issue }: { issue: Issue }) {
  useTimePrefs();
  const q = issue.question;
  if (!q) return null;
  const ev = q.evidence;
  const columns = ev?.columns ?? [];
  const hasEvidence = ev != null && (ev.sql != null || columns.length > 0);
  return (
    <div>
      <div className="iq-question__head">
        {q.header != null && <Pill tone="purple" rounded>{q.header}</Pill>}
        {q.target != null && <code className="iq-question__target">{q.target}</code>}
        {q.multiSelect === true && <Pill rounded>{t('inbox.question.multi')}</Pill>}
      </div>
      <p className="iq-question__text">{q.question}</p>
      {ev?.note != null && <p className="iq-question__why">{ev.note}</p>}
      {hasEvidence && (
        <details className="iq-evidence">
          <summary>{t('inbox.question.evidence')}</summary>
          {ev.sql != null && <CodeCopy lang="sql">{ev.sql}</CodeCopy>}
          {columns.length > 0 && (
            <ResultPreview label={t('inbox.question.evidenceResult')} columns={columns}
              rows={(ev.rows ?? []).map((row) => row.map((v) => (v == null ? '' : String(v))))} />
          )}
        </details>
      )}
    </div>
  );
}

/** The options to read, for a Question that draws neither the box to answer nor the answer received — both of those carry them. */
export function QuestionOptions({ issue }: { issue: Issue }) {
  const options = issue.question?.options ?? [];
  if (options.length === 0) return null;
  return (
    <ul className="iq-options" aria-label={t('inbox.question.options')}>
      {options.map((o) => (
        <li key={o.label}>
          {o.label}
          {o.description != null && <span className="iq-options__desc">{o.description}</span>}
        </li>
      ))}
    </ul>
  );
}

/** The Branch select's labels: none chosen, then the person's answer Branch when one exists, then the other open Branches. */
function BranchOptions({ branches }: { branches: AnswerBranch[] }) {
  const mine = branches.find((b) => b.mine);
  return (
    <>
      <option value="">{t('inbox.answer.branchNone')}</option>
      {mine && <option value={String(mine.versionId)}>{t('inbox.answer.branchMineNamed', { name: mine.name })}</option>}
      {branches.filter((b) => !b.mine).map((b) => (
        <option key={b.versionId} value={String(b.versionId)}>
          {b.createdBy != null ? `${b.name} · ${b.createdByName ?? b.createdBy}` : b.name}
        </option>
      ))}
    </>
  );
}

interface FormProps {
  issue: Issue;
  branches: AnswerBranch[];
  draft: AnswerBody;
  onDraft: (next: AnswerBody) => void;
  onSubmit: () => void;
  busy: boolean;
  textRef?: RefObject<HTMLTextAreaElement | null>;
  /** The queue's three ways to settle a card without answering; the Issue screen has none (its assignee and Close do it). */
  triage?: { onSkip: () => void; onForward: () => void; onWrong: () => void };
}

/** The answering box: options as radio (one pick) or checkbox (several), a free answer, the Branch to record with it, [Answer]. */
export function AnswerForm({ issue, branches, draft, onDraft, onSubmit, busy, textRef, triage }: FormProps) {
  const q = issue.question;
  if (!q) return null;
  const options = q.options ?? [];
  const id = `iq-${issue.id}`;
  return (
    <form className="iq-answer" noValidate data-issue-id={issue.id}
      onSubmit={(ev) => { ev.preventDefault(); if (hasAnswer(draft) && !busy) onSubmit(); }}>
      <ChoicePicks aria-label={q.question} multiple={q.multiSelect === true} name={`${id}-pick`} value={draft.labels}
        onChange={(labels) => onDraft({ ...draft, labels })}
        options={options.map((o, i) => ({ value: o.label, title: o.label, meta: o.description ?? undefined, hotkey: i < PICK_KEYS ? String(i + 1) : undefined }))} />
      <FormGroup label={t('inbox.answer.text')} htmlFor={`${id}-text`} className="iq-answer__text">
        <textarea id={`${id}-text`} ref={textRef} className="form__textarea" rows={3} maxLength={4000} value={draft.text}
          placeholder={t('inbox.answer.textPlaceholder')} onChange={(ev) => onDraft({ ...draft, text: ev.target.value })} />
      </FormGroup>
      <div className="iq-answer__foot">
        {triage !== undefined && (
          <div className="iq-answer__triage">
            <Button variant="ghost" size="sm" disabled={busy} onClick={triage.onSkip}>{t('inbox.answer.skip')}</Button>
            <Button variant="ghost" size="sm" disabled={busy} onClick={triage.onForward}>{t('inbox.answer.forward')}</Button>
            <Button variant="ghost" size="sm" disabled={busy} onClick={triage.onWrong}>{t('inbox.answer.wrong')}</Button>
          </div>
        )}
        <div className="iq-answer__submit">
          <label className="iq-answer__branch-label" htmlFor={`${id}-branch`}>{t('inbox.answer.branch')}</label>
          <select id={`${id}-branch`} className="form__input iq-answer__branch" value={draft.branch}
            onChange={(ev) => onDraft({ ...draft, branch: ev.target.value })}>
            <BranchOptions branches={branches} />
          </select>
          <Button type="submit" variant="primary" size="sm" busy={busy} disabled={!hasAnswer(draft) || busy}>{t('inbox.answer.submit')}</Button>
        </div>
      </div>
    </form>
  );
}

function branchNameOf(issue: Issue, versionId: number): string {
  const link = (issue.links ?? []).find((l: IssueLink) => l.type === 'BRANCH' && l.refId === String(versionId));
  return link?.label ?? `#${versionId}`;
}

/** The answer received: what was picked and not, the free answer and the Branch, and the Trace of an answer an agent run once edited from. */
export function AnsweredBox({ issue }: { issue: Issue }): ReactNode {
  useTimePrefs();
  const q = issue.question;
  const a = q?.answer;
  if (!q || !a) return null;
  const picked = new Set(a.labels ?? []);
  const when = whenOf(a.answeredAt);
  return (
    <div className="iq-answered">
      <p className="iq-answered__who">{t('inbox.answered.by', { who: a.answeredBy ?? '', when: when === '' ? '-' : when })}</p>
      <ul className="iq-answered__options">
        {(q.options ?? []).map((o) => (
          <li key={o.label} className={picked.has(o.label) ? 'iq-answered__option iq-answered__option--picked' : 'iq-answered__option'}>
            <StatusBadge tone={picked.has(o.label) ? 'success' : 'neutral'}>{t(picked.has(o.label) ? 'inbox.answered.picked' : 'inbox.answered.notPicked')}</StatusBadge>
            <span>{o.label}</span>
          </li>
        ))}
      </ul>
      {a.text != null && <DetailText>{a.text}</DetailText>}
      <p className="iq-answered__run">
        {a.workflowId == null
          ? <span className="issue-muted">{t('inbox.answered.recorded')}</span>
          : (
            <>
              <Pill>{t('inbox.answered.trace')}</Pill>
              <code>{a.workflowId}</code>
            </>
          )}
        {a.branchVersionId != null && <Pill>{t('inbox.answered.branch', { name: branchNameOf(issue, a.branchVersionId) })}</Pill>}
      </p>
    </div>
  );
}
