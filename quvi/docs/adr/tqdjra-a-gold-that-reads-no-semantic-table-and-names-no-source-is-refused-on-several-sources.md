# tqdjra. A Gold that reads no semantic table and names no source is refused when the Universe holds several DB Sources — Decision Record

> Date: 2026-11-16
> Decision: a Gold that touches no semantic table and has no Gold Source (on its turn, or on turn-0) does not run in a Universe holding several DB Sources; it is refused. Gold that touches a semantic table still runs where Semantic Layer resolve sends it.
> Rejected: running it at the Universe's default coordinate — with no semantic table, Semantic Layer resolve has nothing to decide the source from, so the first source would be a guess, and a guess that lands on another source reads other data without looking like a failure.
> 영향 도메인: test_infrastructure, universe

## 1. Context

ADR rk4p7z made a Gold run where Semantic Layer resolve sends it, and made the Gold Source a starting point. Its D2
added that a Universe holding several sources is no reason to refuse a Gold, so a Gold that touches no semantic table
ran at the default coordinate. The reason was Bulk Upload and the QuviBot tool, which have no Gold Source field: demanding
a designation on every Gold left uploaded cases with no way to run.

The collection query already followed the opposite rule: with no semantic table and several DB Sources it is refused, and
no default source is picked (SX-I11 rows 4–5). Gold is the other statement a person writes that no conversation turn ran,
and SX-I11 names both. The two specs disagreed on the same statement: TI-I56 and UNI-A2 ran it at the default
coordinate, SX-I11 refused it, and the code refused it.

## 2. Decision

**D1. A Gold that touches no semantic table and has no Gold Source is refused when the Universe holds several DB
Sources.** With one DB Source it runs on that source. A Gold Source on the turn, or turn-0's on a follow-up turn, is
honored as before. The rule is TI-I56 row 3 and agrees with SX-I11 rows 4–5.

**D2. A Gold that touches a semantic table is unchanged.** It still runs where Semantic Layer resolve sends it (TI-I56
rows 1–2), so the Bulk Upload problem rk4p7z solved stays solved for every Gold that reads a table.

**D3. The asymmetry with a new statement is intended.** The same SQL as an agent's new statement starts from the default
coordinate (UNI-I3 row 4); as a Gold it is refused. UNI-A2 states this.

## 3. Why

rk4p7z's premise for D2 was that several sources can share a Universe because Semantic Layer resolve decides where to
run. For a Gold that touches no semantic table that premise does not hold: resolve has nothing to decide with, so the
source cannot be decided, and the first source is the one thing the system must not pick for the person (SX-C2: a
statement sent to another source silently reads other data). The person who writes the Gold can name its source.

The cost rk4p7z weighed is smaller here than it was for the whole of Gold: only a Gold that reads no semantic table is
affected, not every Gold in a multi-source Universe.

## 4. Consequences

- **`test_infrastructure.md`** — TI-I56 row 3 and its Also and Why.
- **`universe.md`** — UNI-A2 names the refused case as the exception.
- A tableless Gold in a multi-source Universe that was uploaded in bulk has no field to name its source, so it ends as a
  Gold error until the Gold Source is set on the case's add/edit screen or the Gold reads a semantic table.

## Appendix

### Changelog
- **2026-11-16** — Written.
