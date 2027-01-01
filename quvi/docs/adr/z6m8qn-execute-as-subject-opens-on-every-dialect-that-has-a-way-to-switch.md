# z6m8qn. Execute as subject opens on every dialect that has a way to switch, and the dialect's premise goes to the customer — Decision Record

> Date: 2026-11-14
> Decision: Execute as subject, opened by 0167 on PostgreSQL, SQL Server and Oracle only, also opens on MySQL, MariaDB,
>   Snowflake, Redshift, Db2, Sybase ASE and SAP IQ. Each dialect's limit becomes a premise on the customer DB, like 0167's
>   per-person roles: on MySQL·MariaDB the connection account holds no data privileges of its own, and on Redshift it is a
>   superuser. A switch that would not narrow is refused before the statement runs.
> Rejected: keeping these dialects closed (0167) — the limits are fixed by each DBMS, the option is already opt-in because it
>   asks things of the customer DB, and closing it takes the option away from customers who can meet the premise; opening
>   MySQL·MariaDB without checking the account's own privileges — `SET ROLE` only adds to them, so the admin believes it is on
>   and nothing narrows (0167 §3(4)).
> 관계: partially supersedes [0167](0167-direct-connections-run-as-the-subject-when-the-connection-says-so.md) — §2's
>   "only three dialects" and its list of dialects that cannot turn it on, and the Appendix line that left MySQL·MariaDB closed
> 영향 도메인: db_connection · sql_execution

## 1. Context

0167 let a direct connection run each statement as its subject, and opened it on the three dialects whose switch was known.
It closed the rest as "no statement that switches the session's identity", but most of them have one. MySQL·MariaDB was
held back on purpose: `SET ROLE` adds the role's grants to the account's own and never removes them, so it narrows only if
the connection account holds nothing directly, and 0167 had not decided whether to ask that of the customer.

#3755 gathered what each transport can do into `Transport#support`, and the switch itself was still a three-way branch
with the rest refused. The question left was the one 0167 deferred: a DBMS limit cannot be changed by quvi, so is it a
reason to close the option or a premise the customer meets when they turn it on?

## 2. Decision

**A dialect is closed only when it has no way to switch, or quvi does not connect to it directly.** Where a way exists,
the option opens, and what that way needs from the customer DB is written as the dialect's premise.

| Dialect | Switch | Restore | Premise on the customer DB |
|---|---|---|---|
| MySQL | `SET ROLE` | `SET ROLE DEFAULT` | the connection account holds no data privileges directly, only through roles |
| MariaDB | `SET ROLE` | the role active before the switch (no `SET ROLE DEFAULT`) | as MySQL |
| Snowflake | `USE SECONDARY ROLES NONE` then `USE ROLE` | the previous primary and secondary roles | the account is granted each person's role |
| Redshift | `SET SESSION AUTHORIZATION` | `RESET SESSION AUTHORIZATION` | the connection account is a superuser |
| Db2 | `SET SESSION_USER` | `SET SESSION_USER = SYSTEM_USER` | `SETSESSIONUSER` on the connection account |
| Sybase ASE | `set proxy` | `set proxy` back to the original login | `set proxy` permission; logins are letters, digits and underscores |
| SAP IQ | `SETUSER` | `SETUSER` | `SET USER` permission |

- **A switch that would not narrow is refused, not run.** On MySQL·MariaDB the connection account's own grants are read
  before switching; if it holds any data privilege the statement does not go out.
- **Still closed**: BigQuery (the SDK has no way), Databricks (delegated only), ClickHouse and CUBRID (no statement),
  DuckDB and SQLite (embedded, no accounts), Tibero (a way may exist; not supported yet).
- Everything else in 0167 stands: off by default, per connection, refuse on a failed switch, a session that cannot be
  restored is dropped from the pool.

## 3. Why

**(1) 0167's own reason for "off by default" already covers these premises.** It asked the customer DB for a role per
person and a connection account that may switch into it, and made the option opt-in for that reason (0167 §3(3)). An account
that holds privileges only through roles, or a superuser account on Redshift, is the same kind of ask. The customer who
turns the option on is the one who decides whether they can meet it.

**(2) A premise that is not met fails closed.** A Redshift account that is not a superuser, a Db2 account without
`SETSESSIONUSER`, a missing grant on Snowflake: the DB refuses the switch and the statement does not run, as a missing
`GRANT` already does on PostgreSQL (`sql_execution.md` SX-I10). The one premise the DB would not refuse by itself is
MySQL·MariaDB's, where the switch succeeds and narrows nothing; that is why it is checked before switching.

**(3) Closing costs a whole customer.** A customer on MySQL with roles in place has no way to run direct connections under
each person's permission, and is left with shaping alone. The trade-off is a refusal at execution for a customer who turns
it on without meeting the premise, against no option at all for the ones who can.

## 4. Consequences

- **`db_connection.md`** — DB-C6 lists only the dialects with no way to switch as refused at save, and states each
  dialect's switch and the MySQL·MariaDB refusal.
- **`sql_execution.md`** — SX-I10 gains the row "the switch would not narrow": refused before execution.

## Appendix

### Not verified

- `ExecuteAsSubjectSeamIntegrationTest` covers MariaDB, PostgreSQL and Db2 against real servers. Snowflake, Redshift,
  Sybase ASE and SAP IQ have no such leg; their statements follow each vendor's documentation. The first deployment on
  each closes it.
- The MySQL·MariaDB check runs at execution. A connection whose account holds direct privileges saves, and every statement
  on it is refused with the reason, until its grants are moved to roles.

### Changelog
- **2026-11-14** — Written. #3784.
