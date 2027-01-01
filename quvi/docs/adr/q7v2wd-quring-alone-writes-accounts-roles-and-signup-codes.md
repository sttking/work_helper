# q7v2wd. quring alone writes accounts, roles and Signup Codes, and quvi-data only reads them — Decision Record

> Date: 2026-12-27
> Decision: Accounts, built-in roles and their IdP mappings, Custom Roles and their holders, and Signup Codes are written by quring only. quvi-data's endpoints, setting areas, sign-in paths, startup step and restores that wrote them are removed. Every time in those rows is on quvi-data's wall clock.
> Rejected: keeping both writers and only aligning their clocks — two rules for one row stay, and the per-call IdP role sync goes on withdrawing roles; having quvi-data convert quring's old basis on reading — rows older versions wrote are on the wall clock already, so quvi-data could not tell the two apart; moving quvi-data's roster sheet, id release and link entry to quring first — quring leaves them out on purpose (`quring_identity.md` §6)
> 영향 도메인: auth_and_roles, quring_identity, mcp_server_forward, universe, secret_at_rest, config_binding, deployment, resources_version

## 1. Context

quring took over sign-in and account management, on the tables quvi-data had made for them (PID-A1). quvi-data kept its own
way to write the same rows: endpoints for its former screens, areas of `EditResources`, a first administrator made at
startup, provisioning and an IdP role sync at every MCP call under a trusted issuer, and restores of a Users Version.

Running both servers on one database (#12670) showed three effects:

- The two wrote times on different bases. quring's account columns went through Hibernate's UTC setting on a JVM in
  Asia/Seoul, which stores nine hours before UTC; quvi-data stores Korean wall clock, nine hours after it. An expiry quring
  set stopped the account in quvi-data 18 hours early, and one quvi-data set reached quring 18 hours late.
- quvi-data worked the IdP roles out again from each token. A token quring mints carries only the Request Attributes quring
  keeps, not every claim of the sign-in, so a role quring had given from another claim was withdrawn by the next call.
- An account could be changed past the checks and the record quring makes of the change.

## 2. Decision

- quring is the only writer. What quvi-data keeps writing on an account is what is its own: the Universe the account stands
  in, and the settings its features keep for the person. Dissolving a Universe still removes the Signup Codes that admit
  into it, and the startup conversions of values an older version stored elsewhere stay.
- quvi-data reads the rows as they stand. A person the token names who has no account is refused, not created.
- The 14 time columns of these tables are written and read by quring through `QuviDataWallClock`, as the other `quvi_*`
  columns quring shares already were. So is quring's own copy of one of them, the password time a phone was registered under,
  because a query compares the two columns. quvi-data's reading does not change.
- IdP roles change at sign-in on quring only (PID-I3). quring's matching takes over the one thing quvi-data's had and it
  lacked: a claim's name matches whatever its letter case and separators.
- No forwarding endpoint and no switch is left behind.

## 3. Why

The basis is the wall clock and not UTC because the rows of a deployment coming from an older version are on it, because it is
the basis #12662 moves quring's own columns to, and because then only one side changes and quvi-data needs no marker of which
basis a row is on.

What quring does not have was not ported. Its spec leaves out releasing a deleted id, the roster sheet and link entry, and an
IdP that pushes people does the roster's work (PID-I32).

web_quvi stays unchanged as a reference of code, so it calls endpoints that are gone. No deployment of `main` runs it with
quvi-data alone. Release lines, where quvi is a product of its own, are not touched.

## 4. Consequences

- **`auth_and_roles.md`** — AR-I30 states the one writer; the cards that ruled quvi-data's writes are removed or point to quring's.
- **`quring_identity.md`** — PID-I3 is the only place IdP roles change; PID-A1 names the single writer.
- **`mcp_server_forward.md`** — MSF-IA10 takes the person's stored roles and creates nobody.
- **`universe.md`** — UNI-C4, the assignment at signup, is removed: signing up is quring's (PID-I8).
- **`config_binding.md`**, **`deployment.md`** — `quvi.bootstrap-master.*` and the trusted issuer's `provision` are gone.
- An expiry or revocation quring wrote before this version is on the old basis and is read 18 hours early by quvi-data
  and, from this version on, by quring too. No one can tell such a row from one written on the wall clock, so nothing converts
  it: a deployment that has set expiries on quring sets them again.
- While an instance of the earlier quring runs beside the new one, what it writes is still on the old basis.

## 5. Intended asymmetries / exceptions

- An IdP role now follows the IdP at the person's next sign-in, not at their next call. An account stopped or a role taken
  away on quring still takes effect at once, because quvi-data reads the row at every call.
- quvi-data's Attribute Mapping renames attributes for its Assignment Conditions only. A line of the IdP role mapping names the
  claim as the IdP sends it.
- quvi-data keeps the code that deletes a person's personal data (AR-I16), with nothing calling it until #12673.

## Appendix

### Changelog
- **2026-12-27** — Written.
