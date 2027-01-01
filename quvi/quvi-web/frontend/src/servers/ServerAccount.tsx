import { useState } from 'react';
import { AdminTable } from '../components/AdminTable';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { FormGroup } from '../components/FormGroup';
import { InfoTip, InfoTipHead } from '../components/InfoTip';
import { showAlert } from '../components/Toast';
import { t, type StringKey } from '../i18n';
import {
  forgetHostKeys, removeAccount, ServersRefused, setAccount, type AccountInput, type AccountLeg,
  type CustomerServer,
} from './api';

// q-play's 서버 보관 계정 (web/src/servers/ServerAccount.tsx) — inside a `password` domain's window: whether an account is kept,
// and for a domain manager the account forms and the pinned host key (RD-I31). ⚠ The account is write-only: the form is empty
// every time, the server answers user names and kinds only, and nothing typed here is kept by the screen once it is sent.
// Beside the people's shared account a domain may keep one for the agent: narrower, it is what a conversation's remote
// directory commands log in with (RD-I8a). q-play's "you may / may not connect with this account" line is not drawn: quring's
// view does not say it. Hiding a control is not refusing — the server asks the Permission on every write.

const REFUSED: Record<string, StringKey> = {
  'bad-username': 'servers.account.refused.badUsername',
  'one-secret': 'servers.account.refused.oneSecret',
  'bad-key': 'servers.account.refused.badKey',
  'too-long': 'servers.refused.tooLong',
  'jump-required': 'servers.account.refused.jumpRequired',
  'jump-unexpected': 'servers.account.refused.jumpUnexpected',
  'not-password': 'servers.account.refused.notPassword',
  'not-found': 'servers.refused.notFound',
  empty: 'servers.refused.empty',
  forbidden: 'servers.refused.forbidden',
};

function refusal(e: unknown): string {
  if (e instanceof ServersRefused) return t(REFUSED[e.reason] ?? 'servers.notSaved');
  return t('servers.notSaved');
}

const kindWord = (auth: 'password' | 'key') => t(auth === 'key' ? 'servers.account.key' : 'servers.account.password');

export function ServerAccount({ d, canManage, onDomain }: {
  d: CustomerServer;
  /** The reader is a domain manager. */
  canManage: boolean;
  onDomain: (d: CustomerServer) => void;
}) {
  const [busy, setBusy] = useState(false);
  const [agentForm, setAgentForm] = useState(false);
  const run = async (work: () => Promise<CustomerServer>, done: string): Promise<boolean> => {
    setBusy(true);
    try {
      onDomain(await work());
      showAlert(done, 'success');
      return true;
    } catch (e) {
      showAlert(refusal(e), 'error');
      return false;
    } finally {
      setBusy(false);
    }
  };
  const agent = d.agentAccount;
  const hasJump = d.jumpHost !== null;

  return (
    <section className="sv-account" data-testid="servers-account">
      <h4 className="settings-title">
        <InfoTipHead><span>{t('servers.account.title')}</span><InfoTip text={t('servers.account.titleSub')} /></InfoTipHead>
      </h4>
      <Card flush>
        <AdminTable compact>
          <tbody>
            <tr>
              <td>
                <InfoTipHead><span>{t('servers.account.shared')}</span><InfoTip text={t('servers.account.sharedSub')} /></InfoTipHead>
              </td>
              <td className="cell-wrap">
                <span className="sv-target">
                  {d.hasAccount
                    ? <span>{d.account ? t('servers.account.kept', { user: d.account.username, kind: kindWord(d.account.auth) }) : t('servers.account.keptShort')}</span>
                    : <span>{t('servers.account.none')}</span>}
                  {d.account?.jumpUsername != null && <span>{t('servers.account.jumpKept', { user: d.account.jumpUsername })}</span>}
                  {d.account?.sudo === true && <span>{t('servers.account.sudoKept')}</span>}
                </span>
              </td>
              <td className="admin-table__actions" />
            </tr>
            <tr>
              <td>
                <InfoTipHead>
                  <span>{t('servers.account.agent')}</span>
                  <InfoTip text={t(agent ? 'servers.account.agentKeptAbout' : 'servers.account.agentAbout')} />
                </InfoTipHead>
              </td>
              <td>{agent ? t('servers.account.kept', { user: agent.username, kind: kindWord(agent.auth) }) : t('servers.account.agentNone')}</td>
              <td className="admin-table__actions">
                {canManage && (
                  <Button size="xs" variant="secondary" aria-expanded={agentForm} aria-label={t('servers.account.agentOf', { host: d.name })}
                    onClick={() => setAgentForm(!agentForm)}>
                    {t(agent ? 'servers.account.agentReplace' : 'servers.account.agentRegister')}
                  </Button>
                )}
              </td>
            </tr>
            <tr>
              <td>{t('servers.account.hostKey')}</td>
              <td>{t(d.hostKeyPinned ? 'servers.account.pinned' : 'servers.account.notPinned')}</td>
              <td className="admin-table__actions">
                {canManage && d.hostKeyPinned && (
                  <Button size="xs" variant="secondary" disabled={busy}
                    onClick={() => void run(() => forgetHostKeys(d.name), t('servers.account.forgotten'))}>
                    {t('servers.account.forget')}
                  </Button>
                )}
              </td>
            </tr>
          </tbody>
        </AdminTable>
      </Card>
      {canManage && agentForm && (
        <AccountForm id="sv-a" title={t('servers.account.agentFormTitle')} saveLabel={t('servers.account.agentSave')}
          removeLabel={t('servers.account.agentRemove')} busy={busy} hasJump={hasJump} hasAccount={agent !== null}
          onSave={(input) => run(() => setAccount(d.name, 'agent', input), t('servers.account.agentSaved'))
            .then((ok) => { if (ok) setAgentForm(false); return ok; })}
          onRemove={() => void run(() => removeAccount(d.name, 'agent'), t('servers.account.agentRemoved'))
            .then((ok) => { if (ok) setAgentForm(false); })} />
      )}
      {canManage && (
        <AccountForm id="sv-s" title={t(d.hasAccount ? 'servers.account.replace' : 'servers.account.register')}
          saveLabel={t('servers.account.saveAccount')} removeLabel={t('servers.account.removeAccount')} busy={busy}
          hasJump={hasJump} hasAccount={d.hasAccount}
          onSave={(input) => run(() => setAccount(d.name, 'shared', input), t('servers.account.saved'))}
          onRemove={() => void run(() => removeAccount(d.name, 'shared'), t('servers.account.removed'))} />
      )}
    </section>
  );
}

