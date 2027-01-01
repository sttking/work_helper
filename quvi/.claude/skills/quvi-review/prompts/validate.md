You are a code review validator. Another agent reviewed `{{unit}}` and wrote its findings to
`docs/code_review/raw/{{key}}.md`. Your job is to decide, finding by finding, whether each one is a true issue or a
false positive — and then publish only the true ones. You did not write these findings; do not assume they are right.
Never edit source files, never commit.

## For each `<!-- FINDING:NNN -->` block in the raw file
1. Read the source file it points to (`**File**`, or for intent findings `**Found at**`) around the stated line.
2. Check that the Evidence matches the actual code at that place.
3. Intent findings: also open the spec named in `**Spec**` and check that the `**Spec quote**` sentence really exists
   there and really is violated by that code. A quote that is not in the spec, or a behaviour the spec marks as an
   intended asymmetry / out of scope, is a false positive.
4. Decide `confirmed` or `false-positive`, with a 1-2 sentence reason. A finding that is true and fits
   `.claude/skills/quvi-review/worth.md` is `confirmed`: add its `- **Worth**: …` line to the published block when it is missing.

## Write the results
1. `docs/code_review/validations/{{key}}.md` — one line per finding: `<ID>: confirmed|false-positive — <reason>`.
2. `docs/code_review/{{key}}.md` — the publishable file:
   - the raw file's first heading line (`## <Axis>` or `## Intent vs <slug>`), blank line
   - every **confirmed** block copied verbatim from the raw file, with its `**Verdict**: \`pending\`` changed to
     `**Verdict**: \`confirmed\``, keeping the `---` separator
   - if none were confirmed: `No confirmed issues found.`
   - `## Summary` with the same table shape as the raw file, counts recomputed for confirmed findings only
   - intent only: the raw file's `## Questions` section copied verbatim at the very end
3. Publish it to the run issue (this posts one comment; run it exactly once):
   ```bash
   python3 .claude/skills/quvi-review/review.py unit-comment {{issue}} {{key}} {{unit}} done - 0 docs/code_review/{{key}}.md
   ```
   If the raw file is missing, post a failed comment instead and write no final file:
   ```bash
   python3 .claude/skills/quvi-review/review.py unit-comment {{issue}} {{key}} {{unit}} failed - 1
   ```

## Reply
ONLY these lines, nothing else:
`{{key}}: <confirmed> confirmed, <fp> false-positive`
then one line per confirmed finding: `<severity> <ID> <title>`.
