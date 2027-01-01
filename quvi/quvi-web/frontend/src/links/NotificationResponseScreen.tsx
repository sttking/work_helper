import { useEffect, useState } from 'react';
import { Loading } from '../components/Loading';
import { t } from '../i18n';
import { navigate } from '../shell/router';
import { createSession } from '../session/api';
import { LinkUnavailable, type LinkReason } from './LinkUnavailable';

/**
 * A Notification's response link (`/notification-response?t=…`) opened in the address bar. It opens a new conversation whose
 * first message carries the link's token and asks the agent to read it — recording and reporting are the agent's tools, not
 * a screen. Opening the address itself writes nothing (a mail scanner that fetches the link has no sign-in); the
 * conversation is made by this screen after the person is signed in, and a person with no session signs in and comes back.
 */
export function NotificationResponseScreen() {
  const [reason, setReason] = useState<LinkReason | null>(null);

  useEffect(() => {
    const token = new URLSearchParams(window.location.search).get('t');
    if (!token || !/^[A-Za-z0-9._~-]+$/.test(token)) {
      setReason('failed');
      return;
    }
    let live = true;
    createSession(t('notificationResponse.firstMessage', { token })).then(
      (created) => { if (live) navigate(`/session/${encodeURIComponent(created.id)}`, true); },
      () => { if (live) setReason('failed'); },
    );
    return () => { live = false; };
  }, []);

  return reason === null ? <Loading /> : <LinkUnavailable reason={reason} />;
}