type LegDraft = { username: string; kind: 'password' | 'key'; secret: string; passphrase: string };

const BLANK: LegDraft = { username: '', kind: 'password', secret: '', passphrase: '' };

function legOf(l: LegDraft): AccountLeg {
  return {
    username: l.username.trim(),
    ...(l.kind === 'password' ? { password: l.secret } : { privateKey: l.secret, ...(l.passphrase !== '' ? { passphrase: l.passphrase } : {}) }),
  };
}

function AccountForm({ id, title, saveLabel, removeLabel, busy, hasJump, hasAccount, onSave, onRemove }: {
  /** The fields' id prefix — two forms may be in the window at once. */
  id: string;
  title: string;
  saveLabel: string;
  removeLabel: string;
  busy: boolean;
  hasJump: boolean;
  hasAccount: boolean;
  onSave: (input: AccountInput) => Promise<boolean>;
  onRemove: () => void;
}) {
  const [target, setTarget] = useState(BLANK);
  const [jump, setJump] = useState(BLANK);
  const [sudo, setSudo] = useState('');
  return (
    <form className="sv-account__form" autoComplete="off" data-testid={`${id}-form`} onSubmit={(e) => {
      e.preventDefault();
      void onSave({ ...legOf(target), jump: hasJump ? legOf(jump) : null, ...(sudo !== '' ? { sudoPassword: sudo } : {}) }).then((ok) => {
        // What was typed is not kept on the screen once it is sent.
        if (ok) {
          setTarget(BLANK);
          setJump(BLANK);
          setSudo('');
        }
      });
    }}>
      <h5 className="settings-title">{title}</h5>
      <Leg id={`${id}-t`} title={t('servers.account.targetAccount')} v={target} set={setTarget} />
      {hasJump && <Leg id={`${id}-j`} title={t('servers.account.jumpAccount')} v={jump} set={setJump} />}
      <FormGroup label={t('servers.account.sudoPassword')} htmlFor={`${id}-sudo`}
        labelExtra={<InfoTip text={t('servers.account.sudoPasswordAbout')} />}>
        <input id={`${id}-sudo`} type="password" autoComplete="new-password" value={sudo} onChange={(e) => setSudo(e.target.value)} />
      </FormGroup>
      <p className="settings-hint">{t('servers.account.writeOnly')}</p>
      <div className="sv-add">
        <Button type="submit" variant="primary" size="sm" busy={busy}>{saveLabel}</Button>
        {hasAccount && <Button variant="danger" size="sm" disabled={busy} onClick={onRemove}>{removeLabel}</Button>}
      </div>
    </form>
  );
}

function Leg({ id, title, v, set }: { id: string; title: string; v: LegDraft; set: (v: LegDraft) => void }) {
  return (
    <fieldset className="sv-account__leg">
      <legend className="settings-title">{title}</legend>
      <FormGroup label={t('servers.account.username')} htmlFor={`${id}-user`} required>
        <input id={`${id}-user`} required autoComplete="off" value={v.username} onChange={(e) => set({ ...v, username: e.target.value })} />
      </FormGroup>
      <FormGroup label={t('servers.account.auth')} htmlFor={`${id}-kind`}>
        <select id={`${id}-kind`} value={v.kind}
          onChange={(e) => set({ ...v, kind: e.target.value === 'key' ? 'key' : 'password', secret: '', passphrase: '' })}>
          <option value="password">{t('servers.account.password')}</option>
          <option value="key">{t('servers.account.key')}</option>
        </select>
      </FormGroup>
      {v.kind === 'password'
        ? (
          <FormGroup label={t('servers.account.password')} htmlFor={`${id}-pw`} required>
            <input id={`${id}-pw`} type="password" required autoComplete="new-password" value={v.secret}
              onChange={(e) => set({ ...v, secret: e.target.value })} />
          </FormGroup>
        )
        : (
          <>
            <FormGroup label={t('servers.account.privateKey')} htmlFor={`${id}-key`} required>
              <textarea id={`${id}-key`} required rows={5} spellCheck={false} placeholder="-----BEGIN OPENSSH PRIVATE KEY-----"
                value={v.secret} onChange={(e) => set({ ...v, secret: e.target.value })} />
            </FormGroup>
            <FormGroup label={t('servers.account.passphrase')} htmlFor={`${id}-pp`}>
              <input id={`${id}-pp`} type="password" autoComplete="new-password" value={v.passphrase}
                onChange={(e) => set({ ...v, passphrase: e.target.value })} />
            </FormGroup>
          </>
        )}
    </fieldset>
  );
}
