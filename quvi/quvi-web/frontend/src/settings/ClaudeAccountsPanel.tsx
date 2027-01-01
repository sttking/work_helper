import { Fragment, useEffect, useState } from 'react';
import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { confirmDialog } from '../components/ConfirmDialog';
import { EmptyState } from '../components/EmptyState';
import { FormGroup } from '../components/FormGroup';
import { Icon } from '../components/Icon';
import { InfoTip } from '../components/InfoTip';
import { LoadFailed, Loading } from '../components/Loading';
import { useTopLoading } from '../components/topLoading';
import { Menu } from '../components/Menu';
import { Modal } from '../components/Modal';
import { Segmented } from '../components/Segmented';
import { SettingsField, SettingsFields } from '../components/SettingsField';
import { cx } from '../components/cx';
import { showAlert } from '../components/Toast';
import { t, type StringKey } from '../i18n';
import { formatClock, formatMonthDay } from '../time';
import * as api from './api';

// q-play 의 Claude 계정 관리 화면과 같은 일을 quring 의 설정 탭으로 옮겼다: 계정을 더하고 빼고, 정지·재개한다. 대화를 다른 계정으로
// 옮기는 일은 대화에 둔다. 자격(장기 토큰)은 넣을 때만 이 화면을 지나고 다시 오지 않는다.

const REASONS: Record<string, StringKey> = {
  'claudeAccount.rootMissing': 'settings.claudeAccounts.error.rootMissing',
  'claudeAccount.nameInvalid': 'settings.claudeAccounts.error.nameInvalid',
  'claudeAccount.exists': 'settings.claudeAccounts.error.exists',
  'claudeAccount.unknown': 'settings.claudeAccounts.error.unknown',
  'claudeAccount.sameAccount': 'settings.claudeAccounts.error.sameAccount',
  'claudeAccount.dirFailed': 'settings.claudeAccounts.error.dirFailed',
  'claudeAccount.tokenUnsupported': 'settings.claudeAccounts.error.tokenUnsupported',
  'auth.forbidden': 'settings.error.forbidden',
};

function reason(e: unknown, other: StringKey = 'settings.error.other') {
  const code = e instanceof api.SettingsError ? e.code : '';
  return t(REASONS[code] ?? other);
}

const KINDS: { id: api.OrchestratorKind; name: string }[] = [{ id: 'claude', name: 'Claude Code' }, { id: 'codex', name: 'Codex' }];
const nameOf = (kind: api.OrchestratorKind) => KINDS.find((k) => k.id === kind)?.name ?? kind;

/** From here an account takes no new conversation while another one has room. */
const NEARLY_FULL = 98;

