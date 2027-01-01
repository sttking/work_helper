# daily-news — reference

## Wiring approved documents (Step 7-1)

An approved document exists in the catalog as **an entry and nothing more**. It has no
lineage yet. Run `.claude/skills/research-progression/SKILL.md` Steps 1–9 **scoped to just
today's approvals**, and *apply* rather than diagnose.

Three things matter most for a freshly approved document:

1. **Lineage edges.** Pull candidates with
   `python3 docs/research/scripts/progression_drift.py --candidates <category/stem>`. ⚠️ The `[3a] NAMED`
   prefilter is **always 0** for a document approved today — that check asks "does an
   existing document name this one?", and nothing can name a document that did not exist
   yesterday. So you have to **read** the high-scoring `[3b]` candidates yourself and decide
   whether each is a genuine predecessor on the same line or merely a sibling sharing a hub.
   Over-linking has a real cost.

   Every decision goes into the graph:
   ```bash
   python3 docs/research/scripts/build_catalog.py relate <a_id> <b_id> --kind <kind> --note "<reason>"
   ```
   ⚠️ Direction convention: for entry A, `--kind predecessor` means **"B is the predecessor
   of A"** (B is the older one). Read `relate A B --kind predecessor` as "B IS THE
   predecessor OF A". 385 pairs written the other way round had to be reversed by hand on
   2026-09-01.

   The queue item's `progression` field is the attachment point curate marked in advance.
   Start from it rather than re-deriving from scratch — but do not take it on trust either,
   since it was written from the abstract alone.

2. **AGENTS.md narrative.** Insert one bullet per document into the relevant
   `### Progression` block of `{category}/AGENTS.md`, at its **chronological** position.
   Follow the voice of the surrounding bullets; link bare (`stem.md`) within the same
   directory, `../{category}/stem.md` across categories. Create a new `### Progression`
   heading only when the document genuinely opens a new axis.

3. **Displacement re-judgment.** For a document whose `progression` reported neighbour
   saturation (dense), issue an explicit verdict on each of the **1–3 predecessors** that
   line already names: `VALIDATED` (the new document *extends* it — never demote; a
   predecessor that got built on is worth more), `DEGRADE` (the new document *replaces* it —
   same job with stronger evidence, or it took the position that predecessor held), `HOLD`
   (rival camp / different axis). The rules live under **"Displacement re-judgment"** in
   `.claude/skills/curate/SKILL.md`.

   - **Never demote a line opener or a generative hub.** Check generativity first:
     ```bash
     python3 -c "import json,collections;E=json.load(open('catalog.json'))['entries'];t='<prior_id>';print(collections.Counter(r['kind'] for e in E for r in e.get('related',[]) if r['id']==t))"
     ```
     A high `predecessor` count means several documents branch out of it. Exempt.
   - **Applying a demotion:**
     ```bash
     python3 docs/research/scripts/build_catalog.py curate <prior_id> -d <current difficulty> -t <current flag> \
       -r <..> -n <..> --verdict <one tier down> --reason "<why it was displaced>" --triggered-by <new_doc_id>
     ```
     Reuse the predecessor's **existing** difficulty and flag values (read them out of
     `catalog.json`). This rule moves a verdict; it does not change the matrix inputs.
   - **Zero demotions is a legitimate outcome** — but leave a one-line reason per
     predecessor. Being forced to write the line is what makes the judgment actually happen.
   - ⚠️ Never touch the tier of a `STAR` entry.

## Hard constraints

- **Do not rewrite existing prose.** Insert only — AGENTS.md bullets, lineage paragraphs.
  Never modify the body of `## Abstract` / `## Summary`.
- **Never hand-edit the `## Progression` bullet block.** It is a rendering of `related[]`.
  Change the edge and re-render; doing it the other way splits the graph from the document.
- Serialize catalog writes — never run two `build_catalog.py` writers at once.
- Never create a section other than `## Abstract`/`## Summary`/`## Progression`. The banned
  list lives in `scripts/check_doc_budget.py`.
- Nothing reaches `main` but through the session's PR, and the PR is opened only when the user
  says so (SKILL.md Step 7, items 4–6). The state branch is the script's own: `--prune` only clears
  locally, and `pop_daily_queue.py --push` publishes it after the PR is open.

## When the queue is empty

`{"done": true}` means "today's batch has all been seen", not "the nightly collection ran".
If there are 0 drafts, the cause is usually one of three:

- The session did not start with `--pull` → the drafts are on the state branch, staged by
  a run in another checkout.
- The nightly run failed → it is filed as an issue titled `daily_check <DATE>: <step> failed`,
  and the conversation the schedule opened says which step.
- There were 0 CORE/KEEP → that day's report `daily_check/<DATE>.md` says why.
