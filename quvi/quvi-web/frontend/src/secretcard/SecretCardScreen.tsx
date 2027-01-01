import { useCallback, useEffect, useRef, useState } from 'react';
import { AdminForm, AdminFormBody, AdminFormPanel } from '../components/AdminForm';
import { AdminPageHeader } from '../components/AdminPageHeader';
import { Alert, type AlertTone } from '../components/Alert';
import { Button } from '../components/Button';
import { CodeCopy } from '../components/CodeCopy';
import { InfoTip } from '../components/InfoTip';
import { Loading } from '../components/Loading';
import { secretInputDialog } from '../components/SecretInputDialog';
import { useHoldsUnsent } from '../desktop/unsent';
import { t } from '../i18n';
import { applyCard, cancelCard, readCard, SecretCardError, type CardLink, type CardView, type IssuedSecret } from './api';
import { CardBody, deletes, secretFieldsOf, secretNameOf } from './CardBody';
import './secret-card.css';

/**
 * The page an MCP client's link opens (web_quvi `quvibot/secret-card`): the console's confirmation card for a setting
 * that takes a secret or issues one, so the value goes from the person's browser to QUVI and never through the client or the
 * agent. The press carries the link's card token — what to run, and for whom, is judged by the server from that token.
 *
 * The typed secrets live in a ref of this component only: not in state, the DOM, storage, the address, the console or a
 * message. They are dropped when the card is applied or cancelled and when the page unmounts. An issued value is held in state
 * to be shown once and goes with the page.
 */

type Page =
  | { kind: 'loading' }
  | { kind: 'notice'; text: string }
  | { kind: 'card'; view: CardView };

interface Result {
  tone: AlertTone;
  text: string;
}

function linkOf(): CardLink | null {
  const query = new URLSearchParams(window.location.search);
  const card = query.get('card');
  const server = query.get('server');
  return card ? { card, ...(server ? { server } : {}) } : null;
}