export function ClaudeAccountsPanel() {
  const [kind, setKind] = useState<api.OrchestratorKind>('claude');
  const [overview, setOverview] = useState<api.ClaudeAccounts | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  // null while a pool has not been read — not the same as an empty one.
  const [counts, setCounts] = useState<Record<api.OrchestratorKind, number | null>>({ claude: null, codex: null });
  const count = (of: api.OrchestratorKind, o: api.ClaudeAccounts) => setCounts((c) => ({ ...c, [of]: o.accounts.length }));
  useEffect(() => {
    // Only the number beside its name; picking the pool reads it again and says why when it cannot.
    api.getClaudeAccounts('codex').then((o) => count('codex', o), () => undefined);
  }, []);
  useEffect(() => {
    setOverview(null);
    setError(null);
    // The other pool can be picked while this one loads, so a late reply must not land under it.
    let live = true;
    api.getClaudeAccounts(kind).then((o) => { count(kind, o); if (live) setOverview(o); },
      (e: unknown) => { if (live) setError(reason(e, 'settings.error.load')); });
    return () => { live = false; };
  }, [kind]);

  async function act(run: () => Promise<api.ClaudeAccounts>): Promise<boolean> {
    try {
      const next = await run();
      count(kind, next);
      setOverview(next);
      return true;
    } catch (e) {
      showAlert(reason(e), 'error');
      return false;
    }
  }

  async function remove(a: api.ClaudeAccount) {
    const text = t('settings.claudeAccounts.remove.confirm', { name: a.name, count: a.sessions });
    if (!await confirmDialog(text, { danger: true })) return;
    await act(() => api.removeClaudeAccount(kind, a.name));
  }

  const pool = overview?.pool;
  const accounts = overview?.accounts ?? [];
  const openAdd = () => setAdding(true);
  const rootMissing = pool && !pool.rootSet && (
    <p className="st-meta st-note" data-testid="claude-root-missing">{t('settings.claudeAccounts.error.rootMissing')}</p>
  );
  useTopLoading(!pool && !error, Boolean(error));
  return (
    <>
      <Segmented full aria-label={t('settings.claudeAccounts.title')} value={kind} onChange={setKind}
        options={KINDS.map((k) => ({ value: k.id, label: k.name, count: counts[k.id], testId: `accounts-kind-${k.id}` }))} />
      {error && <LoadFailed detail={error} />}
      {!error && !pool && <Loading />}
      {pool && !pool.active && (
        <Alert tone="warning" compact data-testid="claude-pool-off">
          {t(pool.why === 'SANDBOX_NONE' ? 'settings.claudeAccounts.off.sandbox' : 'settings.claudeAccounts.off.source', { source: pool.source })}
        </Alert>
      )}
      {pool && accounts.length === 0 && (
        <Card soft>
          <EmptyState>
            {pool.active
              ? <p data-testid="claude-pool-empty">{t('settings.claudeAccounts.noAccount', { kind: nameOf(kind) })}</p>
              : <p>{t('settings.claudeAccounts.empty')}</p>}
            <Button variant="primary" size="sm" disabled={!pool.rootSet} onClick={openAdd} data-testid="claude-account-add">{t('settings.claudeAccounts.add')}</Button>
            {rootMissing}
          </EmptyState>
        </Card>
      )}
      {pool && accounts.length > 0 && (
        <>
          <div className="st-accounts">
            {accounts.map((a) => <AccountCard key={a.name} account={a} poolActive={pool.active} onRemove={() => void remove(a)}
              onPause={() => void act(() => (a.paused ? api.resumeClaudeAccount : api.pauseClaudeAccount)(kind, a.name))} />)}
          </div>
          <Button variant="dashed" size="lg" full disabled={!pool.rootSet} onClick={openAdd} data-testid="claude-account-add">
            <Icon name="plus" />{t('settings.claudeAccounts.add')}
          </Button>
          {rootMissing}
        </>
      )}
      <AdapterModel key={kind} kind={kind} />
      {adding && (
        <AddModal kind={kind} onClose={() => setAdding(false)} onSave={async (name, token) => {
          if (await act(() => api.addClaudeAccount(kind, name, token))) setAdding(false);
        }} />
      )}
    </>
  );
}

type Tone = 'ok' | 'idle' | 'warning' | 'error';

/**
 * What an account's state means for conversations, the one that keeps it out longest first: a sign-in waits for a person, a pause
 * for whoever set it, a limit for its time.
 */
function standingOf(a: api.ClaudeAccount, poolActive: boolean): { tone: Tone; words: string[] } {
  const util = a.sevenDayUtil ?? 0;
  const held: [boolean, Tone, StringKey][] = [
    [a.signIn === 'SIGNED_OUT', 'error', 'settings.claudeAccounts.standing.signedOut'],
    [a.paused, 'warning', 'settings.claudeAccounts.standing.paused'],
    [!!a.limitedUntil, 'warning', 'settings.claudeAccounts.standing.limited'],
    [!a.limitedUntil && util >= 100, 'warning', 'settings.claudeAccounts.standing.full'],
    [!a.limitedUntil && util >= NEARLY_FULL && util < 100, 'warning', 'settings.claudeAccounts.standing.nearlyFull'],
  ];
  const now = held.filter(([on]) => on);
  if (now.length > 0) return { tone: now[0][1], words: now.map(([, , key]) => t(key)) };
  if (!poolActive) return { tone: 'idle', words: [t('settings.claudeAccounts.standing.poolOff')] };
  return { tone: 'ok', words: [t(a.sessions > 0 ? 'settings.claudeAccounts.standing.inUse' : 'settings.claudeAccounts.standing.ready')] };
}

