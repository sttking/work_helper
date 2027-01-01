import { useEffect, useRef, useState, type FormEvent, type ReactNode } from 'react';
import { beginEnrollment, confirmEnrollment } from '../auth/api';
import { forgetToken } from '../auth/token';
import { AdminTable, AdminTableEmpty, Clip } from '../components/AdminTable';
import { Alert } from '../components/Alert';
import { Button } from '../components/Button';
import { CodePreview } from '../components/CodePreview';
import { confirmDialog } from '../components/ConfirmDialog';
import { InfoTip } from '../components/InfoTip';
import { LoadFailed, Loading } from '../components/Loading';
import { Modal } from '../components/Modal';
import { SettingsField, SettingsFieldSub } from '../components/SettingsField';
import { showAlert } from '../components/Toast';
import { t } from '../i18n';
import { loadQrcode } from '../libs';
import * as desktopNotify from '../personal/desktopNotify';
import { formatDateTime, formatTimestamp, useTimePrefs } from '../time';
import * as api from '../settings/api';
import { announceMeChanged } from '../people/api';
import { universeName } from '../universe';
import { messageOf } from '../settings/errors';

// 서버(quring-agent LoginService)와 같은 하한·상한이다. 여기서 재는 것은 왕복 한 번을 아끼려는 것이고 판정은 서버가 갖는다.
const MIN_PASSWORD = 8;
const MAX_PASSWORD = 72;

export function NameField({ name }: { name: string }) {
  const [value, setValue] = useState(name);
  const [busy, setBusy] = useState(false);
  async function submit(e: FormEvent) {
    e.preventDefault();
    const next = value.trim();
    if (!next) {
      showAlert(t('settings.name.empty'), 'error');
      return;
    }
    setBusy(true);
    try {
      await api.rename(next);
      // 이름은 토큰과 셸 곳곳에 실려 그 자리에서 바꿔 끼울 수 없다 — 손에 든 토큰을 버리고 다시 그린다.
      forgetToken();
      showAlert(t('settings.name.saved'), 'success');
      window.setTimeout(() => window.location.reload(), 800);
    } catch (err) {
      showAlert(messageOf(err), 'error');
      setBusy(false);
    }
  }
  return (
    <SettingsField label={t('settings.account.name')} htmlFor="st-name" control={(
      <form className="st-inline" onSubmit={submit}>
        <input id="st-name" className="settings-input" autoComplete="name" value={value} maxLength={100}
          onChange={(e) => setValue(e.target.value)} />
        <Button variant="secondary" size="sm" type="submit" busy={busy} data-testid="name-save">{t('settings.save')}</Button>
      </form>
    )} />
  );
}

export function PasswordRows() {
  const [open, setOpen] = useState(false);
  const [current, setCurrent] = useState('');
  const [next, setNext] = useState('');
  const [confirm, setConfirm] = useState('');
  const [busy, setBusy] = useState(false);
  // 바꾼 뒤에는 다시 누르지 못하게 둔다 — 방금 바꾼 비밀번호라 한 번 더 누르면 「현재 비밀번호가 맞지 않습니다」가 뜬다.
  const [done, setDone] = useState(false);
  const toggle = useRef<HTMLButtonElement>(null);

  const edit = (set: (v: string) => void) => (v: string) => {
    set(v);
    setDone(false);
  };
  const close = () => {
    setOpen(false);
    setCurrent('');
    setNext('');
    setConfirm('');
    setDone(false);
    toggle.current?.focus();
  };

  async function submit(e: FormEvent) {
    e.preventDefault();
    const problem = !current || !next ? 'settings.password.empty'
      : next.length < MIN_PASSWORD ? 'settings.password.tooShort'
      : next.length > MAX_PASSWORD ? 'settings.password.tooLong'
      : next !== confirm ? 'settings.password.mismatch'
      : null;
    if (problem) {
      showAlert(t(problem), 'error');
      return;
    }
    setBusy(true);
    try {
      await api.changePassword(current, next);
      forgetToken();
      setCurrent('');
      setNext('');
      setConfirm('');
      setDone(true);
      showAlert(t('settings.password.done'), 'success');
    } catch (err) {
      showAlert(messageOf(err), 'error');
    } finally {
      setBusy(false);
    }
  }

  return (
    <>
      <SettingsField label={t('settings.password.label')} labelExtra={<InfoTip text={t('settings.password.hint')} />} switch control={(
        <Button ref={toggle} variant="secondary" size="sm" aria-expanded={open} aria-controls="st-pw" data-testid="password-toggle"
          onClick={() => (open ? close() : setOpen(true))}>{t('settings.password.title')}</Button>
      )} />
      {open && (
        <SettingsFieldSub id="st-pw" onSubmit={submit} data-testid="settings-password">
          <label className="settings-field__sub-label" htmlFor="st-pw-current">{t('settings.password.current')}</label>
          <input id="st-pw-current" className="settings-input" type="password" autoComplete="current-password" autoFocus
            value={current} onChange={(e) => edit(setCurrent)(e.target.value)} />
          <label className="settings-field__sub-label" htmlFor="st-pw-new">{t('settings.password.new')}</label>
          <input id="st-pw-new" className="settings-input" type="password" autoComplete="new-password"
            value={next} onChange={(e) => edit(setNext)(e.target.value)} />
          <label className="settings-field__sub-label" htmlFor="st-pw-confirm">{t('settings.password.confirm')}</label>
          <input id="st-pw-confirm" className="settings-input" type="password" autoComplete="new-password"
            value={confirm} onChange={(e) => edit(setConfirm)(e.target.value)} />
          {/* 다른 기기의 로그인과 MCP 연결이 끊기는 것은 되돌릴 수 없다 — i 에 접지 않고 [변경] 앞에 남긴다. */}
          <Alert tone="warning" compact>{t('settings.password.warning')}</Alert>
          <div className="settings-field__sub-actions">
            <Button variant="secondary" size="sm" onClick={close}>{t('settings.cancel')}</Button>
            <Button variant="primary" size="sm" type="submit" busy={busy} disabled={done}>{t('settings.password.submit')}</Button>
          </div>
        </SettingsFieldSub>
      )}
    </>
  );
}

