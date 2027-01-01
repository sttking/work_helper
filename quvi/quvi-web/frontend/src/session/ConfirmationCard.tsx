import { useEffect, useRef, useState, type ReactNode } from 'react';
import { useHoldsUnsent } from '../desktop/unsent';
import { t } from '../i18n';
import { Alert } from '../components/Alert';
import { Button, ButtonLink } from '../components/Button';
import { CallLines } from '../components/CallLines';
import { ChoiceButtons } from '../components/ChoiceList';
import { CardSections, ChangeTable, StoredValues } from '../components/ChangeTable';
import { Folded, SaidLines } from '../components/Folded';
import { FormGroup } from '../components/FormGroup';
import { Icon } from '../components/Icon';
import { formatDateTime, formatTimestamp, useTimePrefs } from '../time';
import type { IssuedValue } from './api';
import { useRemotePick } from './chat/useRemotePick';
import { linkifyCard } from './chat/linkify';
import { ConfirmPictures, stillWanted, type Picked } from './ConfirmPictures';
import { ConfirmPreview } from './ConfirmPreview';
import { IssuedValues } from './IssuedValues';
import { MessageCard } from './MessageCard';
import {
  answeringField, blockingFields, buttonsOf, ConfirmFormFields, editAnswer, editForm, fieldId, formAnswer, formStart, hintOf, type FormValue, type FormValues,
} from './ConfirmForm';
import type { ConfirmationEntry } from './types';
import { SECRET_CARD_PATH } from '../secretcard/path';
import { isPress, START_VOICE, useHasVoice } from '../voice/asked';

/** 보냈으면 서버가 돌려준 한 번 보일 값들 — 거절되거나 닿지 않으면 false 라 카드가 다시 누를 수 있게 된다. */
export type Decide = (id: string, d: 'approve' | 'reject', secrets?: Record<string, string>,
  content?: Record<string, FormValue>, text?: string) => Promise<IssuedValue[] | false>;

// 서버가 카드를 나누어 보내지 않으면 그 글의 첫 줄이 이 자리에 선다 — 얼마나 긴지 모른다.
const LEAD_CHARS = 500;

const DONE_TEXT = {
  approved: 'confirm.done.approved',
  // 승인한 쓰기가 끝난 것이다 — 답은 승인이다.
  done: 'confirm.done.approved',
  rejected: 'confirm.done.rejected',
} as const;

/** 끝난 카드가 어떻게 끝났는지 — 시한이 지난 것과 일이 멈춘 것, 그저 닫힌 것은 승인도 거절도 아니다. */
export function confirmOutcome(state: string): string {
  if (state in DONE_TEXT) return t(DONE_TEXT[state as keyof typeof DONE_TEXT]);
  return t(state === 'expired' ? 'confirm.state.expired' : state === 'cancelled' ? 'confirm.state.cancelled' : 'confirm.state.closed');
}

interface Props {
  sessionId: string;
  confirmation: ConfirmationEntry;
  onDecide: Decide;
  /** 카드에 고칠 칸이 없는 쓰기의 [거절하고 고칠 점 쓰기] — 거절한 뒤 어떻게 고칠지를 입력칸에서 말하게 한다. 없으면 단추가 없다. */
  onAmend?: () => void;
  /**
   * 쓰기가 만든 한 번 보일 값(비밀번호·코드) — 대화의 기록에는 없다. `onDecide` 가 돌려준 것을 부른 쪽이 쥐고 있다가 넘긴다: 이 카드는
   * 응답이 오기 전에 걷혔다 다시 설 수 있어 여기 두면 사라진다.
   */
  issued?: IssuedValue[];
  /** 한 번 보이는 값을 사람이 가져갔다 — 그 전에는 이 카드를 걷으면 안 된다. */
  onIssuedTaken?: () => void;
  /** 메시지 카드의 첨부 하나 — 대화의 결과 파일 카드로 그린다. */
  fileCard?: (name: string, size?: number) => ReactNode;
}

/**
 * 쓰기 확인 — 무엇을 쓰는지는 도구 선언에서 온 요약과 변경 목록이다. 기다리는 동안만 단추가 있고, 고르면 그 자리가 「승인함 · 시각」으로
 * 바뀐다. 비밀 칸이 있으면 값은 이 카드의 입력칸에서만 들어가고, 모든 칸이 차야 실행이 눌린다 — 값은 결정 요청에만 실려 가고 누른 뒤
 * 곧 비운다.
 */