// Stays with what it follows, so no line starts with it.
const DOT = '\u00a0· ';

/** A day and an hour: an account comes back within days, so the year would only lengthen the line. */
const dayAndHour = (iso: string) => `${formatMonthDay(Date.parse(iso))} ${formatClock(Date.parse(iso))}`;

function AccountCard({ account: a, poolActive, onPause, onRemove }: {
  account: api.ClaudeAccount; poolActive: boolean; onPause: () => void; onRemove: () => void;
}) {
  const { tone, words } = standingOf(a, poolActive);
  const util = a.sevenDayUtil ?? 0;
  const nearlyFull = util >= NEARLY_FULL;
  const frees = a.limitedUntil ?? (nearlyFull ? a.sevenDayReset : undefined);
  const passedOver = nearlyFull && util < 100 && poolActive && !a.limitedUntil && !a.paused && a.signIn !== 'SIGNED_OUT';
  const facts = [
    a.sevenDayUtil != null && (
      <span data-testid="claude-account-usage"
        data-tooltip={a.sevenDayReset ? t('settings.claudeAccounts.usage.reset', { at: dayAndHour(a.sevenDayReset) }) : undefined}>
        {t('settings.claudeAccounts.usage', { percent: a.sevenDayUtil })}
      </span>
    ),
    frees && <span data-testid="claude-account-frees">{t('settings.claudeAccounts.frees', { at: dayAndHour(frees) })}</span>,
    passedOver && <span data-testid="claude-account-passed-over">{t('settings.claudeAccounts.passedOver')}</span>,
    a.signIn !== 'SIGNED_OUT' && <span data-testid="claude-account-signin">{t(`settings.claudeAccounts.signIn.${a.signIn}` as StringKey)}</span>,
    a.email && <span translate="no">{a.email}</span>,
    a.signIn === 'SIGNED_OUT' && <span translate="no">{a.configDir}</span>,
  ].filter(Boolean);
  return (
    <Card soft flush className={cx('st-account', `st-account--${tone}`)} data-testid="claude-account">
      <span className="st-account__dot" aria-hidden="true" />
      <div className="st-account__text">
        <div className="st-account__head">
          <h2 className="st-name" translate="no">{a.name}</h2>
          <span className="st-account__standing" data-testid="claude-account-standing">
            <span className="st-account__first">{words[0]}</span>{words.slice(1).map((word) => `${DOT}${word}`)}
          </span>
        </div>
        <span className="st-meta">
          {facts.map((fact, i) => <Fragment key={i}>{fact}{i < facts.length - 1 && DOT}</Fragment>)}
        </span>
      </div>
      <span className="st-account__sessions" data-testid="claude-account-sessions">{t('settings.claudeAccounts.sessions', { count: a.sessions })}</span>
      <Menu size="xs" items={[
        { label: t(a.paused ? 'settings.claudeAccounts.resume' : 'settings.claudeAccounts.pause'), onSelect: onPause,
          testId: a.paused ? 'claude-account-resume' : 'claude-account-pause' },
        { label: t('part.delete'), danger: true, onSelect: onRemove, testId: 'claude-account-remove' },
      ]} />
    </Card>
  );
}

