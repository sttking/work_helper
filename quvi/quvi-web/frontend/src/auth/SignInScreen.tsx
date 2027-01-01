import { useEffect, useState, type FormEvent, type KeyboardEvent, type ReactNode } from 'react';
import { t, type StringKey } from '../i18n';
import { Button, ButtonLink } from '../components/Button';
import { Logo } from '../components/Logo';
import { cx } from '../components/cx';
import * as auth from './api';
import { EnrollQr, LoginPage } from './LoginPage';
import { SignupForm, type SignupValues } from './SignupForm';
import { EyeClosed, EyeOpen, Warning } from './glyphs';
import './auth.css';

type Stage =
  | { kind: 'password' }
  | { kind: 'signup' }
  | { kind: 'secondFactor'; ticket: string }
  | { kind: 'enroll'; ticket: string; secret?: string; uri?: string }
  | { kind: 'recovery'; codes: string[]; then: auth.Step }
  | { kind: 'changePassword'; ticket: string };

// A code in the address (`?error=`) is drawn only when known — drawing the value itself would let any link put any text here.
const ERRORS: Record<string, StringKey> = {
  'auth.invalidCredentials': 'auth.error.invalidCredentials',
  'auth.paused': 'auth.error.paused',
  'auth.passwordLoginOff': 'auth.error.passwordLoginOff',
  'auth.accountUnavailable': 'auth.error.accountUnavailable',
  'auth.invalidSecondFactor': 'auth.error.invalidSecondFactor',
  'auth.ticketExpired': 'auth.error.ticketExpired',
  'auth.weakPassword': 'auth.error.weakPassword',
  'auth.idpFailed': 'auth.error.idpFailed',
  'auth.idpDomainNotAllowed': 'auth.error.idpDomainNotAllowed',
  'auth.signupUnavailable': 'auth.error.signupUnavailable',
  'auth.signupIdTaken': 'auth.error.signupIdTaken',
  'auth.invalidRequest': 'auth.error.invalidRequest',
};

function messageOf(code: string): string {
  return t(ERRORS[code] ?? 'auth.error.other');
}

/** Only a path on this origin — a sign-in never sends the person somewhere else. */
export function returnTarget(search: string): string {
  const to = new URLSearchParams(search).get('returnTo');
  return to && to.startsWith('/') && !to.startsWith('//') && !to.startsWith('/\\') ? to : '/';
}

/**
 * Sign-in (`/login`) and signup (`/signup`): password (or the IdP), then the second factor or its enrolment, then a
 * forced password change — each step quring's, each screen web_quvi's.
 */
