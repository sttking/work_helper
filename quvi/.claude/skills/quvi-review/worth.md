# Worth fixing

A true finding is always published. This page names two kinds whose *fix* a person should look at before it reaches
`main`: a nightly fix PR is merged by automation with only the build checks in front of it, and nobody opens the screen
before the merge. Such a finding carries a `- **Worth**: …` line, and its fix PR is opened as a draft.

## 1. Wide and low-value — `wide-info`

The severity is `Info` **and** the fix would rewrite many places — about ten files or more, or a move, rename or
consolidation across packages or front-end scripts, or a change to front-end code that every screen loads (`shared-js/`,
`shared/fragments/`, `shared-css/`). The gain is a maintainer's tidiness; a mistake costs every screen. The numbers are
provisional.

A `Warning` or `Critical` defect does not get this mark, however wide its fix.

## 2. A screen changed on a sentence — `screen-on-sentence`

The fix changes what a person sees or does on a screen — layout, controls, labels, order, what is shown or hidden,
navigation — and the only ground is that a spec, an ADR or a comment says it should be otherwise. A sentence is not a
fault. The finding goes without the mark when it shows that a person is hurt: an error, a save that fails or does nothing, a value
shown that is not true, something that cannot be reached. How a screen looks and works is `docs/spec/ui_ux.md`'s and the
people's who use it; a sentence elsewhere does not move it. The taste casebook (`.claude/skills/frontend-component/taste.md`)
is the people's word, not a sentence: it is drawn from screens people here corrected, so a screen that repeats one of its cases
goes without the mark.

## Applying it

- A reviewer reports the finding with the line `- **Worth**: ` followed by the mark's name in backticks.
- A validator checks the mark like the rest, and adds or removes it.
- `nightly.py` reads it when it opens the fix PR.
