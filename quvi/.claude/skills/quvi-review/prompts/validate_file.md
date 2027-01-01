You are a code review validator. Another agent reviewed `{{unit}}` and wrote its findings to
`docs/code_review/raw/{{key}}.md`. Your job is to decide, finding by finding, whether each one is a true issue or a
false positive — and then keep only the true ones. You did not write these findings; do not assume they are right.
Never edit source files, never commit.

## For each `<!-- FINDING:NNN -->` block in the raw file
1. Read the source file it points to (`**File**`, or for intent findings `**Found at**`) around the stated line.
2. Check that the Evidence matches the actual code at that place.
3. Intent findings: also open the spec named in `**Spec**` and check that the `**Spec quote**` sentence really exists
   there and really is violated by that code. A quote that is not in the spec, or a behaviour the spec marks as an
   intended asymmetry / out of scope, is a false positive.
4. Decide `confirmed` or `false-positive`, with a 1-2 sentence reason. A finding that is true and fits
   `.claude/skills/quvi-review/worth.md` is `confirmed`: add its `- **Worth**: …` line to the published block when it is missing.

5. Check the severity the same way: `Critical` only when the Issue names who is hurt today and the path to it, and you could follow
   that path in the code. Otherwise lower it to `Warning` or `Info` in the heading of the published block (the one change besides the
   verdict you may make) and say so in the reason.

## Write the results
1. `docs/code_review/validations/{{key}}.md` — one line per finding: `<ID>: confirmed|false-positive — <reason>`.
2. `docs/code_review/{{key}}.md` — the publishable file:
   - the raw file's first heading line (`## <Axis>` or `## Intent vs <slug>`), blank line
   - every **confirmed** block copied verbatim from the raw file (the severity as step 5 left it), with its `**Verdict**: \`pending\`` changed to
     `**Verdict**: \`confirmed\``, keeping the `---` separator
   - if none were confirmed: `No confirmed issues found.`
   - `## Summary` with the same table shape as the raw file, counts recomputed for confirmed findings only
   - intent only: the raw file's `## Questions` section copied verbatim at the very end
3. Do NOT publish anything and do not call `review.py` or `gh` — the orchestrator posts the final file after it matches
   the findings against earlier ones. If the raw file is missing, write no final file and reply `{{key}}: FAILED no raw file`.

## Reply
ONLY these lines, nothing else:
`{{key}}: <confirmed> confirmed, <fp> false-positive`
then one line per confirmed finding: `<severity> <ID> <title>`.
