import { useEffect, useState, type FormEvent } from 'react';
import { t, type StringKey } from '../i18n';
import { cx } from '../components/cx';
import { Logo } from '../components/Logo';
import { ArrowRight, Check, ErrorCircle, EyeClosed, EyeOpen } from './glyphs';

// What the screen refuses is only what the server would refuse with the same words — a taken id is the server's to say.
// The id rule is quring's (LoginService.LOGIN_ID), so it lets `@` through where web_quvi's did not.
export const ID_PATTERN = /^[A-Za-z0-9._@-]+$/;
const MIN_ID = 3;
const MIN_PW = 8;

/** Length and kinds of character. Strength is advice only; length is the one thing that blocks, as on the server. */
export function scoreOf(v: string): number {
  if (!v) return 0;
  let score = 0;
  if (v.length >= MIN_PW) score++;
  if (v.length >= 12) score++;
  if (/[a-z]/.test(v) && /[A-Z]/.test(v)) score++;
  if (/\d/.test(v) && /[^A-Za-z0-9]/.test(v)) score++;
  return Math.min(score, 4);
}

// neutral is "not finished typing", not "wrong" — a value still being typed is not painted red.
type Mark = { state: 'ok' | 'bad' | 'neutral'; message: string };

function userIdMark(raw: string, touched: boolean): Mark {
  const v = raw.trim();
  if (v.length === 0) {
    return touched ? { state: 'bad', message: t('auth.signup.userId.empty') } : { state: 'neutral', message: t('auth.signup.userId.hint') };
  }
  if (v.length < MIN_ID) return { state: 'neutral', message: t('auth.signup.userId.hint') };
  if (!ID_PATTERN.test(v)) return { state: 'bad', message: t('auth.signup.userId.invalid') };
  return { state: 'ok', message: t('auth.signup.userId.ok') };
}

function passwordMark(v: string, touched: boolean): Mark {
  if (v.length === 0) {
    return touched ? { state: 'bad', message: t('auth.signup.password.empty') } : { state: 'neutral', message: t('auth.signup.password.hint') };
  }
  if (v.length < MIN_PW) return { state: 'neutral', message: t('auth.signup.password.tooShort', { min: MIN_PW, now: v.length }) };
  return { state: 'ok', message: t(`auth.signup.password.strength.${scoreOf(v)}` as StringKey) };
}

function confirmMark(v: string, password: string, touched: boolean): Mark {
  if (v.length === 0) {
    return touched ? { state: 'bad', message: t('auth.signup.confirm.empty') } : { state: 'neutral', message: t('auth.signup.confirm.hint') };
  }
  if (v !== password) return { state: 'bad', message: t('auth.signup.confirm.mismatch') };
  return { state: 'ok', message: t('auth.signup.confirm.ok') };
}

export interface SignupValues {
  signupCode: string;
  loginId: string;
  name: string;
  password: string;
}

interface Props {
  busy: boolean;
  error: string | null;
  loginHref: string;
  onSubmit: (values: SignupValues) => void;
}

type Field = 'userId' | 'password' | 'confirm';

