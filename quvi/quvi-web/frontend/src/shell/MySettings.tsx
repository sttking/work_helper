import { useEffect, useId, useRef, useState, type KeyboardEvent } from 'react';
import { LinkButton } from '../components/LinkButton';
import { Loading } from '../components/Loading';
import { ON_TOP, useOnTop } from '../components/onTop';
import { desktopShell } from '../desktop/api';
import { t, type StringKey } from '../i18n';
import * as desktopNotify from '../personal/desktopNotify';
import { getQuietHours } from '../personal/quietHours';
import { listToCheck, offeredModels } from '../session/api';
import { beginAsk } from '../session/chat/newApp';
import { getAccount, getSettings } from '../settings/api';
import { formatClock } from '../time';
import { currentHome } from './home';
import { navigate } from './router';

interface Row {
  key: string;
  name: StringKey;
  value: string;
  /** The request begun in the input. */
  ask: StringKey;
}

async function readRows(): Promise<Row[]> {
  // The quiet hours come with the messages to check: the server counts them, and `listToCheck` keeps what it said.
  const [settings, quiet, models, account] = await Promise.allSettled([getSettings(), listToCheck(), offeredModels(), getAccount()]);
  const unread = t('shell.mine.unread');
  const rows: Row[] = [
    { key: 'language', name: 'shell.mine.language', ask: 'shell.mine.language.ask',
      value: settings.status === 'rejected' ? unread : t(settings.value.applied.language === 'ko' ? 'shell.mine.language.ko' : 'shell.mine.language.en') },
    { key: 'time-zone', name: 'shell.mine.timeZone', ask: 'shell.mine.timeZone.ask',
      value: settings.status === 'rejected' ? unread : settings.value.applied.timeZone ?? t('shell.mine.timeZone.browser') },
  ];
  const hours = getQuietHours();
  rows.push({ key: 'quiet-hours', name: 'shell.mine.quietHours', ask: 'shell.mine.quietHours.ask',
    value: quiet.status === 'rejected' ? unread : hours === null ? t('shell.mine.quietHours.none') : `${formatClock(hours.from)} – ${formatClock(hours.to)}` });
  // The desktop app rings with its own notifications, whatever this switch says.
  if (desktopShell() === null) {
    const on = desktopNotify.isOn();
    rows.push({ key: 'notifications', name: 'settings.notify.label', ask: on ? 'shell.mine.notify.askOff' : 'shell.mine.notify.askOn',
      value: t(!desktopNotify.supported() ? 'shell.mine.notify.unsupported' : on ? 'shell.mine.on' : 'shell.mine.off') });
  }
  if (models.status === 'rejected' || models.value.models.length > 0) {
    const mine = models.status === 'rejected' ? undefined : models.value.models.find((m) => m.id === models.value.mine);
    rows.push({ key: 'model', name: 'shell.mine.model', ask: 'shell.mine.model.ask',
      value: models.status === 'rejected' ? unread : mine?.name ?? t('shell.mine.model.deployment') });
  }
  // An account signed in through the IdP has no second factor here.
  if (account.status === 'rejected' || account.value.passwordSignIn) {
    rows.push({ key: 'second-factor', name: 'settings.secondFactor.title', ask: 'shell.mine.secondFactor.ask',
      value: account.status === 'rejected' ? unread : t(account.value.authenticator.enabled ? 'shell.mine.on' : 'shell.mine.off') });
  }
  return rows;
}

/** The account's name on the sidebar's foot: a press shows the person's own settings as they are now. It only reads — a change is asked for in the conversation. */
export function MySettings({ userId, folded, onAsk }: { userId: string; folded: boolean; onAsk: () => void }) {
  const [open, setOpen] = useState(false);
  const [rows, setRows] = useState<Row[] | null>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const panel = useRef<HTMLDivElement>(null);
  const id = useId();

  useOnTop({ open, anchor: trigger, list: panel, start: true, up: true, gap: 8, onAway: () => setOpen(false) });

  // The folded strip has no name to hang the panel on.
  useEffect(() => {
    if (folded) setOpen(false);
  }, [folded]);

  useEffect(() => {
    if (!open) return;
    let live = true;
    setRows(null);
    void readRows().then((read) => { if (live) setRows(read); });
    panel.current?.focus({ preventScroll: true });
    const onDown = (e: MouseEvent) => {
      const at = e.target as Node;
      if (!panel.current?.contains(at) && !trigger.current?.contains(at)) setOpen(false);
    };
    document.addEventListener('mousedown', onDown);
    return () => {
      live = false;
      document.removeEventListener('mousedown', onDown);
    };
  }, [open]);

  function onKey(e: KeyboardEvent) {
    if (e.key !== 'Escape' || !open) return;
    e.preventDefault();
    e.stopPropagation();
    setOpen(false);
    trigger.current?.focus();
  }

  function ask(row: Row) {
    const home = currentHome();
    setOpen(false);
    navigate(beginAsk(home.kind === 'chat' ? home.id : null, t(row.ask)));
    onAsk();
  }

  return (
    <>
      <button ref={trigger} type="button" className="gnb-user-id gnb-user-id--button" title={userId} data-testid="my-settings-toggle"
        aria-haspopup="dialog" aria-expanded={open} aria-controls={id} onClick={() => setOpen(!open)} onKeyDown={onKey}>
        <span className="gnb-user-id__name">{userId}</span>
      </button>
      <div ref={panel} id={id} className="my-settings" role="dialog" aria-label={t('shell.mine')} tabIndex={-1} hidden={!open} popover={ON_TOP}
        onKeyDown={onKey} data-testid="my-settings">
        <h2 className="my-settings__title">{t('shell.mine')}</h2>
        {open && (rows === null ? <Loading /> : (
          <dl className="my-settings__rows">
            {rows.map((row) => (
              <div key={row.key} className="my-settings__row" data-testid={`my-settings-${row.key}`}>
                <dt>{t(row.name)}</dt>
                <dd>{row.value}</dd>
                <dd className="my-settings__change">
                  <LinkButton aria-label={t('shell.mine.changeOf', { name: t(row.name) })} onClick={() => ask(row)}>{t('shell.mine.change')}</LinkButton>
                </dd>
              </div>
            ))}
          </dl>
        ))}
      </div>
    </>
  );
}
