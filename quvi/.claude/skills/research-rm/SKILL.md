---
name: research-rm
description: "Deletes a research-corpus document (docs/research/) and updates catalog.json. Also tombstones never-registered daily rejection candidates to remove them from the discovery net. Use when: research rm, remove research document, delete paper, tombstone"
---
# Document Remover & Catalog Cleaner

> **Paths.** The research corpus is `docs/research/`. A path below that does not start with `docs/` or `.claude/`
> is relative to it (`catalog.json` is `docs/research/catalog.json`), and a file command such as `mv` or `rm` runs
> there. The scripts run from the repository root (`python3 docs/research/scripts/…`) and take the same unit-relative paths.

Deletes a document file, removes its entry from catalog.json, and cleans up
inbound references. `## Progression` lines pointing at the deleted document are
auto-removed **together with their `related[]` edges**; body refs and other
mentions get **cleanup proposals** — drop link / remove phrase / rewrite
sentence — applied contextually rather than just reported as warnings.

⚠️ **A document is `Abstract`(or `Summary`) + `Progression`, nothing else**
([shared-reference § Document Shape](../../../docs/research/shared-reference.md), set 2026-09-01). The old
`## Related Posts` section — which this skill used to auto-clean — was deleted
corpus-wide along with `Overview`, `Key Insights`, `Key Results`, `Methodology`,
and `Limitations`. Every inbound link now lives in one of two
places: a `## Progression` line, or prose inside `## Abstract` / `## Summary`.
**And `## Progression` is a rendering, not the record** — `catalog.json`
`related[]` is canonical, and 100% of resolvable edges appear as body links.
Removing a progression line without removing its edge silently breaks that
invariant, which is why Step 5 and Step 6 are one operation now.

## Two modes — pick first

1. **Delete a registered doc** (a file + catalog entry exist) → the full Step 1–9 Workflow below.
2. **Tombstone a never-added candidate** (no file, no catalog entry — e.g. a daily-news REVIEW/REMOVE reject that keeps re-surfacing in discovery) → the one-shot path right here, NOT the Workflow.

### Tombstone-only (no file to delete)

When the user asks you to tombstone / exclude / drop-from-the-daily-net something that was **never added** (so `rm {id}` would just error `not found`), don't run the deletion Workflow. Record a tombstone straight into `removed.json` so daily-news's Phase 2.5 gate (`classify-batch`) classifies future re-discoveries as `tombstoned` (cut before the expensive curate stage):

```bash
python3 docs/research/scripts/build_catalog.py tombstone --url "<url>" [--title "<title>"] [--id "<display-slug>"] --reason "<why rejected — FR=N / Depth·Novel=N etc.>"
```

- The gate matches on **url/title** (not catalog membership), so at least one of `--url`/`--title` is required; `--id` is display-only for the TOMBSTONED report line. Re-running updates the record in place (de-duped by url then title).
- **Reversible, not a hard delete**: the doc still shows as a one-line entry in each scan's TOMBSTONED section (so a human can reconsider it on a v2 / citation bump / open-question shift), and `add --force` clears the tombstone.
- Use this for FR=N or depth/novelty-failing candidates we've decided not to add. For *removing an already-registered doc*, use the Workflow (its Step 5 also writes a tombstone, keyed by the catalog `id`).

## Workflow

### Step 1: Identify Target

Receive a filename or partial name from the user. Resolve to the full path using Glob.

- If multiple matches, ask the user to clarify.
- If no match, inform the user.

### Step 2: Confirm or Proceed

**First, check the ⭐ STAR protection** — `verdict: "STAR"` (equivalently `starred: true`) is the top tier and belongs to the user alone; see [star](../research-star/SKILL.md). If the target is STAR:
- **Never delete autonomously.** A low `curate_verdict` under the star is not grounds — that state is deliberate.
- Stop, show the file and its `star_note` (why they starred it), and ask for explicit confirmation. Only on a clear "yes, remove it" do you proceed — the catalog `rm` then needs `--force` (Step 5).
- If the user would rather keep it, abort; nothing needs to be unstarred.