export function SecretCardScreen() {
  const [page, setPage] = useState<Page>({ kind: 'loading' });
  const [entered, setEntered] = useState<Record<string, number>>({});
  const [result, setResult] = useState<Result | null>(null);
  const [busy, setBusy] = useState<'apply' | 'cancel' | null>(null);
  const [settled, setSettled] = useState(false);
  const [issued, setIssued] = useState<IssuedSecret[]>([]);
  const [copied, setCopied] = useState<ReadonlySet<number>>(new Set());
  const typed = useRef<Record<string, string>>({});
  // Read once at mount: the card is answered by this link, and a later address change must not re-read another card.
  const link = useRef(linkOf());

  // Names only — a value is never in a sentence.
  const unapplied = page.kind === 'card' && !settled ? Object.keys(entered).map((f) => secretNameOf(page.view, f)) : [];
  useHoldsUnsent(unapplied.length > 0, true, false, t('secretCard.leave.entered', { fields: unapplied.join(', ') }));
  const untaken = issued.filter((_, i) => !copied.has(i)).map((s) => s.name);
  useHoldsUnsent(untaken.length > 0, true, false, t('secretCard.leave.issued', { names: untaken.join(', ') }));

  useEffect(() => {
    const secrets = typed.current;
    return () => {
      for (const field of Object.keys(secrets)) delete secrets[field];
    };
  }, []);

  useEffect(() => {
    const card = link.current;
    if (!card) {
      setPage({ kind: 'notice', text: t('secretCard.missing') });
      return;
    }
    let live = true;
    readCard(card).then(
      (read) => {
        if (!live) return;
        setPage(read.answered ? { kind: 'notice', text: t('secretCard.answered') } : { kind: 'card', view: read.card });
      },
      (e: unknown) => {
        // A 401 is on its way to sign in and back to this address; drawing a refusal under it would flash.
        if (!live || (e instanceof SecretCardError && e.status === 401)) return;
        setPage({ kind: 'notice', text: failureText(e, 'secretCard.missing') });
      },
    );
    return () => { live = false; };
  }, []);

  const enter = useCallback(async (view: CardView, field: string) => {
    const value = await secretInputDialog({ field: secretNameOf(view, field), target: Array.isArray(view.targets) ? view.targets.join(', ') : '' });
    if (value === null) return;
    typed.current[field] = value;
    setEntered((cur) => ({ ...cur, [field]: value.length }));
  }, []);

  const press = useCallback(async (view: CardView, action: 'apply' | 'cancel') => {
    const card = link.current;
    if (!card) return;
    if (action === 'apply') {
      const fields = secretFieldsOf(view);
      const missing = fields.filter((f) => !typed.current[f]);
      if (missing.length > 0) {
        setResult({ tone: 'error', text: t('secretCard.secret.missing', { fields: missing.map((f) => secretNameOf(view, f)).join(', ') }) });
        return;
      }
    }
    setBusy(action);
    try {
      if (action === 'cancel') {
        await cancelCard(card);
        clearTyped(typed.current);
        setResult({ tone: 'neutral', text: t('secretCard.cancelled') });
      } else {
        const fields = secretFieldsOf(view);
        const applied = await applyCard(card, fields.length > 0 ? { ...typed.current } : undefined);
        clearTyped(typed.current);
        const made = Array.isArray(applied.issued) ? applied.issued : [];
        setIssued(made);
        setResult({ tone: 'success', text: t(made.length > 0 ? 'secretCard.issuedApplied' : 'secretCard.applied') });
      }
      setSettled(true);
    } catch (e) {
      // A refusal leaves the card usable: the person fixes the value and presses again. What was typed stays until it is applied.
      if (e instanceof SecretCardError && e.status === 401) return;
      setResult({ tone: 'error', text: t('secretCard.failed', { message: failureText(e, 'secretCard.missing') }) });
    } finally {
      setBusy(null);
    }
  }, []);

  return (
    <AdminForm className="secret-card" data-testid="secret-card">
      <AdminPageHeader left={<><span>{t('secretCard.title')}</span><InfoTip text={t('secretCard.desc')} /></>} />
      <AdminFormBody>
        <AdminFormPanel>
          {page.kind === 'loading' && <Loading />}
          {page.kind === 'notice' && <Alert tone="info" compact>{page.text}</Alert>}
          {page.kind === 'card' && (
            <>
              <Alert tone="info" compact>{t('secretCard.back')}</Alert>
              <div className="secret-card__card" data-testid="secret-card-card">
                <CardBody view={page.view} entered={entered} locked={settled || busy !== null}
                  onEnter={(field) => { void enter(page.view, field); }} />
                <div className="secret-card__actions">
                  <Button variant={deletes(page.view) ? 'danger' : 'primary'} size="sm" disabled={settled} busy={busy === 'apply'}
                    onClick={() => { void press(page.view, 'apply'); }}>{t('secretCard.apply')}</Button>
                  <Button variant="secondary" size="sm" disabled={settled || busy !== null}
                    onClick={() => { void press(page.view, 'cancel'); }}>{t('secretCard.cancel')}</Button>
                  {result === null && <span className="secret-card__idle">{t('secretCard.idle')}</span>}
                </div>
                {result !== null && <Alert tone={result.tone} compact>{result.text}</Alert>}
                {issued.length > 0 && <Issued secrets={issued} onCopied={(i) => setCopied((cur) => new Set(cur).add(i))} />}
              </div>
            </>
          )}
        </AdminFormPanel>
      </AdminFormBody>
    </AdminForm>
  );
}

// A refusal's sentence is the agent's, written for the person; a failure that never got an answer is ours.
function failureText(e: unknown, fallback: 'secretCard.missing'): string {
  if (e instanceof SecretCardError) {
    if (e.message !== '') return e.message;
    return e.status === undefined ? t('chat.unreachable') : t(fallback);
  }
  return t(fallback);
}

function clearTyped(secrets: Record<string, string>) {
  for (const field of Object.keys(secrets)) delete secrets[field];
}

/** What the apply issued — shown once, as text only: no attribute, dataset or storage holds a value. */
function Issued({ secrets, onCopied }: { secrets: IssuedSecret[]; onCopied: (index: number) => void }) {
  return (
    <div className="secret-card__issued" data-find="off" data-testid="secret-card-issued">
      <Alert tone="warning" compact>{t('secretCard.issuedOnce')}</Alert>
      {secrets.map((s, i) => (
        <div key={i} className="secret-card__issued-row">
          <CodeCopy lang={s.name} onCopied={() => onCopied(i)}>{s.value}</CodeCopy>
        </div>
      ))}
    </div>
  );
}
