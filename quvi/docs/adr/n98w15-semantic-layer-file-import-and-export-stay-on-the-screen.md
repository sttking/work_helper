# n98w15. Semantic Layer file import and export stay on the screen; QuviBot keeps one table import — Decision Record

> Date: 2026-12-05
> Decision: Moving a whole Semantic Layer file in or out (import into a new Branch, export, the blank template) is not
>   a QuviBot tool; it stays on the Semantic Layer screen. Of the Semantic Layer import tools only bringing Physical
>   Tables in stays, as one tool whose source is the DB Source or a DDL file, and its call without tables lists the
>   DB Source's Physical Tables without a card. Adding one Semantic Table with no columns is no longer a tool.
> Rejected: every screen operation as a tool, file import and export included (ADR pcz014 §2.1) — the file operations
>   have nothing for the agent to decide, so each tool only added a name the agent never has to choose; one import
>   tool with a file source beside db and ddl — it folds a button press into a tool whose other sources are judgment;
>   the Physical Table listing as a read tool of its own (UX-I5) — it exists only to pick what the import takes, and a
>   second tool on the same step is the neighbour the agent confuses it with; the listing inside the import's
>   confirmation preview — a call that names no table has nothing to confirm, so there is no card to carry it.
> Relation: partially supersedes ADR pcz014 (§2.1) and ADR 9rtxtt (§2.2).
> 영향 도메인: ui_ux, quvibot

## 1. Context

ADR pcz014 put every console screen operation on QuviBot, and on 2026-12-04 the Semantic Layer screen's import and
export became seven tools: importing tables from a DB Source, importing tables from DDL, listing a DB Source's
Physical Tables, adding one Semantic Table, importing a Semantic Layer file into a new Branch, exporting the Version to
a file and writing a blank template. ADR 9rtxtt then made the tool count a cost. Read against it, the seven split into
two kinds: which tables of which schema to bring in, and which drifted ones to read again, is judgment the agent helps
with; moving a whole file in or out is one button with nothing to choose.

## 2. Decision

1. **Semantic Layer file import and export stay on the screen.** The file import into a new Branch, the export and the
   template are not QuviBot tools. The screen's operations are unchanged.
2. **One table import.** Bringing Physical Tables in as Semantic Tables is one tool whose source is the DB Source or a
   DDL file in the conversation's workspace. Each source keeps its rules (SL-I70 for DDL). Every import raises a
   confirmation card and runs only when a person confirms it, with the Semantic Layer Editor role.
3. **The listing is that tool's call without tables.** It reads the DB Source's catalog, raises no card and writes
   nothing; who may read it is who may open the screen's import list.
4. **Adding one Semantic Table with no columns is not a tool.** Such a table is invisible to the query agent until a DB
   import brings its columns, and "the DB cannot be read yet" is the DDL source's case.

## 3. Why

A tool earns its name when the agent has something to decide with it. Picking tables, reading drift and choosing what
to verify are that; uploading a file someone already holds, or downloading the Version, is not — the person clicks it
faster than they can ask for it, and the name rides every call (UX-I5).

Keeping the listing inside the import is a deliberate break from "read and write stay separate tools" (ADR 9rtxtt
§2.2). That rule exists so wiring and gates can treat writes on their own. Here each gate is judged per call instead:
the role (listing for whoever reads the screen's list, importing for an Editor), the Branch (only an import needs one),
a turn with no person (the listing runs, an import is refused before a card) and the Audit Log kind (a listing counts
as a read). What is lost is running a listing alongside other reads in one response.

## 4. Consequences

- **`ui_ux.md`** — UX-I20 names the exception: an operation that only moves a file with nothing to decide stays on the
  screen. UX-I5 names the one read inside a write tool.
- **`quvibot.md`** — no card named the removed tools; the file workspace (BOT-C31) is unchanged.

## 5. Intended asymmetries / exceptions

- The Semantic Layer screen offers file import and export that QuviBot does not, against UX-I20's "a screen offers
  nothing QuviBot does not". A person asking QuviBot for them is pointed to the screen.

## Appendix

### Changelog
- **2026-12-05** — Written.