export function SignInScreen({ start = 'password' }: { start?: 'password' | 'signup' }) {
  const [options, setOptions] = useState<auth.Options | null>(null);
  const [stage, setStage] = useState<Stage>({ kind: start });
  const [error, setError] = useState<string | null>(() => {
    const code = new URLSearchParams(window.location.search).get('error');
    return code ? messageOf(code) : null;
  });
  const [busy, setBusy] = useState(false);
  // Signed in: the page changes under the button, which stays locked until then so it is not pressed twice.
  const [leaving, setLeaving] = useState(false);
  const returnTo = returnTarget(window.location.search);
  const back = (path: '/login' | '/signup') => `${path}?returnTo=${encodeURIComponent(returnTo)}`;

  useEffect(() => {
    auth.options().then((o) => {
      setOptions(o);
      // `/signup` on a deployment that has not opened it is the sign-in screen — hiding only the link would leave the address.
      if (!o.signup) setStage((s) => (s.kind === 'signup' ? { kind: 'password' } : s));
    }, () => setOptions({ passwordLogin: true, signup: false }));
  }, []);

  const next = (step: auth.Step) => {
    if (step.recoveryCodes && step.recoveryCodes.length > 0) {
      setStage({ kind: 'recovery', codes: step.recoveryCodes, then: { ...step, recoveryCodes: undefined } });
      return;
    }
    switch (step.status) {
      case 'signedIn':
        setLeaving(true);
        window.location.assign(returnTo);
        return;
      case 'secondFactor':
        setStage({ kind: 'secondFactor', ticket: step.ticket ?? '' });
        return;
      case 'enrollSecondFactor':
        setStage({ kind: 'enroll', ticket: step.ticket ?? '' });
        return;
      case 'changePassword':
        setStage({ kind: 'changePassword', ticket: step.ticket ?? '' });
    }
  };

  const run = async (action: () => Promise<void>) => {
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (e) {
      setError(messageOf(e instanceof auth.AuthError ? e.code : ''));
    } finally {
      setBusy(false);
    }
  };

  useEffect(() => {
    if (stage.kind !== 'enroll' || stage.secret) return;
    run(async () => {
      const started = await auth.beginEnrollment(stage.ticket);
      setStage({ kind: 'enroll', ticket: started.ticket, secret: started.secret, uri: started.otpauthUri });
    });
  }, [stage]);

  // Signup is sign-in, as on web_quvi: the new account goes through the same steps a password sign-in does.
  const signup = (v: SignupValues) => {
    setBusy(true);
    setError(null);
    auth.signup(v.signupCode, v.loginId, v.name || v.loginId, v.password).then(
      () => auth.login(v.loginId, v.password).then(
        (step) => {
          setBusy(false);
          next(step);
        },
        () => {
          // The account exists from here on — sending the form back would be refused as a taken id.
          setBusy(false);
          setError(t('auth.error.signupDone'));
          setStage({ kind: 'password' });
        },
      ),
      (e: unknown) => {
        setBusy(false);
        setError(messageOf(e instanceof auth.AuthError ? e.code : ''));
      },
    );
  };

  const submit = (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    if (busy || leaving) return;
    const form = new FormData(e.currentTarget);
    const value = (name: string) => String(form.get(name) ?? '');
    if (stage.kind === 'password') {
      run(async () => next(await auth.login(value('loginId'), value('password'))));
    } else if (stage.kind === 'secondFactor') {
      run(async () => next(await auth.secondFactor(stage.ticket, value('code'))));
    } else if (stage.kind === 'enroll') {
      run(async () => next(await auth.confirmEnrollment(stage.ticket, value('code'))));
    } else if (stage.kind === 'changePassword') {
      if (value('password') !== value('confirm')) {
        setError(t('auth.passwordChange.mismatch'));
        return;
      }
      run(async () => next(await auth.changePassword(stage.ticket, value('password'))));
    }
  };

  if (stage.kind === 'password') {
    return <PasswordSignIn options={options} error={error} busy={busy || leaving} returnTo={returnTo} signupHref={back('/signup')} onSubmit={submit} />;
  }
  if (stage.kind === 'signup') {
    return <SignupForm busy={busy || leaving} error={error} loginHref={back('/login')} onSubmit={signup} />;
  }

  const stepError = error && <div className="error-message" role="alert">{error}</div>;
  const codeField = (
    <div className="signup-field">
      <input type="text" id="otp" name="code" placeholder=" " required autoFocus autoComplete="one-time-code" inputMode="text" maxLength={16} />
      <label htmlFor="otp">{t('auth.secondFactor.code')}</label>
    </div>
  );
  const submitButton = (label: StringKey, disabled = false) => (
    <Button variant="primary" size="lg" full type="submit" busy={busy || leaving} disabled={disabled}>{t(label)}</Button>
  );
  const backToLogin = (
    <div className="login-signup-link">
      <a href={back('/login')}>{t('auth.backToLogin')}</a>
    </div>
  );

  return (
    <LoginPage testId={`auth-${stage.kind}`}>
      {stage.kind === 'secondFactor' && (
        <>
          <p className="login-step-title">{t('auth.secondFactor.heading')}</p>
          <p className="login-step-desc">{t('auth.secondFactor.desc')}</p>
          <StepForm onSubmit={submit} testId="form-secondFactor">
            {codeField}
            {submitButton('auth.secondFactor.submit')}
            {stepError}
          </StepForm>
          {backToLogin}
        </>
      )}
      {stage.kind === 'enroll' && (
        <>
          <p className="login-step-title">{t('auth.enroll.heading')}</p>
          <p className="login-step-desc login-step-desc--tight">{t('auth.enroll.requiredDesc')}</p>
          {stage.uri && <EnrollQr uri={stage.uri} />}
          {stage.secret && (
            <>
              <p className="login-qr-manual">{t('auth.enroll.qrManual')}</p>
              <p className="login-qr-secret" data-testid="enroll-secret">{stage.secret}</p>
            </>
          )}
          <StepForm onSubmit={submit} testId="form-enroll">
            {codeField}
            {submitButton('auth.enroll.submit', !stage.secret)}
            {stepError}
          </StepForm>
          {backToLogin}
        </>
      )}
      {stage.kind === 'recovery' && (
        <>
          <p className="login-step-title">{t('auth.recovery.heading')}</p>
          <p className="login-step-desc login-step-desc--tight">{t('auth.recovery.desc')}</p>
          <ul className="login-recovery-codes" data-testid="recovery-codes">
            {stage.codes.map((c) => <li key={c}>{c}</li>)}
          </ul>
          {/* Enrolment may be followed by a forced password change — then the codes lead there, not out. */}
          {stage.then.status === 'signedIn' ? (
            <ButtonLink variant="primary" size="lg" full href={returnTo}>{t('auth.recovery.continue')}</ButtonLink>
          ) : (
            <Button variant="primary" size="lg" full onClick={() => next(stage.then)}>{t('auth.recovery.continue')}</Button>
          )}
        </>
      )}
      {stage.kind === 'changePassword' && (
        <>
          <p className="login-step-title login-step-title--alone">{t('auth.passwordChange.heading')}</p>
          <StepForm onSubmit={submit} testId="form-changePassword">
            <div className="signup-field">
              <input type="password" id="newPassword" name="password" placeholder=" " required autoFocus minLength={8} autoComplete="new-password" />
              <label htmlFor="newPassword">{t('auth.passwordChange.new')}</label>
            </div>
            <div className="signup-field">
              <input type="password" id="newPasswordConfirm" name="confirm" placeholder=" " required minLength={8} autoComplete="new-password" />
              <label htmlFor="newPasswordConfirm">{t('auth.passwordChange.confirm')}</label>
            </div>
            {submitButton('auth.passwordChange.submit')}
            {stepError}
          </StepForm>
          {backToLogin}
        </>
      )}
    </LoginPage>
  );
}

