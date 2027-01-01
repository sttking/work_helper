import { useEffect, useState } from 'react';
import { appPath } from '../apps';
import { authFetch } from '../auth/token';
import { ButtonLink } from '../components/Button';
import { EmptyState } from '../components/EmptyState';
import { Loading } from '../components/Loading';
import { t } from '../i18n';
import { navigate } from '../shell/router';

/** A report's old address (`/report`, `/report/<id>`) — held by shared links and bookmarks. Reports are apps now. */
export const REPORT_PATH = /^\/report(\/[^/]+)?\/?$/;

/** The report id in an old report address, or null for `/report` itself. */
export function reportIdOf(pathname: string): string | null {
  const match = /^\/report\/([^/]+)\/?$/.exec(pathname);
  return match ? match[1] : null;
}

/**
 * A moved report's old address opens the app it became, when this person sees that app; any other old report address
 * says reports are apps now. Not signed in, the person signs in and comes back here (`authFetch`).
 */
export function ReportMoved() {
  const reportId = reportIdOf(window.location.pathname);
  const [asking, setAsking] = useState(reportId !== null);

  useEffect(() => {
    if (reportId === null) return;
    let live = true;
    authFetch(`/api/report-moves/${encodeURIComponent(reportId)}`).then(
      async (res) => {
        if (!live) return;
        const body = res.ok ? ((await res.json()) as { appId?: unknown }) : null;
        if (typeof body?.appId === 'string') navigate(appPath(body.appId), true);
        else if (res.status !== 401) setAsking(false);
      },
      () => { if (live) setAsking(false); },
    );
    return () => { live = false; };
  }, [reportId]);

  if (asking) return <Loading />;
  return (
    <EmptyState>
      <h2>{t('reportMoved.title')}</h2>
      <p>{t('reportMoved.body')}</p>
      <p>
        <ButtonLink variant="primary" size="sm" href="/apps">{t('reportMoved.apps')}</ButtonLink>
      </p>
    </EmptyState>
  );
}
