import { useEffect, useState } from 'react';
import { authFetch } from '../auth/token';
import { Loading } from '../components/Loading';
import { LinkUnavailable, shapedId, type LinkReason } from './LinkUnavailable';

export const RESULT_FILE_PATH = /^\/files\/(rows|workspace|notified)\/([^/]+)\/?$/;

/**
 * A result file link opened in the address bar. The sign-in cookie does not go to this address, so the screen trades its
 * access token for a short ticket and comes back with it; the server then hands over the file. Not signed in, the person
 * signs in and returns here (`authFetch`).
 */
export function ResultFileScreen() {
  const [reason, setReason] = useState<LinkReason | null>(null);
  const [errorId, setErrorId] = useState<string | null>(null);

  useEffect(() => {
    const link = RESULT_FILE_PATH.exec(window.location.pathname);
    if (!link) {
      setReason('failed');
      return;
    }
    let live = true;
    authFetch('/api/result-files/ticket', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ kind: link[1], token: decodeURIComponent(link[2]) }),
    }).then(
      async (res) => {
        if (!live) return;
        const body = res.ok ? ((await res.json()) as { ticket?: unknown }) : null;
        if (typeof body?.ticket === 'string') {
          window.location.replace(`${window.location.pathname}?ticket=${encodeURIComponent(body.ticket)}`);
        } else if (res.status !== 401) {
          setErrorId(shapedId(res.headers.get('X-Request-Id')));
          setReason(res.status === 503 ? 'unreachable' : 'failed');
        }
      },
      () => { if (live) setReason('unreachable'); },
    );
    return () => { live = false; };
  }, []);

  return reason === null ? <Loading /> : <LinkUnavailable reason={reason} errorId={errorId} />;
}
