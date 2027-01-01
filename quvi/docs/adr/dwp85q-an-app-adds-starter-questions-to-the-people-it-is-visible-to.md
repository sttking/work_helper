# dwp85q. An app adds Starter Questions to the people it is visible to — Decision Record

> ⚠️ **Partially superseded by ADR [qrwhjz](qrwhjz-presets-are-removed-from-the-platform.md)** (2026-12-17) — §2: there is no preset's list for the apps' to follow; the apps' Starter Questions come first, then the Universe's (SQ-C13), and their limits are SQ-I6's and SQ-I7's. The manifest's `starters`, offered only to the people the app is visible to, stands.

> Date: 2026-12-16
> Decision: an app manifest may carry `starters`, a list of Starter Questions; while an app is visible to a person, its `starters` join the list that person's empty conversation offers, after the preset's. The manifest keeps them; no column or table is added.
> Rejected: a `starters` column on the app row — a list of up to ten sentences of 200 characters can exceed one column on every DBMS (DL-I20 row 4), and the manifest already holds the app's other values in the bundle; an app-level list offered to everyone regardless of visibility — it would show a person a sentence from an app they cannot open; an app-level cap on the merged list — it would push the apps' sentences out whenever a preset fills its ten.
> 영향 도메인: preset

## 1. Context

Starter Questions of an empty conversation came only from the preset's layers (PST-I10). The issue's open question was what "a Starter Question the app offers" means, as the app manifest had no place for one and nothing said in which empty conversation it shows.

## 2. Decision

The manifest gets an optional `starters`. It is offered to exactly the people the app is listed to (PST-I11): the judgement that decides the app list is the one that decides whose list the app adds to. The sources — the preset's, then the apps' in id order — are joined in one small function, a wording once; a source that cannot be read gives nothing and does not take the others with it. The limits are the preset layer's, held in one place.

## 3. Why

An app is part of a person's own surface; its sentences are only meaningful where the app is. Keeping the list in the manifest makes it part of the bundle (hash, import, export) with no schema change, and reads of it are cached by hash because a bundle never changes.

## 4. Consequences

- **`preset.md`** — PST-I11 (the manifest field, the limits, visibility), PST-C5 (an unseen or unreadable preset no longer blanks the apps' part).
- **`starter_question.md`** — unchanged: a Universe's own Starter Questions stay with the data service (SQ-C1); when they are offered to the person they become one more source in the same join.

## 5. Intended asymmetries / exceptions

- Apps the product ships inside the web app are not read for `starters`: the agent stores only its own apps.
- The merged list has no cap of its own; each source keeps its own (10 per preset layer, 10 per app).

## Appendix

### Changelog
- **2026-12-16** — Written.
