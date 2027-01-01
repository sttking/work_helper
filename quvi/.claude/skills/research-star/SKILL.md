---
name: research-star
description: "Promotes a research-corpus document (docs/research/) to the ⭐ STAR verdict tier, or demotes it back. STAR is the top of the verdict scale and the only tier no skill may assign — it exists solely by explicit user command. Use when: star paper, unstar, ⭐, protect this document, pin this paper, why is this STAR"
---
# ⭐ STAR — the user-only verdict tier

> **Paths.** The research corpus is `docs/research/`. A path below that does not start with `docs/` or `.claude/`
> is relative to it (`catalog.json` is `docs/research/catalog.json`), and a file command such as `mv` or `rm` runs
> there. The scripts run from the repository root (`python3 docs/research/scripts/…`) and take the same unit-relative paths.

Canonical source for what STAR means, who may set it, and how it interacts with
`research-curate` and `research-rm`. Those skills reference this one rather than restating the rules.

## The scale

```
STAR > CORE > KEEP > PERIPHERAL > REVIEW > MISPLACED > REMOVE
```

Every tier below STAR is produced by [curate](../research-curate/SKILL.md)'s assessment matrix.
**STAR is produced only by an explicit user command** — that is what makes it a tier
rather than a floor on the others. It is stored in the same `verdict` field, so a STAR
entry sorts and filters as the top grade everywhere.

## The two-way rule — do not conflate the directions

- **Out-bound (never autonomous).** No skill and no agent ever decides to star something.
  Not from a CORE verdict, not from "this is an important paper."
  If you find yourself reasoning toward a star, stop: the answer is to *tell the user why
  you'd star it* and let them decide.
- **In-bound (this skill's job).** When the user explicitly says "star this / ⭐ / unstar,"
  that IS the command. Run it directly — no confirmation step, no proposal.

## Commands

```bash
python3 docs/research/scripts/build_catalog.py star   {id} [--note "why the user starred it"]
python3 docs/research/scripts/build_catalog.py unstar {id}
```

`{id}` = `{category}/{filename_stem}`. If the user just named or opened a file, that is the
target — resolve it to its id, run the command, and confirm what changed.

**Always try to fill `--note`.** It is the only record of *why* this entry outranks its
evidence, and both `research-curate` and `research-rm` surface it later when they have to explain why they
are leaving the entry alone. If the user gave a reason, use their words; if not, offer one
from the conversation and let them correct it.

## What the commands do to the catalog

`star` moves the existing verdict into **`curate_verdict`** and sets `verdict: "STAR"`.
`unstar` puts `curate_verdict` back and clears it (an entry never curated returns to `null`).

So curate's assessment is never destroyed — it is carried *underneath* the star:

```
⭐ context_memory/260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin | blog | … [STAR · curate:KEEP]
```

**A STAR whose `curate_verdict` is low is not an inconsistency to fix.** It is the state the
tier exists for: *the evidence is weak and we are keeping it on purpose.* The example above
is real — the doc's figures could not be confirmed against the source (hence `rigor_or_depth=N`),
and the user starred it because it is the archive's only pointer to a gap DAQUV has decided to track.

## Interaction with other skills

| Skill | Behaviour |
|---|---|
| [curate](../research-curate/SKILL.md) | Runs its full 3-axis evaluation on a STAR entry as normal, but the CLI writes the result to `curate_verdict` and leaves the tier alone. `curate --verdict STAR` is rejected by argparse. Report such entries as `⭐ STAR · curate:X`, never as a removal or relocation action. |
| [rm](../research-rm/SKILL.md) | Never deletes a STAR entry autonomously — stop, show the `star_note`, and require explicit user confirmation; the catalog `rm` then needs `--force`. |

## Fields

| Field | Meaning |
|---|---|
| `verdict: "STAR"` | The tier itself. |
| `starred: true` | Mirror of the above, kept because `rm` protection, `--starred` and `stats.starred` read it. Always in lockstep with `verdict == "STAR"`. |
| `star_note` | Why the user starred it. Free text, may be null. |
| `curate_verdict` | What curate last said underneath the star. Restored by `unstar`. |

⚠️ All four are **catalog-only** — none is re-derivable from the `.md` body, so `rebuild`
carries them across explicitly via `STARRED_FIELDS`. If you touch rebuild, keep that copy
or a single rebuild silently drops every star in the archive.

## Examples

### Starring what the user is looking at
> **User:** star this doc — I want to watch where this argument goes
```bash
python3 docs/research/scripts/build_catalog.py star context_memory/260624_Blog_Memory_And_Continual_Learning_Engram_Dan_Biderman_Jessy_Lin \
  --note "A case DAQUV has decided to track — starred to watch the argument develop, not to adopt its conclusion"
```
> **Assistant:** ⭐ Promoted to STAR (curate: KEEP). The tier is STAR; the matrix verdict is preserved in `curate_verdict` — `rigor_or_depth=N` stays, because the source's figures could not be confirmed.

### Declining to star on your own
> **User:** this paper looks pretty important, no?
> **Assistant:** It's CORE and has 12 inbound links, so it's the hub of this category. But I can't star it on my own judgement — want me to?

*(Do not run `research-star` here. "Important" from the agent is exactly the out-bound direction the
rule forbids; the user's answer is what authorises it.)*

## Ending — a branch and a PR

Every change to `main` goes through a PR. Run on its own, this skill takes its branch before the first write and ends
in one PR, whose URL goes in the answer:

```bash
python3 docs/research/scripts/research_pr.py start research-star       # research/research-star-<YYMMDD>, or the branch of the open research-star PR
python3 docs/research/scripts/research_pr.py open research-star --title "docs(research): research-star <YYMMDD>" --body-file <summary.md>
```

Called from another skill's run, such as daily-news, it writes on that run's branch and opens nothing of its own. Nothing in this skill pushes
`main`.
