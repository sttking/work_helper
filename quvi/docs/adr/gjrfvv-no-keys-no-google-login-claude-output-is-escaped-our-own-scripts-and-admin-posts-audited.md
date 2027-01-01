# gjrfvv. Without its keys there is no Google login; screens escape what claude wrote and load only our own scripts; every admin post is audited — Decision Record

> Date: 2026-08-11
> Affects: `../spec/web_auth.md` (I1 · I11 · I12 · I15 · §5 the audit log screen · §6) · `server/src/config/google-oauth.properties.ts` · `server/src/controllers/{auth,login}.controller.ts` · `server/src/auth/security.config.ts` (`CONTENT_SECURITY_POLICY`) · `server/src/app.ts` (`securityHeaders`) · `web/src/chat/Markdown.tsx` · `server/src/config/{admin-audit.interceptor,web-mvc.config}.ts` · `server/src/controllers/admin-audit.controller.ts` · `server/src/java-routes.spec.ts` · [yf34q8](yf34q8-only-a-verified-daquv-google-account-gets-a-session.md)
> Written 2026-10-01 from the spec §2 that #606 deleted (#608); the decision is older than this record.

## 0. Summary / TL;DR

Three decisions about the web door, beside the login rules in
[yf34q8](yf34q8-only-a-verified-daquv-google-account-gets-a-session.md):

- **No Google keys, no Google login** (2026-08-11). The Google path exists only when both the client id and the
  secret are set. Without them the server still boots, and the login screen says that there is no way in.
