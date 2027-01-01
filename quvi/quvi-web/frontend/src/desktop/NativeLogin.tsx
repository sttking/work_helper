import { useEffect, useState } from 'react';
import { ButtonLink } from '../components/Button';
import { EmptyState } from '../components/EmptyState';
import { Loading } from '../components/Loading';
import { idpStart, options } from '../auth/api';
import { signedOut } from '../auth/token';
import { t } from '../i18n';
import { handoverCode } from './api';

/** The address the desktop app opens in the system browser to take the sign-in it needs. */
export const NATIVE_LOGIN_PATH = '/native/login';

// What the app sends: its own name for itself, a state it checks on the way back, and the PKCE challenge of the verifier it holds.
const STATE = /^[A-Za-z0-9_-]{16,128}$/;
const CHALLENGE = /^[A-Za-z0-9_-]{43}$/;

/**
 * Where a browser with no sign-in goes when the person chose the identity provider in the app already (`via=idp`): straight there, not
 * to the sign-in page to choose again. Null when it has a sign-in, or the deployment has no provider.
 */
async function straightToIdp(q: URLSearchParams): Promise<string | null> {
  if (q.get('via') !== 'idp' || !(await signedOut())) return null;
  const { idpName } = await options();
  if (!idpName) return null;
  // Back here without `via`: a browser that keeps no sign-in then ends on the sign-in page and not in a circle.
  const back = new URLSearchParams(q);
  back.delete('via');
  return idpStart(`${NATIVE_LOGIN_PATH}?${back}`);
}

type Standing = { kind: 'working' } | { kind: 'ready'; href: string } | { kind: 'refused' } | { kind: 'failed' };

/**
 * The page the app's sign-in passes through. The person is signed in here already (a person who is not goes to sign in and
 * comes back to this address); the page asks for a one-time code for the app's challenge and moves on to the app's own
 * address with it. The code is the only thing handed over, and only to the app address; nothing about it is drawn.
 */
export function NativeLogin() {
  const [standing, setStanding] = useState<Standing>({ kind: 'working' });

  useEffect(() => {
    const q = new URLSearchParams(window.location.search);
    const state = q.get('state') ?? '';
    const challenge = q.get('challenge') ?? '';
    if (q.get('client') !== 'desktop' || !STATE.test(state) || !CHALLENGE.test(challenge)) {
      setStanding({ kind: 'refused' });
      return;
    }
    let live = true;
    const handOver = async () => {
      const idp = await straightToIdp(q).catch(() => null);
      if (!live) return;
      if (idp !== null) {
        window.location.assign(idp);
        return;
      }
      const code = await handoverCode(challenge);
      if (live) {
        const href = `quring://auth?code=${encodeURIComponent(code)}&state=${encodeURIComponent(state)}`;
        setStanding({ kind: 'ready', href });
        window.location.assign(href);
      }
    };
    handOver().catch(() => { if (live) setStanding({ kind: 'failed' }); });
    return () => { live = false; };
  }, []);

  if (standing.kind === 'working') return <Loading />;
  return (
    <EmptyState>
      <h2>{t(standing.kind === 'ready' ? 'desktop.login.title' : 'desktop.login.failedTitle')}</h2>
      <p>{t(`desktop.login.${standing.kind === 'ready' ? 'line' : standing.kind}`)}</p>
      {standing.kind === 'ready' && (
        <p><ButtonLink variant="primary" size="sm" href={standing.href}>{t('desktop.login.open')}</ButtonLink></p>
      )}
    </EmptyState>
  );
}