/** web_quvi's signup.html: the brand panel on the left, the account form with feedback as you type on the right. */
export function SignupForm({ busy, error, loginHref, onSubmit }: Props) {
  // An invite link (`/signup?code=…`) opens with the code filled in.
  const [fromLink] = useState(() => new URLSearchParams(window.location.search).get('code') ?? '');
  const [signupCode, setSignupCode] = useState(fromLink);
  const [userId, setUserId] = useState('');
  const [name, setName] = useState('');
  const [password, setPassword] = useState('');
  const [confirm, setConfirm] = useState('');
  const [visible, setVisible] = useState(false);
  // A field is "touched" from its blur until the next keystroke — as signup.js checks with touched on blur only.
  const [touched, setTouched] = useState<Record<Field, boolean>>({ userId: false, password: false, confirm: false });
  const [confirmTyped, setConfirmTyped] = useState(false);

  // The code is a secret like a password: off the address bar and history, or it leaks through back-lists, bookmarks
  // and shared screens along with the roles and Universe it carries.
  useEffect(() => {
    const url = new URL(window.location.href);
    if (!url.searchParams.has('code')) return;
    url.searchParams.delete('code');
    window.history.replaceState(null, '', url.pathname + url.search + url.hash);
  }, []);

  const typed = (field: Field) => setTouched((prev) => ({ ...prev, [field]: false }));
  const blurred = (field: Field) => setTouched((prev) => ({ ...prev, [field]: true }));

  const idMark = userIdMark(userId, touched.userId);
  const pwMark = passwordMark(password, touched.password);
  const confirmShown = confirmTyped || touched.confirm;
  const cfMark = confirmShown ? confirmMark(confirm, password, touched.confirm) : { state: 'neutral' as const, message: t('auth.signup.confirm.hint') };
  const codeMark: Mark = fromLink.trim() !== '' ? { state: 'ok', message: t('auth.signup.code.filled') } : { state: 'neutral', message: t('auth.signup.code.hint') };

  // The code's shape is not checked — only the server knows whether it is good, so only an empty one is held back.
  const submittable = signupCode.trim().length > 0
    && userId.trim().length >= MIN_ID && ID_PATTERN.test(userId.trim())
    && password.length >= MIN_PW
    && confirm === password;

  const submit = (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    if (!submittable) {
      setTouched({ userId: true, password: true, confirm: true });
      setConfirmTyped(true);
      return;
    }
    onSubmit({ signupCode: signupCode.trim(), loginId: userId.trim(), name: name.trim(), password });
  };

  const field = (mark: Mark) => cx('signup-field', mark.state === 'ok' && 'is-ok', mark.state === 'bad' && 'is-bad');
  const hint = (mark: Mark, id: string) => (
    <p className={cx('signup-hint', mark.state === 'bad' && 'is-bad')} id={id}>{mark.message}</p>
  );
  const ok = (
    <span className="field-affix">
      <span className="field-ok" aria-hidden="true"><Check /></span>
    </span>
  );

  return (
    <main className="signup-page" data-testid="auth-signup">
      <div className="signup-shell">
        <aside className="signup-aside">
          <div className="signup-aurora" aria-hidden="true"><span /><span /><span /></div>
          <div className="signup-brand">
            <Logo onBrand />
          </div>
          <h1 className="signup-headline">
            {t('auth.signup.headline.lead')}<br /><em>{t('auth.signup.headline.em')}</em>{t('auth.signup.headline.tail')}
          </h1>
          <p className="signup-aside-footer">{t('auth.signup.footer')}</p>
        </aside>

        <section className="signup-main">
          <h2 className="signup-title">{t('auth.signup.createAccount')}</h2>
          <p className="signup-desc">{t('auth.signup.desc')}</p>

          {error && (
            <div className="signup-error" role="alert">
              <ErrorCircle />
              <span>{error}</span>
            </div>
          )}

          <form className="signup-form" onSubmit={submit} noValidate>
            <div className={field(codeMark)}>
              <input type="text" id="signupCode" name="signupCode" placeholder=" " autoComplete="off" maxLength={64} required
                value={signupCode} onChange={(e) => setSignupCode(e.target.value)} aria-describedby="signupCode-hint" />
              <label htmlFor="signupCode">{t('auth.signup.code')}</label>
              {hint(codeMark, 'signupCode-hint')}
            </div>

            <div className={field(idMark)}>
              <input type="text" id="userId" name="loginId" placeholder=" " autoComplete="username" required autoFocus
                minLength={MIN_ID} maxLength={100} value={userId} aria-describedby="userId-hint"
                onChange={(e) => { setUserId(e.target.value); typed('userId'); }} onBlur={() => blurred('userId')} />
              <label htmlFor="userId">{t('auth.signup.userId')}</label>
              {ok}
              {hint(idMark, 'userId-hint')}
            </div>

            <div className="signup-field">
              <input type="text" id="userNm" name="name" placeholder=" " autoComplete="name" maxLength={100}
                value={name} onChange={(e) => setName(e.target.value)} aria-describedby="userNm-hint" />
              <label htmlFor="userNm">{t('auth.signup.name')}</label>
              <p className="signup-hint" id="userNm-hint">{t('auth.signup.name.hint')}</p>
            </div>

            <div className={field(pwMark)}>
              <input type={visible ? 'text' : 'password'} id="password" name="password" placeholder=" " autoComplete="new-password"
                required minLength={MIN_PW} maxLength={72} value={password} aria-describedby="password-hint"
                onChange={(e) => { setPassword(e.target.value); typed('password'); }} onBlur={() => blurred('password')} />
              <label htmlFor="password">{t('auth.signup.password')}</label>
              <span className="field-affix">
                <button type="button" tabIndex={-1} aria-label={t('auth.login.showPassword')} aria-pressed={visible}
                  onClick={() => setVisible((v) => !v)}>
                  {visible ? <EyeOpen /> : <EyeClosed />}
                </button>
              </span>
              <div className="signup-strength" data-score={scoreOf(password)} aria-hidden="true"><i /><i /><i /><i /></div>
              {hint(pwMark, 'password-hint')}
            </div>

            <div className={field(cfMark)}>
              <input type={visible ? 'text' : 'password'} id="passwordConfirm" name="passwordConfirm" placeholder=" "
                autoComplete="new-password" required value={confirm} aria-describedby="passwordConfirm-hint"
                onChange={(e) => { setConfirm(e.target.value); setConfirmTyped(true); typed('confirm'); }}
                onBlur={() => blurred('confirm')} />
              <label htmlFor="passwordConfirm">{t('auth.signup.confirm')}</label>
              {ok}
              {hint(cfMark, 'passwordConfirm-hint')}
            </div>

            <button type="submit" className={cx('signup-submit', busy && 'button--busy')} disabled={!submittable || busy}
              aria-busy={busy || undefined} data-testid="signup-submit">
              <span>{t('auth.signup.submit')}</span>
              <ArrowRight />
            </button>
          </form>

          <p className="signup-foot">
            {t('auth.signup.haveAccount')} <a href={loginHref}>{t('auth.signup.login')}</a>
          </p>
        </section>
      </div>
    </main>
  );
}