Then apply the normal flow:
- **User explicitly invoked `rm`** (typed "rm" etc.) on a non-starred entry: **show the card below, then proceed. Do not ask.** An explicit `rm` is a decision already made; turning it into a confirmation prompt is friction, not a gate.
- **Agent autonomously decided to delete** (e.g., after curate REVIEW/REMOVE verdict): show the card and **ask for confirmation** before proceeding.

**The card — print it in both branches, before Step 4:**

1. title · category · verdict (with `star_note` if ⭐) · date
2. **the `## Abstract` / `## Summary` verbatim.** Do not summarize it
3. **inbound count** — how many documents point at this one. That is the cost of deleting it,
   and Step 3 counts it anyway
4. the file path

The reason for the card is not confirmation but **the record.** That the target picked by
filename was actually a different document, or a hub with 20 inbound edges, can only be known
— even after the fact — if this card is still in the conversation. Without it nothing anywhere
says what disappeared: the document is gone and the tombstone holds one line of title. Whether
a high inbound count should have stopped the deletion is the user's call, made from the card.

### Step 3: Scan Inbound References

Run `find_inbound_refs.py` BEFORE deleting so the discovery has the file as ground truth:

```bash
python3 docs/research/scripts/find_inbound_refs.py {category}/{filename_stem}
```

The output JSON has:
- `markdown_links.related_posts` — **now empty for every document**: the section it keyed on was deleted
  corpus-wide on 2026-09-01. Inbound progression links land in `markdown_links.body` instead, so a zero
  here is not evidence of an unreferenced document.
- `markdown_links.agents_md` — handled in Step 5.2 (text list item) or Step 7 (markdown link)
- `markdown_links.body` — proposed and cleaned in Step 6 (`## Progression` lines) and Step 7 (prose)
- `text_mentions` — proposed and cleaned in Step 7 (or skipped if false positives by date-only match)

Cross-check against the graph, which is the authoritative inbound list:

```bash
python3 docs/research/scripts/build_catalog.py related {category}/{filename_stem}   # this doc's related[]
```

`related[]` edges are symmetric in practice, so the catalog names the same neighbours the body links do.
If the two disagree, the catalog wins and the document is the thing that drifted.

Show counts to the user before proceeding (no confirmation needed when explicitly invoked).

### Step 4: Do *not* delete the file here

Deleting the document is Step 5's job, not a separate act before it. `build_catalog.py rm` removes the
file (`git rm`, or a plain unlink when untracked) inside the same lock that writes `catalog.json` and
`removed.json`, so the two halves of a removal land together. Deleting it here first re-opens the
window that closes: in between, `check` sees a catalog entry whose file is gone and reports an
inconsistency indistinguishable from a real defect — which, in a tree shared with other agents, is
someone else's operation in progress. Running `rm` against a file already gone is not an error, so an
interrupted removal is finished by re-running the same command.

### Step 5: Update Catalog & AGENTS.md

1. Run: `python3 docs/research/scripts/build_catalog.py rm {category}/{filename_stem} --reason "<one-line why>"` (add `--force` only if the entry was ⭐ STARRED and the user explicitly confirmed removal in Step 2)
   - **Always pass `--reason`** — a concise reason the doc is being removed. `rm` records a tombstone in `removed.json` so a later `add` (incl. nightly discovery re-surfacing it) is **refused at the script level** with this reason shown. Without `--reason` the block still works but can't explain itself.
   - If the user is *deliberately re-adding* something previously removed, that's the `add --force` path (which clears the tombstone) — not an `rm` concern.
2. If the file is mentioned in `{category}/AGENTS.md`'s `## Research Flow Summary` section, update or remove that reference. (This is a text-only mention, not auto-removed in Step 6.)

### Step 6: Auto-clean `## Progression` lines — body *and* graph together

Inbound lineage links live in each neighbour's `## Progression` section, one per line
(`- **prev** [Title](path.md) · YYMMDD — why`). For each such line found in
`markdown_links.body` from Step 3:

- Use Edit to remove the entire line from the neighbour's file.
- Leave the `## Progression` heading in place even if it empties — every document is expected to carry
  one (99% do), and the isolation rate is a tracked invariant.
- If a neighbour's *hand-written lineage prose* (the optional paragraph above the bullets) names the
  deleted document, that is a Step 7 case, not this one — it needs a sentence-level rewrite.