type FactorStage =
  | { kind: 'manage' }
  | { kind: 'enrolling'; ticket: string; secret: string; uri: string }
  | { kind: 'codes'; codes: string[] };

/** web_quvi 의 「내 2차 인증」 화면(second-factor.html)을 그 줄의 [설정] 아래에 편다 — 켜기, 복구 코드 다시 받기, 끄기. */
export function SecondFactorRows({ status, onChanged }: { status: api.MyAccount['authenticator']; onChanged: () => Promise<unknown> }) {
  const [open, setOpen] = useState(false);
  const [stage, setStage] = useState<FactorStage>({ kind: 'manage' });
  const [codes, setCodes] = useState({ enroll: '', regen: '', disable: '' });
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const toggle = useRef<HTMLButtonElement>(null);

  const reset = () => {
    setStage({ kind: 'manage' });
    setCodes({ enroll: '', regen: '', disable: '' });
    setError(null);
  };
  const close = () => {
    setOpen(false);
    reset();
    toggle.current?.focus();
  };

  async function run(work: () => Promise<void>) {
    setBusy(true);
    setError(null);
    try {
      await work();
    } catch (e) {
      setError(messageOf(e));
    } finally {
      setBusy(false);
    }
  }

  const start = () => run(async () => {
    const started = await beginEnrollment();
    setStage({ kind: 'enrolling', ticket: started.ticket, secret: started.secret, uri: started.otpauthUri });
  });

  const submit = (action: 'enroll' | 'regen' | 'disable') => (e: FormEvent) => {
    e.preventDefault();
    const code = codes[action].trim();
    void run(async () => {
      if (action === 'enroll' && stage.kind === 'enrolling') {
        const step = await confirmEnrollment(stage.ticket, code);
        setStage({ kind: 'codes', codes: step.recoveryCodes ?? [] });
      } else if (action === 'regen') {
        const r = await api.replaceRecoveryCodes(code);
        setStage({ kind: 'codes', codes: r.recoveryCodes });
      } else {
        await api.disableSecondFactor(code);
        setStage({ kind: 'manage' });
      }
      setCodes({ enroll: '', regen: '', disable: '' });
      await onChanged();
    });
  };

  const codeField = (action: 'enroll' | 'regen' | 'disable') => (
    <>
      <label className="settings-field__sub-label" htmlFor={`st-factor-${action}`}>{t('settings.secondFactor.code')}</label>
      <input id={`st-factor-${action}`} className="settings-input" autoComplete="one-time-code" maxLength={16}
        autoFocus={action === 'enroll'} value={codes[action]} data-testid={`factor-code-${action}`}
        onChange={(e) => setCodes({ ...codes, [action]: e.target.value })} />
    </>
  );

  let body: ReactNode;
  if (stage.kind === 'codes') {
    // 복구 코드는 지금 한 번만 보인다 — 눈에 남는 경고 상자에 둔다.
    body = (
      <Alert tone="warning">
        <div className="st-once">
          <strong>{t('settings.secondFactor.codesTitle')}</strong>
          <span>{t('settings.secondFactor.codesDesc')}</span>
          <ul className="st-codes" data-find="off" data-testid="recovery-codes">
            {stage.codes.map((c) => <li key={c}><CodePreview value>{c}</CodePreview></li>)}
          </ul>
          <div>
            <Button variant="primary" size="sm" onClick={close}>{t('settings.secondFactor.saved')}</Button>
          </div>
        </div>
      </Alert>
    );
  } else if (stage.kind === 'enrolling') {
    body = (
      <form className="st-factor-form" onSubmit={submit('enroll')}>
        <p className="settings-field__sub-label st-note">{t('settings.secondFactor.enrollDesc')}</p>
        <Qr uri={stage.uri} />
        <span className="settings-field__sub-label st-center">{t('settings.secondFactor.manual')}</span>
        <CodePreview value className="st-center" data-find="off" data-testid="enroll-secret">{stage.secret}</CodePreview>
        {codeField('enroll')}
        <div className="settings-field__sub-actions">
          <Button variant="primary" size="sm" type="submit" busy={busy} disabled={codes.enroll.trim() === ''}>
            {t('settings.secondFactor.confirm')}
          </Button>
        </div>
      </form>
    );
  } else if (status.enabled) {
    body = (
      <>
        <form className="st-factor-form" onSubmit={submit('regen')}>
          {codeField('regen')}
          <div className="settings-field__sub-actions">
            <Button variant="secondary" size="sm" type="submit" disabled={busy || codes.regen.trim() === ''} data-testid="recovery-again">
              {t('settings.secondFactor.regenerate')}
            </Button>
          </div>
        </form>
        {status.requiredByPolicy ? (
          <p className="settings-field__sub-label st-note">{t('settings.secondFactor.required')}</p>
        ) : (
          <form className="st-factor-form" onSubmit={submit('disable')}>
            {codeField('disable')}
            <div className="settings-field__sub-actions">
              <Button variant="danger" size="sm" type="submit" disabled={busy || codes.disable.trim() === ''} data-testid="factor-disable">
                {t('settings.secondFactor.disable')}
              </Button>
            </div>
          </form>
        )}
      </>
    );
  } else {
    body = (
      <div className="settings-field__sub-actions">
        <Button variant="primary" size="sm" busy={busy} onClick={() => void start()} data-testid="factor-start">
          {t('settings.secondFactor.start')}
        </Button>
      </div>
    );
  }

  return (
    <>
      <SettingsField label={t('settings.secondFactor.title')} switch
        desc={t(status.enabled ? 'settings.secondFactor.on' : 'settings.secondFactor.off', { n: status.recoveryCodesLeft })}
        control={(
          <Button ref={toggle} variant="secondary" size="sm" aria-expanded={open} aria-controls="st-factor" data-testid="factor-toggle"
            onClick={() => (open ? close() : setOpen(true))}>{t('settings.secondFactor.open')}</Button>
        )} />
      {open && (
        <SettingsFieldSub id="st-factor" data-testid="settings-second-factor">
          {body}
          {error && <Alert tone="error" compact>{error}</Alert>}
        </SettingsFieldSub>
      )}
    </>
  );
}

