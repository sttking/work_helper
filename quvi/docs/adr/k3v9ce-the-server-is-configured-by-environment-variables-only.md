# k3v9ce. The server is configured by environment variables only, named `QPLAY_*` and validated at boot — Decision Record

> Date: 2026-10-01
> Affects: `../cp_share/deployment.md` ("The environment") · `../spec/deploy_runtime.md` (I13) · `server/src/config/env.ts` · `server/src/config/*Properties.ts` · `server/src/config/config.module.ts` · `scripts/container/node-entrypoint.sh` · `scripts/container/migrate.sh` · `.github/workflows/ci.yml` (the boot check) · #1001

## 0. Summary / TL;DR

- The server reads its configuration from **environment variables and nothing else**. There are no `application*.yml`
  files, no profiles, no `${…}` placeholders and no relaxed binding.
- **Every variable is declared once, in `server/src/config/env.ts`**, with its default next to it, and validated with
  zod when the Nest container is built. A required variable that is missing, a flag that is not `true`/`false`, or a
  number that is not a number stops the boot, and the error names every one.
- **Every variable is named `QPLAY_*`.** The old names (`APP_SERVERURL`, `QPLAY_PR_SANDBOX_IMAGE`, `GITHUB_INSTALL_ID`,
  `SPRING_PROFILES_ACTIVE`, …) are not read any more, and the app does not read old and new names side by side.
- A value that does not differ between boxes is **a constant on its configuration class**, not a variable.
- Where a variable comes from is in the seam (`../cp_share/deployment.md`, "The environment"): what makes a slot what
  it is comes from the slot's entrypoint, what differs between boxes from control-plane's `/etc/q-play/app.env`, and
  the secrets from `auth/.env`.

## 1. Context

The server is a Nest app, but it read its configuration the way the deleted Spring Boot app did: `application.yml`,
then `application-<profile>.yml` for each profile in `SPRING_PROFILES_ACTIVE`, merged key by key, parsed as YAML 1.1
to match SnakeYAML, with Spring's relaxed binding (`qplay.pr.work-base-dir` was also `QPLAY_PR_WORKBASEDIR`) and 43
`${NAME:default}` placeholders. All of it lived in a 315-line `property-source.ts`. No decision chose it — the porting
work kept the keys because the deployed env file used Spring's names, and nothing revisited that once the Java was
gone (#753).

What it cost:

- **A key had three spellings and two sources.** The deployed env file used the canonical relaxed form
  (`APP_SERVERURL`), the scripts and tests the underscore form (`APP_SERVER_URL`), and a few values came through yml
  placeholders under a third name (`GITHUB_INSTALL_ID` for `qplay.pr.github-app.installation-id`). Finding what set a
  value meant reading the yml, the profile file, the env file and the binding rules.
- **A default lived in two places** — the class field and the yml — and they disagreed (`tagPushEnabled` was `false`
  on the class and `true` in the yml; `maxRunningContainers` 10 and 15).
- **Profiles carried hidden security decisions.** Whether the session cookie is `Secure` and whether the dev form
  login exists were both "is `prod` in `SPRING_PROFILES_ACTIVE`" — a deploy without the profile would have served the
  cookie without `Secure` and nothing would have said so.
- **The prod profile file held a database password**, committed (control-plane `spec/0010` I6 forbids it), though the
  server had read its database from a deployed file since #624.
- The dev profile described a dev instance beside prod on one box (quvi-dev), which no longer exists.

## 2. Decision

1. **`env.ts` is the configuration's one schema.** Each variable is a zod field with its default; `loadEnv` validates
   the process environment against it and throws with every problem by name. `qplayEnv` (`registerAs('qplay', …)`)
   runs it when the container is built, so a bad environment stops the boot before any route exists.
2. **The configuration classes keep their shape** (`PrProperties`, `QPlayProperties`, …, injected by type as before)
   and take the validated environment in their constructor. A field that a variable sets is assigned from it; every
   other field's default is the value production ran with, written on the class.
3. **Names are `QPLAY_` + what the value is**, not a path through a yml tree: `QPLAY_SERVER_URL`,
   `QPLAY_WORK_BASE_DIR`, `QPLAY_GITHUB_APP_INSTALLATION_ID`. The one prefix also keeps the server's variables apart
   from those of the programs it spawns.
4. **Required**: `QPLAY_HOME`, `QPLAY_SERVER_URL`, `QPLAY_WORK_BASE_DIR`, `QPLAY_PREVIEW_DOMAIN_BASE`. The app's own
   directories (scripts, `pr.sh`, docmill, ship, ddl, the claude-md overlay, the liquibase harness, the customer-variant jar)
   are derived from `QPLAY_HOME` instead of being configured one by one; they were all under it in production.
5. **No profile.** `QPLAY_DEV=true` marks a development instance: the session cookie loses `Secure`, the dev form
   login exists, review cards cannot be clicked. Unset is production — the safe side is the default.
6. **No dual reading.** The app reads the new names only. Switching the deployed environment is control-plane's
   deploy work: it writes the new names before this commit deploys, keeps the old ones beside them while a rollback
   could still reach a commit that reads them, and removes them after.

## 3. Alternatives

- **Keep the Spring-style layer.** Rejected: it is the cost listed in §1, kept for a runtime that no longer exists.
- **Keep the deployed names and only remove the yml.** It would have avoided touching the env file, but kept three
  spellings of one key and Spring's naming as the contract with control-plane for good.
- **Read both the old and the new names for one release.** Rejected: control-plane deploys both sides, so it can make
  the environment carry both names for the switch; the app does not need code that exists only to be deleted.
- **One env var per yml key (~200).** Rejected: most keys never differed between boxes. A variable is a promise to
  whoever sets it; a constant is changed by a commit, which is how the app is deployed anyway.

## 4. Consequences

- The variables a box must set are a short, named list in the seam, and a missing one is a boot failure with its name
  — the swap's health gate keeps the old slot serving.
- Changing a constant (a TTL, a cap, a repo mapping) is a commit, not an edit to a file on the box. That was already
  true: the yml was in the image.
- A development instance needs its own environment: at least the four required variables and `QPLAY_DEV=true`.
- The committed database password is gone from the tree but stays in the history; rotating it is control-plane's.
