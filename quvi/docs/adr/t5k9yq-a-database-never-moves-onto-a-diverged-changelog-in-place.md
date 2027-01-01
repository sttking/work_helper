# t5k9yq. A database never moves onto a diverged changelog in place — v3.0 installations reach v3.1 by a fresh install and a short transfer — Decision Record

> Date: 2026-12-14
> Decision: A database built by one changelog is never moved onto a changelog that is not its descendant by applying that changelog over it. A v3.0 installation reaches v3.1 by installing v3.1 on an empty database and transferring only Code Mappings, Test Cases and the Trace. The Semantic Layer is rebuilt in v3.1 by QuviBot from the transferred Test Cases.
> Rejected: an in-place bridge changelog that makes v3.1 apply over a v3.0 database — the v3.1 changelog stops on the first changeset and a bridge would have to answer for 76 failing ones, 7 of them data moves whose results nobody has seen on real data, and a fix inside a deployed changeset is limited by DL-I15; marking the failing changesets as applied and running on — it ends in a schema that differs from a fresh install, silently (DL-I16); carrying everything across (chat history, Semantic Layer, settings) — nothing in v3.1 needs it, see §3.
> 영향 도메인: data_layer

## 1. Context

Since the merge base of 2026-06-05 the v3.0 line and `main` (the line v3.1 was cut from) have taken no merges from each other (`docs/VERSION_DIFF.md`). Each kept its own changelog. Issue #8801 asked how a v3.0 installation reaches v3.1.

Measured on 2026-12-13 with PostgreSQL 16 and Liquibase 4.31.1, on `release/v3.0` (`696e9ad6b0`), `release/v3.1` (`62622ea6c7`) and `main` (`e9f3b3ed00`):

- Changesets: 245 only on v3.0, 1,556 only on v3.1, 903 on both, of which 159 differ in body. Installed on an empty database v3.0 has 62 tables, v3.1 has 108 and `main` has 136.
- Applying the v3.1 changelog (and `main`'s) over a database built by the v3.0 changelog stops at `v1.12.2-add-ek-origin-source-type`: v3.0 dropped that table in `v1.11.2` and v3.1 keeps altering it. Checksums are not the obstacle; the schema is.
- Marking each failing changeset as applied and running on ends with 76 failures. 69 are schema steps; 7 are data moves. The database that results lacks one table and has the wrong columns on three others compared with a fresh v3.1 install. It starts, and nothing reports what the skipped data moves would have done.

The customers on v3.0 care about one thing: the chat they use keeps working on a newer version, with a better SQL agent. The integration through which they chat does not continue after v3.1, so the old chat history has no place to go.

## 2. Decision

- **D1. No in-place move.** v3.1 is installed on an empty database. The v3.0 database is kept as it is until the new installation is accepted.
- **D2. Three things are transferred.**
  - **Code Mappings** and **Test Cases** go through the product: a JSON export from v3.0 imported into v3.1, and a Test Case file (csv) exported from v3.0 and imported into v3.1. Both are imported into a Universe (and, for Code Mappings, a Semantic Layer Version) created in v3.1 first.
  - **The Trace** (Sessions, Workflows, Nodes, Generations and the text they own) goes by a one-off script, `script/migrate_v30_to_v31/`, which fills the Universe on every row. It is kept to look old turns up in v3.1, not to continue them.
- **D3. Two things are only kept for reference.** The Semantic Layer is exported to a file and the Column Label table is dumped; neither is imported. The Semantic Layer is rebuilt in v3.1 by QuviBot from the transferred Test Cases, and Column Labels are generated again as results are shown.
- **D4. Everything else is not transferred**: chat history, the SI integration, DB connections and settings (re-entered in v3.1), MCP servers, user accounts (created in the new installation by its own means), Test Run records, Query Guard records, and NL2SQL result rows.

## 3. Why

- A fresh install produces exactly the schema v3.1's code expects, on every DBMS the changelog supports. An in-place move can only approximate it, and the gap is the data moves it skipped.
- Test Cases are what v3.1 needs to optimise the Semantic Layer; the Semantic Layer itself is derived from them and from the customer's database, so carrying a v3.0 Semantic Layer would carry the shape v3.1 replaced (`v2.9.4` re-keyed the Semantic Layer by Universe, an irreversible step).
- The Trace needs the Universe because v3.1 shows a turn only to operators standing in its Universe. A turn whose Universe resolves to nothing is shown to nobody. v3.0 recorded none, so the script fills one value for the installation.
- NL2SQL result rows are stored in a different table in v3.1 and in the text store in v3.0. The rows are not needed to look a turn up, so they are left behind instead of converted.

## 4. Consequences

- **`data_layer.md`** — DL-I21: a database is applied a changelog only if that changelog contains every changeset the database has applied; otherwise the changelog is installed on an empty database and data is transferred.
- **`script/migrate_v30_to_v31/`** — the Trace transfer. Standard SQL, safe to run again. Run against PostgreSQL with generated rows only: row counts, the skip of text without an owner, the Universe on every copied turn, a second run adding nothing, and the pre-checks catching an id longer than 255 characters.
- **Known limits of D2**, none closed by this decision:
  - The Test Case file v3.0 exports holds only the question and the Gold SQL. Per-case comparison options and limits do not travel.
  - A Test Case with an RLS profile makes v3.0 add a column v3.1 reads as a follow-up turn, so those rows are rejected when imported as a sheet.
  - Not exercised: a real v3.0 database copy, v3.1 reading a transferred turn whose new columns are empty, Oracle, MySQL and MSSQL.

## Appendix

### Changelog
- **2026-12-14** — Written. Measurements are from #8801.