export function ConfirmationCard({ sessionId, confirmation: c, onDecide, onAmend, issued, onIssuedTaken, fileCard }: Props) {
  if (c.message) {
    return <MessageCard confirmation={c} message={c.message} onDecide={onDecide} fileCard={fileCard} />;
  }
  return <WriteCard sessionId={sessionId} confirmation={c} onDecide={onDecide} onAmend={onAmend} issued={issued}
    onIssuedTaken={onIssuedTaken} />;
}

function withChanged(content: Record<string, FormValue> | undefined, picked: Picked, edited: Record<string, FormValue>): Record<string, FormValue> | undefined {
  const changed: Record<string, FormValue> = { ...edited };
  for (const [field, p] of Object.entries(picked)) changed[field] = p.value;
  return Object.keys(changed).length === 0 ? content : { ...content, ...changed };
}

function WriteCard({ sessionId, confirmation: c, onDecide, onAmend, issued = [], onIssuedTaken }: Omit<Props, 'fileCard'>) {
  const prefs = useTimePrefs();
  const card = useRef<HTMLDivElement>(null);
  const [busy, setBusy] = useState<'approve' | 'reject' | null>(null);
  const [secrets, setSecrets] = useState<Record<string, string>>({});
  // 서버가 사람에게 채워 달라는 칸 — 서버가 채워 둔 값에서 시작한다.
  const [fields, setFields] = useState<FormValues>(() => (c.form ? formStart(c.form) : {}));
  const answer = c.form ? formAnswer(c.form, fields) : undefined;
  // 이 칸의 버튼을 누르는 것이 곧 답이다 — 그때는 [실행]이 없다. 비밀 칸은 다 친 뒤에 보내야 하므로 함께 있으면 쓰지 않는다.
  const answering = c.form && !c.secretFields?.length ? answeringField(c.form) : undefined;
  const [pressed, setPressed] = useState<string | null>(null);
  const [told, setTold] = useState(false);
  const waiting = c.state === 'waiting';
  // 화면이 함께 선 카드는 창 전체로 넓혀 볼 수 있다 — 답하는 단추도 그 안에 그대로 선다.
  const [wide, setWide] = useState(false);
  const full = wide && waiting && c.preview !== undefined;
  useEffect(() => {
    if (!full) return undefined;
    const onKey = (e: KeyboardEvent) => {
      if (e.key !== 'Escape' || e.isComposing) return;
      // 도는 답 멈추기의 Esc 보다 먼저 가져간다.
      e.stopPropagation();
      setWide(false);
    };
    window.addEventListener('keydown', onKey, true);
    return () => window.removeEventListener('keydown', onKey, true);
  }, [full]);
  // 이 앱의 비밀 카드 페이지만 연다 — 다른 주소가 실려 와도 단추가 서지 않는다.
  const page = waiting && c.page?.startsWith(`${SECRET_CARD_PATH}?`) ? c.page : undefined;
  const secretFields = c.secretFields ?? [];
  // 서버가 화면이 말한다고 밝힌 글은 화면이 그려지지 않을 때와, 더 기다리지 않아 화면이 없을 때 선다.
  const [undrawn, setUndrawn] = useState(false);
  const beside = waiting && !undrawn ? c.preview?.summary : undefined;
  const [lead, ...says] = beside ?? c.summary ?? [];
  const sections = beside ? [] : c.sections ?? [];
  // 그림을 바꾸는 항목은 기다리는 동안 표가 아니라 그림으로 선다.
  const pictures = waiting ? (c.changes ?? []).filter((ch) => ch.picture !== undefined) : [];
  // 고치는 동안 그 항목은 표에서 나와 입력칸으로 선다.
  const editable = waiting ? (c.changes ?? []).filter((ch) => ch.edit !== undefined) : [];
  const [edits, setEdits] = useState<FormValues | null>(null);
  const editing = edits !== null && editable.length > 0 ? editForm(editable) : null;
  const edited = editing && edits ? editAnswer(editing, edits) : {};
  const changes = beside ? [] : (c.changes ?? []).filter((ch) => !pictures.includes(ch) && !(editing && editable.includes(ch)));
  const [picked, setPicked] = useState<Picked>({});
  const [uploading, setUploading] = useState(0);
  useHoldsUnsent(waiting && busy === null && (uploading > 0 || Object.keys(picked).length > 0
    || c.form !== undefined && JSON.stringify(fields) !== JSON.stringify(formStart(c.form))
    || editing !== null && JSON.stringify(edits) !== JSON.stringify(formStart(editing))), true);
  const filled = secretFields.every((name) => (secrets[name] ?? '') !== '') && answer !== null && edited !== null
    && uploading === 0 && !stillWanted(pictures, picked);
  const decideOnce = async (d: 'approve' | 'reject', content = answer): Promise<boolean> => {
    setBusy(d);
    const typed = d === 'approve' ? secrets : undefined;
    const done = await onDecide(c.id, d, typed, d === 'approve' ? withChanged(content ?? undefined, picked, edited ?? {}) : undefined);
    // 받아들여졌든 아니든 값은 화면에 남기지 않는다 — 다시 누르려면 다시 친다.
    setSecrets({});
    if (done === false) {
      setBusy(null);
      return false;
    }
    return true;
  };
  // 앱의 창에서 고르면 앱이 이미 붙였다 — 같은 것을 카드에서 한 번 더 승인하게 하지 않고, 붙은 것으로 이 카드에 답한다.
  const browse = useRemotePick(sessionId, (made) => {
    if (!c.form || !waiting || busy !== null) return;
    const next: FormValues = { ...fields };
    for (const [name, value] of Object.entries({ host: made.host, dir: made.dir, alias: made.alias })) {
      if (name in c.form.properties) next[name] = value;
    }
    setFields(next);
    const content = formAnswer(c.form, next);
    if (content !== null && secretFields.length === 0) void decideOnce('approve', content);
  });

  async function press(name: string, value: string) {
    if (!c.form || busy !== null) return;
    const next = { ...fields, [name]: value };
    const content = formAnswer(c.form, next);
    if (content === null) {
      setTold(true);
      document.getElementById(fieldId(c.id, blockingFields(c.form, next)[0]))?.focus();
      return;
    }
    setPressed(value);
    if (!await decideOnce('approve', content)) setPressed(null);
  }

  // 마이크를 여는 카드다 — 코드가 만든 클릭은 받지 않고, 보이스가 없는 화면에서는 누를 수 없다.
  const forVoice = c.tool === START_VOICE;
  const voiceless = !useHasVoice() && forVoice && waiting;
  const hasInputs = c.form !== undefined || secretFields.length > 0;
  const opened = editing !== null;
  useEffect(() => {
    if (opened) card.current?.querySelector<HTMLElement>('.cv-confirm-edits input, .cv-confirm-edits select, .cv-confirm-edits textarea, .cv-confirm-edits button')?.focus();
  }, [opened]);
  async function rejectAndSay() {
    if (await decideOnce('reject')) onAmend?.();
  }

  const doneAt = c.decidedAt === undefined ? '' : ` · ${formatTimestamp(c.decidedAt, prefs)}`;
  return (
    <div ref={card} className="cv-confirm" data-state={c.state} data-wide={full || undefined} data-testid={`confirm-${c.id}`}>
      <div className="cv-confirm-head">
        <span className="cv-confirm-meta">{t(waiting ? 'confirm.title.ask' : 'confirm.title')}</span>
        {c.source && <span className="cv-confirm-meta">{c.source}</span>}
        {c.rowCap !== undefined && <span className="cv-confirm-meta">{t('confirm.rowCap', { n: c.rowCap })}</span>}
      </div>
      {lead !== undefined && <p className="cv-confirm-lead"><Folded text={lead} chars={LEAD_CHARS} rows={6} draw={linkifyCard} /></p>}
      {says.length > 0 && <ul className="cv-confirm-summary"><SaidLines lines={says} draw={linkifyCard} /></ul>}
      {(sections.length > 0 || changes.length > 0 || c.arguments) && (
        <div className="cv-confirm-values">
          {c.arguments && <CallLines lines={c.arguments} />}
          <ChangeTable changes={changes} data-testid={`confirm-changes-${c.id}`} />
          <CardSections sections={sections} />
        </div>
      )}
      {editing && edits && (
        <div className="cv-confirm-inputs cv-confirm-edits">
          <ConfirmFormFields id={c.id} form={editing} values={edits} told
            onChange={(name, value) => setEdits((prev) => ({ ...prev, [name]: value }))} />
        </div>
      )}
      {pictures.length > 0 && (
        <ConfirmPictures sessionId={sessionId} confirmationId={c.id} changes={pictures} picked={picked} disabled={busy !== null}
          onPicked={(field, next) => setPicked((was) => ({ ...was, [field]: next }))}
          onUploading={(on) => setUploading((n) => n + (on ? 1 : -1))} />
      )}
      {waiting && c.preview && <ConfirmPreview key={c.preview.callId} at={c.preview} wide={full} onWide={setWide}
        onFailed={() => setUndrawn(true)} />}
      {voiceless && <Alert tone="warning" compact>{t('confirm.voice.none')}</Alert>}
      {waiting && c.warning && <Alert tone="warning" compact>{linkifyCard(c.warning)}</Alert>}
      {waiting && c.form && Object.keys(c.form.properties).some((name) => name !== answering) && (
        <div className="cv-confirm-inputs">
          <ConfirmFormFields id={c.id} form={c.form} values={fields} except={answering} told={told}
            onChange={(name, value) => setFields((prev) => ({ ...prev, [name]: value }))}
            extra={(f) => browse && f['x-quring-picker'] === 'remote-server' && (
              <div>
                <Button variant="secondary" size="sm" disabled={busy !== null} data-tooltip={t('remoteDirs.browseHint')}
                  data-testid="confirm-browse" onClick={browse}>
                  {t('remoteDirs.browse')}
                </Button>
              </div>
            )} />
        </div>
      )}
      {waiting && c.form && answering !== undefined && (
        <FormGroup className="cv-confirm-answers" label={c.form.properties[answering].title || answering} hint={hintOf(c.form.properties[answering])}>
          <ChoiceButtons className={c.preview && 'choice-list--row'} aria-label={c.form.properties[answering].title || answering} disabled={busy !== null} pressed={pressed}
            options={buttonsOf(c.form.properties[answering]).map((o) => ({ ...o, testId: `confirm-answer-${o.value}` }))}
            onPress={(value) => void press(answering, value)} />
        </FormGroup>
      )}
      {waiting && secretFields.length > 0 && (
        <div className="cv-confirm-inputs">
          {secretFields.map((name) => (
            <FormGroup key={name} label={c.secretNames?.[name] ?? name} htmlFor={`${c.id}-${name}`} hint={t('confirm.secret.hint')}>
              <input
                id={`${c.id}-${name}`}
                type="password"
                autoComplete="off"
                maxLength={8192}
                value={secrets[name] ?? ''}
                onChange={(e) => setSecrets((prev) => ({ ...prev, [name]: e.target.value }))}
                data-testid={`confirm-secret-${name}`}
              />
            </FormGroup>
          ))}
        </div>
      )}
      {page && (
        <div className="cv-confirm-inputs">
          <p>{t('confirm.page.hint')}</p>
          <div>
            <ButtonLink variant="primary" href={page} target="_blank" rel="noopener noreferrer" data-testid={`confirm-page-${c.id}`}>
              {t('confirm.page.open')}
            </ButtonLink>
          </div>
        </div>
      )}
      {issued.length > 0 && <IssuedValues id={c.id} values={issued} onTaken={onIssuedTaken} />}
      {waiting ? (
        <>
          {answering === undefined && <div className="cv-confirm-acts">
            {editable.length > 0 ? (
              <Button variant="secondary" disabled={busy !== null} data-testid="confirm-edit"
                onClick={() => setEdits(editing ? null : formStart(editForm(editable)))}>
                {t(editing ? 'confirm.message.revert' : 'confirm.amend')}
              </Button>
            ) : !page && pictures.length === 0 && !hasInputs && onAmend && (
              <Button variant="secondary" disabled={busy !== null} data-testid="confirm-amend" onClick={() => void rejectAndSay()}>{t('confirm.amend.reject')}</Button>
            )}
            <Button variant={page ? 'secondary' : 'primary'} busy={busy === 'approve'} disabled={busy !== null || !filled || voiceless} data-testid="confirm-run" data-answers="approve"
              onClick={(e) => { if (!forVoice || isPress(e.nativeEvent)) void decideOnce('approve'); }}>
              {t(page ? 'confirm.page.done' : forVoice ? 'confirm.voice.run' : 'confirm.run')}
            </Button>
          </div>}
          <div className="cv-confirm-foot">
            <button type="button" className="cv-confirm-reject" data-answers="reject" disabled={busy !== null} onClick={() => void decideOnce('reject')}>{t('confirm.reject')}</button>
            {c.expiresAt !== undefined && <span className="cv-confirm-meta">{t('confirm.until', { time: formatDateTime(c.expiresAt, prefs) })}</span>}
          </div>
        </>
      ) : (
        <p className="cv-confirm-done" data-testid="confirm-done">
          {(c.state === 'approved' || c.state === 'done') && <Icon name="check" />}
          {confirmOutcome(c.state)}{c.state in DONE_TEXT && doneAt}
        </p>
      )}
      <StoredValues tool={c.tool} changes={c.changes ?? []} />
    </div>
  );
}