interface QrCode {
  addData(data: string): void;
  make(): void;
  createSvgTag(opts: { cellSize: number; margin: number; scalable: boolean }): string;
}

/** The otpauth address drawn as a QR in the browser — the secret is not sent anywhere again, and no outside service draws it. */
function Qr({ uri }: { uri: string }) {
  const box = useRef<HTMLDivElement>(null);
  useEffect(() => {
    let gone = false;
    // 못 그리면 상자는 비고, 아래 직접 입력할 키가 대신한다.
    loadQrcode().then((lib) => {
      if (gone || !box.current || typeof lib !== 'function') return;
      const qr = (lib as (type: number, level: string) => QrCode)(0, 'M');
      qr.addData(uri);
      qr.make();
      box.current.innerHTML = qr.createSvgTag({ cellSize: 4, margin: 2, scalable: true });
    }, () => undefined);
    return () => {
      gone = true;
    };
  }, [uri]);
  return <div ref={box} className="st-qr" data-testid="enroll-qr" />;
}

/** 브라우저 알림 — 값은 이 브라우저의 것이라 그릴 때마다 그때의 상태로 다시 쓴다. */
export function NotifyField() {
  const [on, setOn] = useState(desktopNotify.isOn());
  const supported = desktopNotify.supported();
  async function toggle() {
    if (desktopNotify.isOn()) {
      desktopNotify.turnOff();
      setOn(false);
      return;
    }
    const result = await desktopNotify.turnOn();
    setOn(desktopNotify.isOn());
    if (result === 'denied') showAlert(t('settings.notify.denied'), 'warning');
  }
  return (
    <SettingsField label={t('settings.notify.label')} switch
      desc={<span data-testid="settings-notify-desc">{t(!supported ? 'settings.notify.unsupported' : on ? 'settings.notify.on' : 'settings.notify.off')}</span>}
      control={(
        <Button variant="secondary" size="sm" disabled={!supported} data-testid="settings-notify" onClick={() => void toggle()}>
          {t(on ? 'settings.notify.turnOff' : 'settings.notify.turnOn')}
        </Button>
      )} />
  );
}

