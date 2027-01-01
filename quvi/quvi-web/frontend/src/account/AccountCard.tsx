import { useCallback, useEffect, useState, type ReactNode } from 'react';
import { UpdateHistoryModal } from '../announcement/UpdateHistoryModal';
import { Button } from '../components/Button';
import { Card } from '../components/Card';
import { InfoTip } from '../components/InfoTip';
import { LoadFailed, Loading } from '../components/Loading';
import { SettingsField, SettingsFields } from '../components/SettingsField';
import { t, type StringKey } from '../i18n';
import type { ToolCallEntry } from '../session/types';
import * as api from '../settings/api';
import { messageOf } from '../settings/errors';
import { ClientsModal, NameField, NotifyField, PasswordRows, SecondFactorRows, UniverseField } from './forms';
import { McpConnectionModal } from './McpConnectionModal';
import './account.css';

const ITEMS = ['name', 'password', 'second-factor', 'default-universe', 'connected-clients', 'notifications', 'mcp-connection',
  'update-history'] as const;
export type AccountItem = typeof ITEMS[number];

/** The account card a tool call asks for — null for any other call, one that has not succeeded, or an item unknown here. */
export function accountItemOf(tool: ToolCallEntry): AccountItem | null {
  if (tool.state !== 'ok' || !/(^|__)OpenAccountCard$/.test(tool.name)) return null;
  try {
    const item = (JSON.parse(tool.input ?? '') as { item?: unknown }).item;
    return ITEMS.find((known) => known === item) ?? null;
  } catch {
    return null;
  }
}

/**
 * What a person does to their own account or browser, inside the conversation. The agent only puts the card up: the forms call
 * the server with this browser's sign-in session, so nothing typed here reaches the agent or the conversation record. In a
 * conversation several people read, each one's card acts on their own account.
 */
export function AccountCard({ item }: { item: AccountItem }) {
  return (
    <div className="account-card" data-testid={`account-card-${item}`}>
      <Card flush>
        <SettingsFields wideControl>
          {item === 'notifications' ? <NotifyField />
            : item === 'connected-clients' ? <OpenRow title="settings.clients.title" hint="settings.clients.hint" window={(close) => <ClientsModal onClose={close} />} />
              : item === 'mcp-connection' ? <OpenRow title="settings.mcpConnection.title" hint="settings.mcpConnection.desc" window={(close) => <McpConnectionModal onClose={close} />} />
                : item === 'update-history' ? <OpenRow title="settings.updates.title" hint="settings.updates.hint" window={(close) => <UpdateHistoryModal onClose={close} />} />
                  : <OwnAccount item={item} />}
        </SettingsFields>
      </Card>
    </div>
  );
}

function OpenRow({ title, hint, window: draw }: { title: StringKey; hint: StringKey; window: (close: () => void) => ReactNode }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <SettingsField label={t(title)} labelExtra={<InfoTip text={t(hint)} />} switch control={(
        <Button variant="secondary" size="sm" data-testid="account-card-open" onClick={() => setOpen(true)}>{t('settings.open')}</Button>
      )} />
      {open && draw(() => setOpen(false))}
    </>
  );
}

function OwnAccount({ item }: { item: 'name' | 'password' | 'second-factor' | 'default-universe' }) {
  const [account, setAccount] = useState<api.MyAccount | null>(null);
  const [error, setError] = useState<string | null>(null);
  const reload = useCallback(() => api.getAccount().then(setAccount, (e: unknown) => setError(messageOf(e, 'settings.error.load'))), []);
  useEffect(() => {
    void reload();
  }, [reload]);

  if (error) return <LoadFailed detail={error} />;
  if (account === null) return <Loading />;
  if (item === 'name') return <NameField name={account.name} />;
  if (item === 'default-universe') {
    return (account.universeIds ?? []).length < 2
      ? <SettingsField label={t('settings.universe.label')} desc={t('account.card.oneUniverse')} control={null} />
      : <UniverseField account={account} onChanged={reload} />;
  }
  // An account signed in through the IdP has no password here, and so no second factor after it.
  if (!account.passwordSignIn) {
    return <SettingsField label={t(item === 'password' ? 'settings.password.label' : 'settings.secondFactor.title')} desc={t('settings.account.idpOwned')} control={null} />;
  }
  return item === 'password' ? <PasswordRows /> : <SecondFactorRows status={account.authenticator} onChanged={reload} />;
}