function AddModal({ kind, onClose, onSave }: { kind: api.OrchestratorKind; onClose: () => void; onSave: (name: string, token?: string) => Promise<void> }) {
  const [name, setName] = useState('');
  const [token, setToken] = useState('');
  const [busy, setBusy] = useState(false);
  async function submit() {
    setBusy(true);
    try {
      await onSave(name.trim(), token.trim() || undefined);
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal open scroll size="lg" title={t('settings.claudeAccounts.add')} onClose={onClose}
      footer={(
        <>
          <Button variant="dark" size="sm" onClick={onClose}>{t('part.cancel')}</Button>
          <Button variant="primary" size="sm" busy={busy} onClick={() => void submit()} data-testid="claude-account-save">{t('part.save')}</Button>
        </>
      )}>
      <form className="form" noValidate onSubmit={(e) => { e.preventDefault(); void submit(); }}>
        <FormGroup label={t('settings.claudeAccounts.name')} htmlFor="claude-account-name" required labelExtra={<InfoTip text={t('settings.claudeAccounts.name.hint')} />}>
          <input id="claude-account-name" maxLength={40} value={name} onChange={(e) => setName(e.target.value)} translate="no" data-testid="claude-account-name" />
        </FormGroup>
        {kind === 'claude' ? (
          <FormGroup label={t('settings.claudeAccounts.token')} htmlFor="claude-account-token" labelExtra={<InfoTip text={t('settings.claudeAccounts.token.hint')} />}>
            <input id="claude-account-token" type="password" autoComplete="off" value={token} onChange={(e) => setToken(e.target.value)} data-testid="claude-account-token" />
          </FormGroup>
        ) : (
          <Alert tone="info" compact data-testid="codex-signin-hint">{t('settings.claudeAccounts.codex.signIn')}</Alert>
        )}
      </form>
    </Modal>
  );
}

/**
 * The model the adapter opens its sessions with — the one adapter value that can stop every conversation on it, so it is the
 * one the screen can put back when no conversation can be had. Effort and timeouts are changed by talking with the agent.
 */
function AdapterModel({ kind }: { kind: api.OrchestratorKind }) {
  const [saved, setSaved] = useState<string | null>(null);
  const [model, setModel] = useState('');
  const [busy, setBusy] = useState(false);
  const adopt = (r: api.OrchestratorAdapters) => {
    const value = r.items.find((a) => a.id === kind)?.model ?? '';
    setSaved(value);
    setModel(value);
  };
  useEffect(() => {
    // Read by a permission of its own: who may not change it sees no field.
    api.getOrchestratorAdapters().then(adopt, () => undefined);
  }, [kind]);

  async function run(write: () => Promise<api.OrchestratorAdapters>) {
    setBusy(true);
    try {
      adopt(await write());
      showAlert(t('settings.adapter.saved'), 'success');
    } catch (e) {
      showAlert(reason(e), 'error');
    } finally {
      setBusy(false);
    }
  }

  if (saved === null) return null;
  return (
    <Card soft flush data-testid="adapter-model">
      <form noValidate onSubmit={(e) => { e.preventDefault(); void run(() => api.saveOrchestratorAdapterModel(kind, model.trim())); }}>
        <SettingsFields className="st-adapter">
          <SettingsField stacked label={t('settings.adapter.model', { kind: nameOf(kind) })} htmlFor="adapter-model"
            labelExtra={<InfoTip text={t('settings.adapter.model.hint')} />} desc={t('settings.adapter.model.desc', { kind: nameOf(kind) })}
            control={(
              <>
                <input id="adapter-model" className="settings-input" maxLength={255} value={model} disabled={busy} translate="no" autoComplete="off"
                  onChange={(e) => setModel(e.target.value)} data-testid="adapter-model-input" />
                <div className="st-adapter__foot">
                  <Button variant="ghost" size="sm" disabled={busy} data-testid="adapter-restore"
                    onClick={() => void run(() => api.restoreOrchestratorAdapter(kind))}>{t('settings.adapter.restore')}</Button>
                  <Button variant="primary" size="sm" type="submit" busy={busy} disabled={model.trim() === saved} data-testid="adapter-model-save">{t('part.save')}</Button>
                </div>
              </>
            )} />
        </SettingsFields>
      </form>
    </Card>
  );
}
