import { useState } from 'react';
import { AdminForm, AdminFormBody, AdminFormPanel } from '../components/AdminForm';
import { EmptyState } from '../components/EmptyState';
import { useTopLoading } from '../components/topLoading';
import { InfoTip, InfoTipHead } from '../components/InfoTip';
import { Tabs, tabPanelProps, type TabItem } from '../components/Tabs';
import { t } from '../i18n';
import { ClaudeAccountsPanel } from './ClaudeAccountsPanel';
import { LlmPanel } from './LlmPanel';
import './settings.css';

type Tab = 'llm' | 'claudeAccounts';

/** The admin actions this screen has a tab for — a person holding neither has no Agent settings. */
export const AGENT_SETTING_ACTIONS = ['llm.configure', 'claudeAccounts.manage'];

/**
 * Agent settings — only what a conversation needs before it can work: the models and the Claude and Codex accounts. Every other
 * setting is changed by talking with the agent, so a new one is not added here. Hiding a tab is a convenience; the API refuses.
 *
 * @param actions the person's admin actions, null while they are being read
 */
export function SettingsScreen({ actions }: { actions: string[] | null }) {
  // A tab named in the address (`#claudeAccounts`) can be pointed at; anything else opens the first.
  const [tab, setTab] = useState<Tab>(() => (window.location.hash === '#claudeAccounts' ? 'claudeAccounts' : 'llm'));
  useTopLoading(actions === null);
  if (actions === null) return null;

  const tabs: TabItem<Tab>[] = [
    ...(actions.includes('llm.configure') ? [{ id: 'llm' as const, label: t('settings.llm.title'), testId: 'settings-tab-llm' }] : []),
    ...(actions.includes('claudeAccounts.manage') ? [{ id: 'claudeAccounts' as const, label: t('settings.claudeAccounts.title'), testId: 'settings-tab-claudeAccounts' }] : []),
  ];
  if (tabs.length === 0) {
    return <EmptyState data-testid="settings-none"><p>{t('settings.none')}</p></EmptyState>;
  }
  const active = tabs.some((x) => x.id === tab) ? tab : tabs[0].id;
  const withTabs = tabs.length > 1;

  const pick = (next: Tab) => {
    setTab(next);
    const { pathname, search } = window.location;
    window.history.replaceState(window.history.state, '', `${pathname}${search}#${next}`);
  };

  return (
    <AdminForm className="st" data-testid="settings">
      <AdminFormBody>
        <AdminFormPanel>
          <header className="st-head">
            <InfoTipHead>
              <h1 className="st-head__title">{t('settings.title')}</h1>
              <InfoTip key={active} text={t(active === 'llm' ? 'settings.llm.hint' : 'settings.claudeAccounts.hint')} />
            </InfoTipHead>
            <p className="st-head__sub">{t(withTabs ? 'settings.about' : active === 'llm' ? 'settings.about.llm' : 'settings.about.claudeAccounts')}</p>
            {withTabs && <Tabs pill idPrefix="st" tabs={tabs} value={active} onChange={pick} aria-label={t('settings.title')} />}
          </header>
          <div className="st-stack" {...(withTabs ? tabPanelProps('st', active) : {})} data-testid={active === 'llm' ? 'settings-llm' : 'settings-claude-accounts'}>
            {active === 'llm' ? <LlmPanel /> : <ClaudeAccountsPanel />}
          </div>
        </AdminFormPanel>
      </AdminFormBody>
    </AdminForm>
  );
}