/**
 * The default Universe — the one a new conversation stands in unless the person picks another (PID-I30). Stands only for a
 * person who reaches two or more; with one there is nothing to choose.
 */
export function UniverseField({ account, onChanged }: { account: api.MyAccount; onChanged: () => Promise<unknown> }) {
  const [busy, setBusy] = useState(false);
  const universes = account.universeIds ?? [];
  if (universes.length < 2) return null;
  async function choose(id: number) {
    setBusy(true);
    try {
      await api.chooseDefaultUniverse(id);
      showAlert(t('settings.universe.saved', { universe: universeName(id) }), 'success');
      announceMeChanged();
      await onChanged();
    } catch (e) {
      showAlert(messageOf(e), 'error');
      await onChanged();
    } finally {
      setBusy(false);
    }
  }
  return (
    <SettingsField label={t('settings.universe.label')} htmlFor="st-universe" labelExtra={<InfoTip text={t('settings.universe.desc')} />} control={(
      <select id="st-universe" className="settings-input" value={account.defaultUniverseId ?? ''} disabled={busy} data-testid="settings-universe"
        onChange={(e) => void choose(Number(e.target.value))}>
        {account.defaultUniverseId === undefined && <option value="" disabled>{t('settings.universe.none')}</option>}
        {universes.map((u) => <option key={u} value={u}>{universeName(u)}</option>)}
      </select>
    )} />
  );
}

export function ClientsModal({ onClose }: { onClose: () => void }) {
  const time = useTimePrefs();
  const [clients, setClients] = useState<api.ConnectedClient[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  const load = () => api.listClients().then((r) => setClients(r.clients), (e: unknown) => setError(messageOf(e, 'settings.error.load')));
  useEffect(() => {
    void load();
  }, []);

  async function revoke(c: api.ConnectedClient) {
    // 이미 받은 토큰은 몇 분 더 산다 — 누르기 전에 그것을 말한다.
    const yes = await confirmDialog(t('settings.clients.revokeAsk'), {
      title: c.clientName ?? t('settings.clients.unnamed'), confirmLabel: t('settings.clients.revoke'), danger: true,
    });
    if (!yes) return;
    try {
      await api.revokeClient(c.id);
      await load();
    } catch (e) {
      showAlert(messageOf(e), 'error');
    }
  }

  const when = (ms?: number) => ms === undefined ? <span className="admin-table__muted">—</span> : (
    <time dateTime={new Date(ms).toISOString()} title={time.timeDisplay === 'relative' ? formatDateTime(ms, time) : undefined}>
      {formatTimestamp(ms, time)}
    </time>
  );

  return (
    <Modal open onClose={onClose} title={t('settings.clients.title')} size="lg" data-testid="settings-clients">
      {clients === null && !error && <Loading />}
      {error && <LoadFailed detail={error} />}
      {clients !== null && (
        <AdminTable inertRows edges
          empty={clients.length === 0 ? <AdminTableEmpty>{t('settings.clients.empty')}</AdminTableEmpty> : undefined}>
          <thead>
            <tr>
              <th>{t('settings.clients.name')}</th>
              <th>{t('settings.clients.connectedAt')}</th>
              <th>{t('settings.clients.lastUsedAt')}</th>
              <th className="admin-table__actions" aria-label={t('settings.clients.revoke')} />
            </tr>
          </thead>
          <tbody>
            {clients.map((c) => (
              <tr key={c.id} data-testid={`client-${c.id}`}>
                <td><Clip text={c.clientName ?? t('settings.clients.unnamed')} /></td>
                <td>{when(c.connectedAt)}</td>
                <td>{when(c.lastUsedAt)}</td>
                <td className="admin-table__actions">
                  <Button variant="dark" size="xs" data-testid="revoke" onClick={() => void revoke(c)}>{t('settings.clients.revoke')}</Button>
                </td>
              </tr>
            ))}
          </tbody>
        </AdminTable>
      )}
    </Modal>
  );
}
