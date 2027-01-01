# h4m8xc. Authorization is checked where the data is touched, never by a path layer — Decision Record

> Date: 2026-10-09
> Affects: `../spec/web_auth.md` (I10) · `server/src/auth/` · `server/src/controllers/controllers.spec.ts` · `server/package.json`

## 0. Summary / TL;DR

A request reaching a handler proves routing, nothing else. Every protected handler carries its own check
(`SessionGuard` with `@Authenticated()` or `@RequiresAdmin()`), and a handler outside it carries
`@SelfAuthenticating(...)` and verifies its own credential. No middleware, path matcher or prefix list decides whether
a request may proceed. The server runs on Express only, and `@nestjs/devtools-integration` is not added.

This records a rule the TypeScript server has followed since it landed (`b250232`, 2026-09-29), written then in
`server/PORTING.md`. That file is retired (#1179), so the rule and its grounds move here; nothing about it changes.

## 1. Context

Middleware used as an authorization boundary has failed repeatedly in this ecosystem:

- Next.js: CVE-2025-29927 (the `x-middleware-subrequest` header) and CVE-2026-44574 (smuggled routing parameters).
- NestJS on the **Fastify** adapter: CVE-2025-69211 (URL encoding, `/%61dmin`), CVE-2026-33011 (a HEAD request
  dispatched to the GET handler) and CVE-2026-54281 (a trailing slash past `forRoutes()`).

Each is a path matcher disagreeing with the router. A matcher that only routes fails as a misrouted request; one that
authorizes fails as an authorized one.

## 2. Decision

| Item | Decision | Grade |
|---|---|---|
| (1) Where a permission is checked | In the handler, at the point it touches data, against the session and the role: `@UseGuards(SessionGuard)` plus `@Authenticated()` / `@RequiresAdmin()` on every protected route | decided 2026-09-29 (`b250232`) |
| (2) A route outside the session | `@SelfAuthenticating(reason)`, and the handler verifies its own credential (a bearer, an HMAC, a turn token, an unguessable expiring token) | decided 2026-09-29 |
| (3) The HTTP adapter | `@nestjs/platform-express` only, never the Fastify adapter — all three NestJS bypasses above are its | decided 2026-09-29 |
| (4) `@nestjs/devtools-integration` | Not added: it carried a critical RCE, and nothing here needs it | decided 2026-09-29 |
| (5) What enforces (1) and (2) | `controllers.spec.ts` fails a route that is neither guarded nor self-authenticating, or is both | follows from (1) |

`SessionGuard` is deliberately not a global `APP_GUARD`: a routing mismatch must surface as a misrouted request rather
than as one authorised by a registration everything relies on.

## 3. Alternatives

- **A global guard or middleware keyed on path prefixes.** Rejected: it is the shape every CVE above exploited.
- **The Fastify adapter for throughput.** Rejected: all three NestJS bypasses were Fastify's, and nothing here is
  throughput-bound.

## 4. Consequences

- Every new route states its access on the handler or its class, and a forgotten one fails a test rather than
  shipping open.
- Hiding a screen element is exposure control only; the handler's check is the enforcement (web_auth I10).