- **What claude wrote is escaped before it is drawn, and every script is our own** (2026-09-18, #378). Raw HTML in
  markdown is turned into text or dropped, not filtered through a safe-list. Every response carries a CSP that
  blocks other origins but allows inline script and style. Scripts are served from our server, not from a CDN.
- **Every successful admin POST is audited without touching the handlers** (2026-08-11). The record holds the
  actor's email, the path, the parameters with secrets masked, and the status. Since the TypeScript port the
  interceptor is attached per controller, not by path. A test fails any `/admin/gateway` controller that lacks it.

Numbers: the 2000-character parameter cut and the old screen sizes (200 rows, 50 ship rows) are **arbitrary**
(confirmed 2026-08-21). The page sizes that replaced them (50 and 25, fd3047cc) are **not recorded**. The
count of 11 templates and 15 handlers behind `'unsafe-inline'` was **measured** (PR #379); those templates were
deleted with the Java app (#753, 2026-09-30).

## 1. Context

**2026-08-11 — the move to Google OIDC (f0271f17, 3e73fe62).** Until then one admin account in a configuration file
guarded every screen.

- *Empty keys.* Spring's OAuth autoconfiguration dies on startup when the client id is empty. dev had no Google keys
  and had to boot with the form login alone. So the OIDC wiring was done by hand, and only when the keys were present.
- *The audit.* The boards (PR 라우팅, 분기 대장, revert) changed state with no record of who did it. 3e73fe62 added
  `AdminAuditInterceptor` and registered it in `WebMvcConfig` on `/admin/gateway/**`. It recorded every successful
  POST under that path without touching a handler, so a new admin endpoint was covered from its first commit.
  Turning a path into a Korean action name was left to one map in the audit controller. A path missing from the map
  still kept its raw path. A failure to write the record was logged and passed over, so the audit table could not
  block a merge or a revert. On 2026-08-21 it was confirmed that the audit's numbers (the 2000-character cut, 200
  rows, 50 ship rows) had been picked without asking, and could change.

**2026-09-18 — #378, found while reviewing the chat screen (#377).** The issue listed what was already wrong before
chat came to the web:

- `history/version` and `gateway/version-diff` put commonmark's HTML into the page with `th:utext`. commonmark lets
  raw HTML through by default, so a `<script>` or an `onerror=` inside the markdown ran.
- `deploy-info-doc` ran `marked` into `innerHTML`. marked lets raw HTML through too. A code comment that said "marked
  escapes it" was wrong.
- The text was claude's, written from GitHub issues, PR diffs and comments, which anyone outside can write. The
  input cannot be trusted.
- `SecurityConfig` set no headers beyond Spring's defaults, so there was no CSP. `marked` was loaded from jsdelivr
  with no integrity attribute: whatever the CDN served would run.

#378 proposed two choices: escapeHtml *or* a jsoup safe-list on the server with DOMPurify in the browser, and for the
CDN, serving the file ourselves *or* adding SRI. PR #379 took the first option of each:

- 81d14bc5 set commonmark to `escapeHtml(true)` and `sanitizeUrls(true)`, passed `marked`'s output through
  `DOMPurify.sanitize`, and moved `marked` 12.0.2 and DOMPurify 3.2.6 into `static/js/vendor`.
- 516f4f89 added the CSP and `Referrer-Policy`. It allowed `'unsafe-inline'` because 11 templates carried inline
  script and 15 places used inline handlers (**measured**, PR #379). Moving to nonces was declared separate work.
  Images were allowed from any https origin, because avatars come from Google and GitHub.

Why escaping won over a safe-list, and self-serving over SRI, is not recorded beyond the commit's line: serving
the files ourselves "removes the CDN dependency and the missing integrity check".

**2026-09-29 — the TypeScript port (b2502325) lost two of these, and both were found and fixed the same day.**
- *The headers (7e93d4d0, #743).* The port defined `CONTENT_SECURITY_POLICY` and sent it nowhere. Spring Security's
  default headers were gone as well, so the console could be framed.
- *The audit (d253470f, #624).* The port followed PORTING.md's "authorization is never carried by middleware": a
  decorator on the controller, because a path match can be slipped past by an encoded path, a HEAD dispatch or a
  trailing slash. But only one of the nine ported `/admin/gateway` controllers carried the decorator. Every other
  admin change was unlogged until d253470f put it on all of them, together with a test.

## 2. Decision

What holds now:

1. **The Google path exists only with both keys.** `GoogleOauthProperties.isConfigured()` is true only when the
   client id and the secret are both non-blank. Otherwise `/login` draws only the notice. The authorization start
   (`/oauth2/authorization/google`) sends the browser back to `/login?error` instead of to Google. Nothing at boot
   depends on the keys.
2. **Untrusted markdown is never turned into HTML.** The server renders no markdown at all. A screen that showed
   server-rendered markdown now gets the source in its model, and the island draws it. The browser has one renderer,
   `web/src/chat/Markdown.tsx` (react-markdown, #621). It builds React elements from the markdown tree, drops raw
   HTML in the source, and keeps only safe URL schemes. Nothing it draws passes through `innerHTML`, and no
   sanitizer runs. Safety comes from how the elements are built, not from a filtering pass (605750b3 retired
   DOMPurify and `marked` on 2026-09-28).
3. **Every response carries the security headers, set in one place** (`securityHeaders` in `app.ts`, before any
   route).
   - The CSP is `SecurityConfig.CONTENT_SECURITY_POLICY`: `default-src 'self'`; script and style `'self'
     'unsafe-inline'`; images `'self' data: https:`; fonts `'self' data:`; `connect-src 'self'`; frame-ancestors,
     frame-src and object `'none'`; base-uri and form-action `'self'`.
   - Spring's defaults that the port restored also go on every response: `Referrer-Policy:
     strict-origin-when-cross-origin`, nosniff, `X-Frame-Options: DENY`, no-store caching, and HSTS (one year,
     Spring Security's default value) when the edge says the request came over https.
   - A handler may set its own header over these, as docmill's downloads do with a sandbox CSP.
4. **Scripts come from our own server.** The islands are modules under `/app/assets/` and the theme script is
   `/js/theme.js`. No page loads a script from a CDN (grep, 2026-10-01).
5. **Every successful POST to an `/admin/gateway` controller is audited.**
   - `AdminAuditInterceptor` is attached with `@UseInterceptors`, first in each class's list, on all nine
     controllers whose base path is `/admin/gateway`. `java-routes.spec.ts` fails CI for any such controller
     without it. `WebMvcConfig.ADMIN_AUDIT_PATH_PATTERNS` keeps the Java pattern only so that the test can check
     coverage against it.
   - The record holds the time, the actor, the path without its query (cut to the column's 256 characters), the
     body parameters without `_csrf` (cut at 2000 characters, with `apiKey`, `passcode`, `password`, `secret` and
     `token` left as a marker, #489), and the status. A status of 400 or above is not recorded.
   - The actor is the session's principal, which is the verified email
     ([yf34q8](yf34q8-only-a-verified-daquv-google-account-gets-a-session.md) §2 (4); the session itself is
     owned by the Node server, and the role is read per request).
   - A failed write is a warning and does not block the operation.
   - Labels live only in the `LABELS` map in `admin-audit.controller.ts`. An unlabelled path shows as itself. The
     screen now pages the records 50 at a time and ship records 25 at a time (fd3047cc, #621).

## 3. Alternatives

- **Spring's OAuth autoconfiguration** (2026-08-11). Rejected because it dies on startup with an empty client id.
  The Spring reason ended with the Java app (#753). The rule stayed for the same effect: the server boots without
  keys.
- **A jsoup safe-list sanitizer on the server** (#378's alternative). It was not chosen, and why is not recorded. A
  safe-list keeps some HTML and has to be right about which. Escaping keeps none, and the react-markdown renderer
  (#621) builds no HTML from the source at all.
- **Keeping jsdelivr with SRI** (#378's alternative). Rejected for serving the files ourselves (81d14bc5). On
  2026-09-28 (605750b3) the question stopped arising: the islands are built and served by this server.
- **A nonce-based CSP instead of `'unsafe-inline'`.** Deferred on 2026-09-18 as "separate work" (PR #379, scope).
- **Spring's default headers only**, the state before #378. Rejected: there was no CSP and no limit on origins.
- **Recording the audit in each handler.** Rejected on 2026-08-11 for the interceptor: a new endpoint would be
  unaudited until someone remembered.
- **Attaching the interceptor by path in the TypeScript server.** Rejected in the port by PORTING.md's rule. A test
  replaces the "automatically" a path pattern gave.

## 4. Consequences

- **With empty keys in prod, nobody can log in,** and the server comes up anyway. That is by design. On dev, the
  2026-08-11 premise "dev boots and logs in with the form" stopped holding when the Java app and its form login went
  (#753, 2026-09-30; [yf34q8](yf34q8-only-a-verified-daquv-google-account-gets-a-session.md) §4).
- **The CSP allows inline script and style.** That was accepted on 2026-09-18 for the 11 templates and 15 inline
  handlers of the time; they were Java Thymeleaf, deleted by #753.
- **A new admin controller is not audited by itself.** Under `/admin/gateway` the test catches a missing decorator.
  A controller under another prefix gets nothing, as under the Java path pattern.
- **The CSP protects the app's origin, not the previews.** A PR preview is served by its own nginx vhost, which
  sets an empty CSP (#378, #597).