**The matching `related[]` edge goes in the same operation.** `build_catalog.py rm` (Step 5) drops the
deleted entry and its edges, so confirm it did rather than hand-editing:

```bash
python3 docs/research/scripts/build_catalog.py check      # reports edges pointing at a missing entry
```

A dangling edge is worse than a dangling link: the body link is visible to a reader, the edge is only
visible to `research-progression`, which will happily re-materialize the dead link back into prose.

### Step 7: Propose Cleanup for Remaining References

What is left after Step 6 is prose: inline markdown links inside `## Abstract` / `## Summary`, inside a
`## Progression` section's hand-written lineage paragraph, or in `{category}/AGENTS.md`. Naively dropping
them breaks sentences. So for each remaining ref (`markdown_links.body` not handled as a progression
line, plus any `markdown_links.agents_md` not covered in Step 5.2, plus `text_mentions` that aren't false
positives):

**7.1 — Read context.** Read the source file at the line ± enough surrounding
lines to see the full sentence/paragraph. Title-token-overlap-only matches
(e.g., date-only collisions like "260201") should be dismissed as false
positives without action.

**7.2 — Classify and choose edit.** For each citation, pick one of:

- **Drop link, keep title text**: When the citation is informational ("X proposed Y")
  and the title alone reads naturally — replace `[Title](path.md)`
  with `「Title」` (Korean book quotes) so the reference survives as text.
- **Remove citation phrase**: When the deleted doc is one item among several
  in a parallel list/comparison and the remaining items still carry the point
  — delete just that clause/phrase, keeping surrounding flow intact.
- **Rewrite sentence**: When the deleted doc is the grammatical pivot
  (subject of comparison, anchor of "on top of X ...") and removing it leaves a
  dangling clause — rewrite the sentence so the remaining citations or
  arguments stand on their own.

**7.3 — Propose and apply.** Show the planned edit per file (old → new), then
apply via Edit. Group multiple refs to the same file into one Edit when
possible. In auto mode, apply directly. In interactive mode, briefly preview
non-trivial rewrites before applying.

If a ref's surrounding sentence is too entangled for a clean automated edit,
leave it and surface that specific case in the final report for manual review
— but this should be the exception, not the default.

### Step 8: Verify No Dangling Refs Remain

After Step 6 + Step 7 edits, run a global dangling-ref scan to catch any
leftover broken links — including any dangling refs accidentally introduced
during the rewrite proposals (e.g., editing a sentence touched a sibling
link).

```bash
python3 docs/research/scripts/cleanup_dangling_refs.py --check
```

Filter the output for lines pointing to the just-deleted file
(`{filename_stem}.md`). The count should be **0**. If non-zero, return to
Step 7 for the missed ref(s); do not finish until clean.

Also note any *unrelated* dangling refs the global scan surfaces — these
predate this rm and are out of scope, but worth mentioning to the user as a
side observation if a small number appear.

### Step 9: Final Report

Format:
```
- File deleted: {category}/{filename}
- Catalog updated: catalog.json ({N} related[] edges dropped)
- Progression lines cleaned: {N} lines across {M} files
- AGENTS.md: {entry removed | no entry}
- Body/text refs cleaned: {N} edits across {M} files
    - {brief note per non-trivial rewrite, if any}
- Verified: 0 dangling refs to deleted file
- Pre-existing dangling refs (FYI, unrelated): {count} (only if non-zero)
```

Omit lines whose count is zero.

## Notes

- Self-references (the file linking to itself) are excluded by `find_inbound_refs.py`.
- Code blocks (```` ``` ````) are skipped during scanning.
- Path normalization handles relative paths (`foo.md`, `category/foo.md`, `../category/foo.md`).

## Ending — a branch and a PR

Every change to `main` goes through a PR. Run on its own, this skill takes its branch before the first write and ends
in one PR, whose URL goes in the answer:

```bash
python3 docs/research/scripts/research_pr.py start research-rm       # research/research-rm-<YYMMDD>, or the branch of the open research-rm PR
python3 docs/research/scripts/research_pr.py open research-rm --title "docs(research): research-rm <YYMMDD>" --body-file <summary.md>
```

Called from another skill's run, such as daily-news, it writes on that run's branch and opens nothing of its own. Nothing in this skill pushes
`main`.
