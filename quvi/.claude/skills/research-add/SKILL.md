---
name: research-add
description: "Takes a URL, drafts a paper or blog post document for the research corpus (docs/research/), shows the summary for the user's approval, and registers it in docs/research/catalog.json only if approved. Use when: add paper, add blog post, research add, 논문 추가"
---
# Document Writer & Catalog Manager

> **Paths.** The research corpus is `docs/research/`. A path below that does not start with `docs/` or `.claude/`
> is relative to it (`catalog.json` is `docs/research/catalog.json`), and a file command such as `mv` or `rm` runs
> there. The scripts run from the repository root (`python3 docs/research/scripts/…`) and take the same unit-relative paths.

Takes a URL, writes a paper or blog post document using the standard template,
shows the summary to the user for approval, and only then updates catalog.json
via the build_catalog.py CLI.

> **This skill overrides auto mode.** After showing the summary in Step 6 you **must** wait
> for the user's judgment. This confirmation requirement outranks any "execute immediately"
> instruction. Until they judge, move nothing into a category and write nothing to the
> catalog. (Same gate as [daily-news](../daily-news/SKILL.md) — a person is the last gate,
> and it sits *before* registration.)

> **A document approved in the `daily-news` queue does not come through this skill.** The
> queue calls `build_catalog.py add` directly, having already gated. The gate here is for the
> case where the user hands over a single URL themselves.

**A document holds exactly two things — `## Abstract`(paper) or `## Summary`(blog), and `## Progression`. Nothing else.** Set 2026-09-01; canonical in [docs/research/AGENTS.md → "Document Shape"](../../../docs/research/AGENTS.md). `research-add` is the sole writer of new documents, so it is the one place a deleted section (`Overview`, `Key Insights`, `Key Results`, `Methodology`, `Differentiation from Prior Work`, `Limitations`, `Architecture / Approach`, `Practical Takeaways`, `Related Posts`) can come back into a corpus that was just cut by 76% to remove them.

For detailed templates see [reference.md](reference.md); for category scope and boundaries see [RESEARCH_THEMES.md](../../../docs/research/RESEARCH_THEMES.md), for the selection criteria and source list see [shared-reference.md](../../../docs/research/shared-reference.md).

## Workflow

### Step 1: URL Input

Receive a URL from the user. If no URL is provided, request one.

### Step 2: Auto-detect Type by URL Domain

Check the URL domain to automatically determine whether the document is a **paper** or a **blog post**.

| Domain Pattern | Type |
|----------------|------|
| `arxiv.org` | Paper |
| `semanticscholar.org` | Paper |
| `aclanthology.org` | Paper |
| `youtube.com`, `youtu.be` | Blog (YouTube) |
| All other URLs | Blog |

### Step 3: Duplicate Check

Before any content collection, run:
```bash
python3 docs/research/scripts/build_catalog.py exists "<title or arXiv ID>"
```

- If a match is found, inform the user and stop (do not proceed to content collection)
- If no match (exit code 1), continue to Step 4

### Step 4: Determine Category

Select among the nine categories:

`nl2sql` · `dba_agent` · `agent_engineering` · `agent_evaluation` · `zero_trust` · `context_memory` · `model_training` · `ontology` · `foundations`

**Read the scope and boundary rules in [RESEARCH_THEMES.md](../../../docs/research/RESEARCH_THEMES.md) — they are written there and nowhere else, so do not place a document from memory of this list.** The boundaries that decide most hard cases are the agent_* verbs (build · coordinate · measure), `agent_engineering`'s admission test, and each category's *Out of scope* bullet.

If ambiguous, confirm with the user.

### Step 5: Collect Content and Write a Draft

Apply different collection methods and templates depending on the type.

**Write the draft to `daily_check/_staged/manual/<filename>.md`, not into the category
directory** (`mkdir -p daily_check/_staged/manual` first). The template and filename rules
below are unchanged; only the location is staging. Step 7 moves it once approved.

Why there: graph edges are bidirectional, so registering one document rewrites the
`## Progression` of every neighbour it attaches to. Rejecting after registration means
unwinding documents the user never looked at. Staging removes that unwind. (The path sits
under `daily_check/` because `main` ignores `daily_check/` and the state branch ignores
`_staged/manual/` — a draft awaiting judgment enters neither history.)

