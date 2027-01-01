# yf34q8. Only a verified daquv.com Google account gets a session, and only after pressing the button — Decision Record

> Date: 2026-08-11
> Affects: `../spec/web_auth.md` (I2, I3, I4, I6) · `server/src/auth/{google-oidc-user.service,google-login.service,dev-form-login,session}.ts` · `server/src/controllers/{auth,login}.controller.ts`
> Written 2026-10-01 from the spec §2 that #606 deleted (#608); the decision is older than this record.

## 0. Summary / TL;DR

The web is entered with a Google account on the `daquv.com` domain, and our own code checks the domain again after
Google has. The session's principal is the verified email, not Google's numeric `sub`. Since 2026-09-18 `/login` always
draws our own screen, and Google is reached only by pressing its button. On the same day the prod emergency form login
was removed: a username and password are accepted on the dev and test profiles only.

## 1. Context

**2026-08-11** (f0271f17, 7861b31d). The web screens (발화 이력, the PR 라우팅 board, 배포 현황, 분기 대장) are an
internal tool on a public domain. Until that day, one admin account hardcoded in a configuration file guarded all of
them. The move to Google OIDC set four things:

- **The domain.** The GCP consent screen for the `q-play-web-login` client was made Internal, so Google offers only
  accounts in the `daquv.com` organization.
- **The front door.** `/login` redirected straight to Google. It drew a screen only for `?error`, so a failed login
  did not loop; for `?logout`, so the Google session did not log the person straight back in; and for `?form`.
- **The form.** It stayed as dev's only way in, and as a prod emergency backdoor for a Google outage. The backdoor was
  off by default: with `ADMIN_PASSWORD` unset, no account existed. The form account was always admin and had no
  domain check.
- **The name.** The board's audit records and the "내 이력" link took the logged-in principal's name as it was. OIDC's
  default name is Google's numeric `sub`.

**2026-08-21** (spec 301e015d). It was confirmed why the server checks the domain at all: the consent screen's
Internal setting can be changed in the GCP console, so the server's check is the defence against a change or a
mistake there. The allowed domain is a code constant, not a configuration value, also on purpose: the company domain
will not change. In the same review the form account was named a candidate for removal (#378).

**2026-09-18.** Two changes moved the decision.

- **The form (#378, PR #379).** The chat screen (#377) was coming to the web. One always-admin form account with no
  domain check would then open every person's conversations. The first commit removed the form everywhere (516f4f89).
  Twelve minutes later it came back on the dev profile only (fe7e0854). dev binds to 127.0.0.1, so Google login
  there would need a localhost redirect URI registered per account. That effort was judged not worth spending.
- **The front door (PR #415, 964db971).** The redirect meant the first thing anyone saw was Google's account picker,
  not the product. It was decided that opening the app shows a login screen first, as an app does.

## 2. Decision

What holds now, in the TypeScript server, which took over the login on 2026-09-29:

1. **Google is one check, our code is the second.** `GoogleOidcUserService` refuses an email that is missing or that,
   lowercased, does not end in `@daquv.com` (a constant in the code). It refuses whatever the consent screen let
   through. The ID token is verified and `email_verified` must be true; one service owns the domain rule for every
   path. Both points were decided when that server took over the login and are not repeated here.
2. **`/login` always draws our screen**, the same on a phone and a PC: the logo and a "Google 계정으로 로그인" button.
   Only that button goes to `/oauth2/authorization/google`, and from there to Google. A failure (`?error`) or a
   logout (`?logout`) adds one line to the same screen. With the Google keys empty, the screen shows only a notice
   (how empty keys are handled is not part of this record).
3. **No form login in prod.** `DevFormLogin` exists only on the `dev` and `test` profiles, so in prod there is no form
   account, no password check and no endpoint for one. Its code says the prod form must not come back.
4. **The session's principal is the verified email.** The login writes the email as the session row's
   `principal_name`. `SessionGuard` reads it back as the request's identity, and every request re-derives the role
   from it. The audit interceptor records
   it as the actor. Google's `sub` is not stored.

This record sets no number. `@daquv.com` is a constant, not a tunable.

## 3. Alternatives

- **The Internal consent screen alone.** One setting in the GCP console would be the whole boundary, and a change
  or a mistake there would let other accounts in. Rejected (confirmed 2026-08-21).
- **The allowed domain as configuration.** Rejected: the company domain will not change (confirmed
  2026-08-21).
- **`/login` forwards straight to Google**, with screens only for `?error`, `?logout` and `?form`. This was the
  2026-08-11 design, displaced on 2026-09-18. Without the automatic forward there is no failure loop and no instant
  re-login, by construction. The two special cases are no longer needed.
- **A prod emergency form behind `ADMIN_PASSWORD`, off by default.** This was the 2026-08-11 design, removed on
  2026-09-18 (#378). An always-admin account with no domain check opens everyone's conversations once chat is on the
  web. No prod path is kept for a Google outage.
- **No form on dev either** (516f4f89, reverted within the hour). That would have required registering a localhost
  redirect URI for every account's dev. Declined (decided 2026-09-18).
- **OIDC's default principal, the numeric `sub`.** The audit log and every lookup keyed by the logged-in person would
  hold a number no one can read. Rejected on 2026-08-11.

## 4. Consequences

- **A Google outage locks everyone out of prod.** This was accepted on 2026-09-18 when the backdoor went.
- **The dev form stopped being a way in when the Java app went.** When the TypeScript server took over `/login` and
  the Java app was deleted (#753, merged 2026-09-30 as #807), the server drew no form and had no password encoder to
  check one with (bcrypt was not a dependency); the dev login page pointed to Google instead. The 2026-09-18 reason
  for keeping the form on dev stopped giving dev a way in then. Whether dev gets bcrypt or the per-account redirect
  URIs is not decided here.
