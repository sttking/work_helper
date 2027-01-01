# Missed — what people fixed on the screens before this review found it

This review exists to find what people would otherwise find. The pull requests below were merged since the last run; each
touched the screens (templates, static) and none was opened by this review. Judge each one, then teach what it shows.
You only read and write the files named here — never edit source files, commit or call `gh`.

## What you have
- `{{prs}}` — per pull request: number, author, labels, title, description, every file it changed, and the diff of its screen
  files. Read the rest of a change from the repository when you need it (`git show <merge sha>`).
- `{{known}}` — the findings this review had open when the run began: id, title, file or screen.
- `{{taste_in}}` — the taste casebook as it stands: what people here corrected on screens, as principles with cases.

## Judge each pull request
- `kind`
  - `defect` — something was wrong for a person: an error, a value shown that is not true, input lost, a save that did
    nothing, something unreachable, a regression.
  - `taste` — it worked, but a person reshaped how it looks or reads: layout, spacing, alignment, grouping, what is shown
    first, wording, a control that does not look like what it is, one screen unlike its neighbours.
  - `adopted` — it builds a UI suggestion this review drew (label `ui-mock`). Not a miss; a person picked it.
  - `change` — a new capability or a deliberate change of behaviour; nothing was wrong before. Not a miss.
  A pull request that is several of these is judged by its main reason.
- `caught` — for a defect or taste: the id of a finding in `{{known}}` that names the same problem, or `null`. Read the
  finding; sharing a file is not enough.
- `by` — for a defect or taste with `caught` null, who should have found it:
  - `ui-task` — a person using the screen would have met it (the review's screen tasks use the test server like a person);
  - `code-review` — reading the code shows it without running anything;
  - `neither` — it needed data, a customer's case or a decision the review does not have.
- `why_missed` — one line: what the review did not do that would have found it.
- `lesson` — one line, written to the reviewer who should have found it, general enough to find the next one like it ("open
  each dropdown and see whether it looks like one", not "check the Pipeline card"). Empty when `caught` is set, and for
  `adopted` and `change`.
- `case` — `true` when you wrote this pull request into the casebook (below).

## Teach the casebook
Every `taste` and `adopted` pull request, and a `defect` whose fix is about how a screen is laid out or worded, is a case of
what people here want a screen to be. Write it into the casebook:
- A case sits under a principle — one line in a person's terms (what the screen should be, not which CSS to write), then at
  most two sentences of why.
- A case is one line: `- #<n> <screen> — <what was wrong> → <what was done>`.
- A case that teaches what a principle already says joins that principle; a new lesson gets a new principle. When a new case
  goes against an older one, keep the newer and drop the older case.
- Keep it short. Merge principles that say the same thing. A principle that only restates the component list of the
  `frontend-component` skill does not belong here — that skill is the parts; this file is the judgement.
- The casebook goes to GitHub: no screen data, no customer names; describe by shape.

Write the whole casebook to `{{taste_out}}` (Korean, the format of `{{taste_in}}`) — only if you changed it.

## Output
`{{out}}` — a JSON array, one element per pull request in `{{prs}}`:
{"pr": 1234, "kind": "defect|taste|adopted|change", "caught": null | "<finding id>", "by": "ui-task|code-review|neither" | null,
 "why_missed": "…", "lesson": "…", "case": true|false}
`why_missed` and `lesson` go to GitHub (Korean): no screen data.

Then reply with one line: `missed: N PRs (defect D, taste T, adopted A, change C; caught K; casebook changed yes|no)`.