#### For Papers

1. Use `WebFetch` to retrieve the body from the arXiv abstract page (or equivalent source page)
2. Metadata to extract: title, authors (affiliation), venue, submission date, abstract (arXiv `Subjects` is no longer written into the document — the catalog's `keywords` carry the topical index)
3. If the submission date is unclear, confirm with the user
4. Read one existing file to reference the writing style — **and check its shape against the template, not the other way round.** A file last touched before 2026-09-01 may still carry a variant heading; the template is what governs
5. Write the file following [reference.md](reference.md) Section 1 (Paper Template) — header (2 lines) + `## Abstract` + `## Progression`, and no other `##` heading
6. **Filename**: `YYMMDD_Paper_Title_PascalCase.md`
7. **How this paper differs from prior work goes into the graph, not into a section.** The old `## Differentiation from Prior Work` comparison table was deleted corpus-wide; the same judgment is now recorded as a `related[]` edge (`--kind rival_camp|predecessor|...` with a `--note`) in Step 8, which renders as one line of `## Progression`. That is one statement of the relation instead of two that drift apart, and it is machine-checkable

#### For Blog Posts

1. Use `WebFetch` to retrieve the body from the URL
2. Use a second `WebFetch` to extract the **exact publication date** (check metadata, JSON-LD, etc.)
3. If the publication date is unclear, use `YYMM01`
4. Read one existing file to reference the writing style — **but not its `## Summary` length or shape.** Almost every file predating 2026-08 has a prose-paragraph Summary (median 1,269 char) that the current template forbids; copying the exemplar's calibration is exactly how the section drifted there. Summary follows [reference.md](reference.md) (3 bullets, ≤200 char each, ≤600 total) and nothing else
5. Write the file following [reference.md](reference.md) Section 2 (Blog Template) — header (2 lines) + `## Summary` + `## Progression`, and no other `##` heading
6. **Filename**: `YYMMDD_Blog_Title_Snake_Case.md`
7. Write no heading beyond those two. Mechanism, numbers and takeaways stay at the `[original]` link the header already points to — restating them here makes a second copy that nothing keeps true

#### For YouTube Videos

YouTube URL (`youtube.com`, `youtu.be`) is treated as a **Blog** type with a different content collection method.

1. Fetch the transcript with the **`youtube_transcript`** tool: `url` = the video, `dir` = this repo's `sources/youtube` as a path of the working directory (e.g. `q-platform/docs/research/sources/youtube`). It writes `{video_id}.txt` (transcript) and `{video_id}.meta` there and answers with the paths — the transcript is not in the answer.
   - **Already there?** If `sources/youtube/{video_id}.txt` exists, do not call the tool: the budget is 20 fetches in any 24 hours, shared by every conversation.
   - **No such tool?** The conversation did not pick "YouTube 자막" in its setup. Say so and stop — YouTube refuses a cloud address, so there is no other way to fetch one from here (not `WebFetch`, not `yt-dlp`).
   - **The tool refuses** (budget spent, no host returned it): pass its sentence on and stop.
2. Read `sources/youtube/{video_id}.txt` as the primary content source
3. Read `sources/youtube/{video_id}.meta` (JSON) to extract **title**, **channel** (→ Author/Org), and **upload_date**

> **Commit both files with the document.** `sources/` is tracked, and a transcript is the one source in this corpus that a URL does not give back — re-extraction is capped at 20 a day for everyone together, and captions get removed. This is why the output moved out of `.tmp/` on 2026-09-01: that directory is by name disposable, and every transcript ever fetched had in fact already been lost. Do not delete the pair after writing the document. See [sources/README.md](../../../docs/research/sources/README.md).
4. If the upload date is unclear, use `YYMM01`
5. Read one existing file to reference the writing style — **but not its `## Summary` length or shape** (see the same caveat under For Blog Posts)
6. Write the file following [reference.md](reference.md) Section 2 (Blog Template) with these adjustments:
   - **Author/Org**: Channel name
   - **URL**: YouTube URL
   - **Summary**: 3 bullets carrying the talk's *claims*, per the template's cap — not a précis of the transcript. A transcript is long and a talk restates itself, so "summarize the transcript" reliably yields the paragraph the cap exists to prevent
   - **The mechanism, demos and numbers do not go anywhere in the document.** They used to go to `## Key Insights`, which no longer exists; the transcript you just committed to `sources/youtube/` is their archive, and it is verbatim rather than paraphrased. The document is the 3-claim pointer into it
8. **Filename**: `YYMMDD_Blog_Title_Snake_Case.md`

### Step 6: The gate — show the summary, take the judgment

**Stop here.** Until the user approves, move no file and write no catalog entry.

Concise, in Korean. These four things only:

1. title · type (paper/blog) · proposed category · date · source
2. **the `## Abstract` / `## Summary` you just wrote, verbatim.** Do not re-summarize it —
   this is what the user came to read
3. the proposed filename (`{category}/{filename}.md`)
4. the Step 3 duplicate-check result, in one line

**If the user asks for more**, answer from the source you just fetched and **stay where you
are.** Never characterize what the source says without reading it ([AGENTS.md](../../../docs/research/AGENTS.md)
§Knowledge-First Policy 3).
For a question that goes beyond an arXiv abstract, fetch the PDF and read it with
[read-pdf](../read-pdf/SKILL.md). Then wait for the judgment again.

**Approve** → Step 7.

**Reject** → take a one-line reason (part of the judgment):

```bash
rm daily_check/_staged/manual/{filename}.md
python3 docs/research/scripts/build_catalog.py tombstone --url "<URL>" --title "<title>" -r "<reason>"
```

The tombstone matches on url/title, so the nightly dedup gate blocks a re-appearance
even though the document was never in the catalog. That is the end — do not proceed to Step 7.

⚠️ **Rejecting a YouTube item does not mean deleting the transcript in `sources/youtube/`.**
It is the one asset in this corpus a URL does not give back, and re-extraction is capped at
20/day. The decision was not to write the document, not to discard the source. The tombstone's
reason explains why it was not taken.

### Step 7: Update Catalog

**Only reached on approval.** Move the draft into place first, then register:

```bash
mv daily_check/_staged/manual/{filename}.md {category}/{filename}.md
python3 docs/research/scripts/build_catalog.py add {category}/{filename}.md --keywords "kw1, kw2" --source "venue_or_org"
```

- `--keywords`: Same keywords used for the document (comma-separated)
- `--source`: Venue for papers (e.g., "ICML 2025"), Author/Org for blogs (e.g., "Anthropic")
- The script auto-extracts title, date, type, and Tier 2 metadata from the .md file

**⛔ `add` registers the entry with empty Tier 3** — `difficulty`/`theme_fit`/`rigor_or_depth`/`novelty`/`verdict` are all written as `null`. Only `build_catalog.py curate` ever fills them. So if the document arrived through a daily check, **the verdict already decided in `daily_check/YYYYMMDD.md` is now stranded in that report** and the entry looks uncurated to `search`, `curate --no-tier3`, and every stats field. Persist it immediately:

```bash
python3 docs/research/scripts/build_catalog.py curate {category}/{filename_stem} \
  --difficulty L3 --theme-fit Y --rigor Y --novelty Y --verdict CORE
```

Copy the five values **verbatim from the item's row in today's daily report** — do not re-judge them here. That row was decided with progression evidence and neighbor-density reading this step does not have, so a fresh judgment made from the document alone will silently disagree with the report of record.

If the document did *not* come from a daily check (a bare `add <URL>`), it has no verdict yet — leave Tier 3 empty and let `research-curate` evaluate it in existing-collection mode.

> Why this is spelled out: daily-mode curate skips its own Step 7 (the entry does not exist in the catalog yet), so this is the **only** point in the pipeline where a daily verdict can land. It was undocumented until 2026-08-15, and one daily run that forgot it (`cd411c15`, the 260814 add) left 17 fully-curated entries reading as uncurated.

### Step 8: Propose Cross-References (Tier 4)

Buried-in-prose cross-refs rot silently. To prevent this, **explicitly index** related documents in catalog.json's Tier 4 `related` field at registration time, when peers are easiest to recall.

**Procedure**:

1. Search the catalog for candidate peers using the keywords you just registered:
   ```bash
   python3 docs/research/scripts/build_catalog.py search "<key keyword 1> <key keyword 2>" --top 10
   ```
   Optionally narrow with `--category <X>` or `--type paper|blog`.

2. Run the structural validator to surface heuristic fragmentation candidates involving the new doc:
   ```bash
   python3 docs/research/scripts/validate_catalog.py --skip-fragments=false --min-overlap 3 --top 30 | grep "{category}/{filename_stem}"
   ```
   (Heuristic: shared keywords/topics with no cross-ref yet.)

3. Check for **unlinked mentions** in both directions — the one citation shape no other tool sees:
   ```bash
   python3 docs/research/scripts/check_unlinked_mentions.py {category}/{filename_stem}
   ```
   A markdown link is already machine-resolvable (`find_inbound_refs.py` reads it) and
   `progression_drift.py` link-prediction can only reach a doc that *already* has edges — so a
   registered doc named by bare title in prose, with no link and no `(YYMMDD)`, is invisible to
   every other check and its lineage edge never gets made. (This is exactly how the Jules pair —
   `260507_Paper_Agentic_Coding_Needs_Proactivity_Not_Just_Autonomy` and
   `260622_Blog_Measuring_What_Matters_With_Jules`, same authors 6 weeks apart — sat unlinked
   until 2026-08-30.) The script reports both the new doc naming an existing one and existing
   docs naming the new one. **Verify each before acting** (~62% are genuine): it is *not* genuine
   when the phrase is the citing doc's own section heading, when the target postdates the citing
   doc, or when a near-identical sibling title is the real referent. When genuine, linkify the
   phrase in the prose *and* register the relation in step 4.

4. From the search + validator output, identify 1-5 peers that genuinely belong to the same cluster as the new doc. Read each candidate's `## Abstract` (or `## Summary`) and `## Progression` — those are now the only sections a document has — to confirm before linking. **Do not link "merely similar" — link only documents that should appear together in a reader's mental map.**

5. For each confirmed peer, register the bidirectional relation:
   ```bash
   python3 docs/research/scripts/build_catalog.py relate {category}/{filename_stem} {peer_id} \
     --kind <kind> --note "<short reason>"
   ```

   Pick `kind` from the suggested values (see .claude/SKILLS_OVERVIEW.md → Tier 4 table). Common choices:
   - `disambiguation` — same name/acronym, different topic
   - `terminology_collision` — same term, different meaning
   - `peer` — sibling work in same cluster
   - `rival_camp` — competing methodology
   - `predecessor` / `successor` — lineage with direction
   - `empirical_backup` / `theoretical_motivation` — empirical paper validates a manifesto
   - `synthesis` / `synthesis_source` — A integrates B (+ others)
   - `see_also` — fallback for weak/general connection

6. **Also update the markdown body**: the `related` field is the canonical graph, and **`## Progression` is its rendering — the single place lineage appears in a body.** Add each new edge there as a bullet, on both documents. (There is no longer a second or third home for it: `## Related Posts` and `## Differentiation from Prior Work` were merged into `## Progression` on 2026-09-01, because a lineage stated in three sections drifted apart in all three.) Format per [reference.md](reference.md) → Progression Writing Rules; the invariant to keep is the one the refactor established — 100% of resolvable `related[]` edges appear as body links.

If the search returns no plausible peers, that is a valid outcome — record nothing rather than forcing weak links. The validator will surface fragmentation candidates later if true peers exist.

### Step 9: Report Results

```
- Type: Paper / Blog
- Verdict: approved (a rejection ended at Step 6)
- File created: {category}/{filename}
- Catalog updated: catalog.json
- Related refs added: N peers (if any)
- Unlinked mentions: N found / M linkified (or "none")
```

## Ending — a branch and a PR

Every change to `main` goes through a PR. Run on its own, this skill takes its branch before the first write and ends
in one PR, whose URL goes in the answer:

```bash
python3 docs/research/scripts/research_pr.py start research-add       # research/research-add-<YYMMDD>, or the branch of the open research-add PR
python3 docs/research/scripts/research_pr.py open research-add --title "docs(research): research-add <YYMMDD>" --body-file <summary.md>
```

Called from another skill's run, such as daily-news, it writes on that run's branch and opens nothing of its own. Nothing in this skill pushes
`main`.
