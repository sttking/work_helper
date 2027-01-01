import { useEffect, useState } from 'react';
import { t } from '../i18n';
import { Button } from '../components/Button';
import { Loading } from '../components/Loading';
import { sessionClock } from '../personal/sessionClock';
import * as auth from './api';
import { LoginPage } from './LoginPage';
import { forgetToken, goToSignIn } from './token';
import './auth.css';

type State =
  | { kind: 'loading' }
  | { kind: 'ask'; request: auth.ConsentRequest; person: auth.SignedIn | null }
  | { kind: 'error' };

/**
 * An outside client (an MCP client) asks for a token in the signed-in person's name. A wrong client or redirect
 * address is written here and never followed; any later error goes back to the client's address.
 */
export function ConsentScreen() {
  const params = new URLSearchParams(window.location.search);
  const [state, setState] = useState<State>({ kind: 'loading' });
  const [pressed, setPressed] = useState<'approve' | 'deny' | 'switch' | null>(null);

  const [switchFailed, setSwitchFailed] = useState(false);

  useEffect(() => {
    auth.consentRequest(params).then(
      // The account may be one left signed in here, so it is named before the person allows anything.
      (request) => auth.signedInAccount().then((person) => setState({ kind: 'ask', request, person })),
      (e: unknown) => {
        if (e instanceof auth.AuthError && e.code === 'auth.required') goToSignIn();
        else if (e instanceof auth.AuthError && e.location) window.location.assign(e.location);
        else setState({ kind: 'error' });
      },
    );
  }, []);

  const decide = async (approve: boolean) => {
    setPressed(approve ? 'approve' : 'deny');
    try {
      window.location.assign((await auth.decide(approve, params)).location);
    } catch (e) {
      if (e instanceof auth.AuthError && e.location) window.location.assign(e.location);
      else setState({ kind: 'error' });
    } finally {
      setPressed(null);
    }
  };

  // Signing in again comes back to this same request, which is still unanswered.
  const switchAccount = async () => {
    setPressed('switch');
    setSwitchFailed(false);
    if (await auth.logout()) {
      // Another open tab would otherwise go on under the next account: the sign-in cookie is shared.
      sessionClock.markSignedOut();
      forgetToken();
      goToSignIn(true);
      return;
    }
    setPressed(null);
    setSwitchFailed(true);
  };

  return (
    <LoginPage testId={`consent-${state.kind}`}>
      {state.kind === 'loading' && <Loading />}
      {state.kind === 'error' && (
        <>
          <p className="login-step-title login-consent-heading">{t('auth.consent.error.heading')}</p>
          <p className="login-consent-line">{t('auth.consent.error.hint')}</p>
        </>
      )}
      {state.kind === 'ask' && (
        <>
          <p className="login-step-title login-consent-heading">{t('auth.consent.heading', { client: state.request.clientName })}</p>
          <div className="login-consent-account" data-testid="consent-account">
            <span className="login-consent-account__label">{t('auth.consent.account')}</span>
            {state.person && <strong className="login-consent-account__id">{state.person.loginId}</strong>}
            {state.person?.name && <span className="login-consent-account__name">{state.person.name}</span>}
            <Button variant="secondary" size="sm" busy={pressed === 'switch'} disabled={pressed !== null}
              onClick={() => void switchAccount()} data-testid="consent-switch">
              {t('auth.consent.switch')}
            </Button>
            {switchFailed && <span className="error-message" role="alert">{t('auth.consent.switch.failed')}</span>}
          </div>
          <p className="login-consent-body">{t('auth.consent.body')}</p>
          <p className="login-consent-line">{t('auth.consent.scope')}</p>
          <p className="login-consent-line">{t('auth.consent.resource', { value: state.request.resource })}</p>
          <p className="login-consent-line login-consent-line--last">{t('auth.consent.redirect', { value: state.request.redirectUri })}</p>
          <div className="form-space-y-6">
            <Button variant="primary" size="lg" full busy={pressed === 'approve'} disabled={pressed !== null} onClick={() => decide(true)}>
              {t('auth.consent.approve')}
            </Button>
            <Button variant="secondary" size="lg" full busy={pressed === 'deny'} disabled={pressed !== null} onClick={() => decide(false)}>
              {t('auth.consent.deny')}
            </Button>
          </div>
        </>
      )}
    </LoginPage>
  );
}
