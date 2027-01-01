import { useEffect, useState } from 'react';
import { appPath, fetchAppPage, type ListedApp } from './apps';
import { useAskAgain } from './askAgain';
import { AppIcon } from './components/AppIcon';
import { Alert } from './components/Alert';
import { Button, ButtonLink } from './components/Button';
import { Card } from './components/Card';
import { InfoTip } from './components/InfoTip';
import { Loading, LoadFailed } from './components/Loading';
import { t } from './i18n';
import './AppGuide.css';

interface Props {
  onUnstar: () => void;
  onStartConversation: () => void;
  busy?: boolean;
}

/**
 * What the root draws when the app of the first screen cannot be opened (QAP-C5 row 2): the notice, what the person can open (the first page
 * of the server's list, and the way to the whole of it), and a way to start a conversation — never a blank screen. That choice stays
 * until the person takes it off here.
 */
export function AppGuide({ onUnstar, onStartConversation, busy }: Props) {
  const [apps, setApps] = useState<ListedApp[] | null>(null);
  const [failed, setFailed] = useState(false);
  const [unread, setUnread] = useState<object | null>(null);
  const [asked, setAsked] = useState(0);
  useAskAgain(unread, () => setAsked((n) => n + 1));
  useEffect(() => {
    let live = true;
    fetchAppPage().then(
      (page) => { if (live) { setApps(page.items); setFailed(false); setUnread(page.incomplete ? {} : null); } },
      () => { if (live) { setFailed(true); setUnread({}); } },
    );
    return () => { live = false; };
  }, [asked]);
  return (
    <section className="app-guide" data-testid="app-guide">
      <Alert tone="warning" summary={<>{t('app.guide.title')} <InfoTip text={t('app.guide.tip')} /></>}
        detail={[{ message: t('app.guide.body') }]} />
      <div className="app-guide__actions">
        <Button variant="primary" onClick={onStartConversation}>{t('app.guide.startChat')}</Button>
        <Button variant="secondary" onClick={onUnstar} busy={busy}>{t('app.first.remove')}</Button>
      </div>
      <Card title={t('app.guide.apps')}
        actions={<ButtonLink variant="dark" size="sm" href="/apps" data-testid="app-guide-all">{t('app.guide.all')}</ButtonLink>}>
        {failed ? <LoadFailed detail={t('apps.list.loadFailed')} />
          : apps === null ? <Loading />
            : apps.length === 0 && unread === null ? <p className="app-guide__none">{t('app.guide.noApps')}</p> : (
              <ul className="app-guide__list">
                {apps.map((a) => (
                  <li key={a.id}>
                    <a className="app-guide__app" href={appPath(a.id)}>
                      <AppIcon icon={a.icon} name={a.name} size="sm" />
                      <span>{a.name}</span>
                    </a>
                  </li>
                ))}
              </ul>
            )}
        {!failed && unread !== null && <Loading text={t('apps.unread')} />}
      </Card>
    </section>
  );
}