function StepForm({ onSubmit, testId, children }: { onSubmit: (e: FormEvent<HTMLFormElement>) => void; testId: string; children: ReactNode }) {
  return <form className="form-space-y-6" onSubmit={onSubmit} data-testid={testId}>{children}</form>;
}

interface PasswordProps {
  options: auth.Options | null;
  error: string | null;
  busy: boolean;
  returnTo: string;
  signupHref: string;
  onSubmit: (e: FormEvent<HTMLFormElement>) => void;
}

/** web_quvi's login.html: the logo at the top left, and a card of two fields, the reason and one primary button. */
function PasswordSignIn({ options, error, busy, returnTo, signupHref, onSubmit }: PasswordProps) {
  const [visible, setVisible] = useState(false);
  const [caps, setCaps] = useState(false);
  const passwordForm = options?.passwordLogin !== false;
  const capsFrom = (e: KeyboardEvent<HTMLInputElement>) => setCaps(e.getModifierState?.('CapsLock') ?? false);
  // The reason stands between the password and the button, pushing the button down — where the person just pressed.
  const errorLine = error && <div id="errorMessage" className="error-message login-error" role="alert">{error}</div>;

  return (
    <main className="login-page login-page--plain" data-testid="auth-password">
      <a className="login-brand" href="/">
        <Logo className="login-brand__logo" />
      </a>
      <div className="login-wrapper">
        <div className="login-card">
          {passwordForm && (
            <form id="loginForm" className="login-form" onSubmit={onSubmit} data-testid="form-password">
              <input type="text" id="userId" name="loginId" className="login-input" placeholder={t('auth.login.loginId.placeholder')}
                aria-label={t('auth.login.loginId')} autoComplete="username" required autoFocus />
              <div className="input-group">
                <div className="login-field">
                  <input type={visible ? 'text' : 'password'} id="password" name="password" className="login-input login-input--affix"
                    placeholder={t('auth.login.password.placeholder')} aria-label={t('auth.login.password')}
                    autoComplete="current-password" required onKeyDown={capsFrom} onKeyUp={capsFrom} />
                  <button type="button" id="passwordToggle" className="login-field__toggle" tabIndex={-1}
                    aria-label={t('auth.login.showPassword')} aria-pressed={visible} onClick={() => setVisible((v) => !v)}>
                    {visible ? <EyeClosed /> : <EyeOpen />}
                  </button>
                </div>
                <div id="capsWarning" className={cx('caps-warning', caps && 'visible')}>
                  <Warning />
                  <span>{t('auth.login.capsLock')}</span>
                </div>
              </div>
              {errorLine}
              <Button variant="primary" size="lg" full type="submit" id="loginBtn" className="btn-login" busy={busy}>
                {t('auth.login.submit')}
              </Button>
            </form>
          )}

          {/* With no form, the IdP's reason for a failure still stands — the same line, without the form. */}
          {!passwordForm && errorLine}

          {options?.idpName && (
            <div className="sso-login">
              {passwordForm && <div className="sso-login__divider">{t('auth.login.or')}</div>}
              <ButtonLink variant={passwordForm ? 'secondary' : 'primary'} size="lg" full className="sso-login__button"
                href={auth.idpStart(returnTo)} data-testid="idp">
                {t('auth.login.idp', { name: options.idpName })}
              </ButtonLink>
            </div>
          )}

          {options?.signup && (
            <div className="login-signup-link">
              {t('auth.login.noAccount')} <a href={signupHref} data-testid="signup-link">{t('auth.login.signup')}</a>
            </div>
          )}
        </div>
      </div>
    </main>
  );
}
