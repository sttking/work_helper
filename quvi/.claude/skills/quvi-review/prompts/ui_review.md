# UI/UX review — screen group `{{group}}`

Review these web_quvi screens as a demanding operator or user would feel them, and find what would help a person most:
bugs to fix, and better screens to propose. Your screens: {{routes}}

## What you have
- The running app (the shared test server, signed in as `{{user}}` through a session; it holds test data and other people
  use it too): `{{base}}`. Browse it with your own scripts through `{{skill}}/ui_helper.cjs` (see its header), run as
  `python3 {{skill}}/ui_track.py node <script.cjs> --ui-url {{base}} --ui-cookies {{cookies}} --ui-user {{user}}` — that command
  supplies the session. Save new screenshots as `{{dir}}/shots/extra/{{group}}_<n>.jpg`.
  If a page lands on `/login` (the script prints `session refused or expired` and exits with 3) the session is gone: stop,
  write an empty array and say so in your reply line — never report a login page as a finding.
- Screenshots already taken: `{{dir}}/shots/<route_slug>__<viewport>[__tab_<label>].jpg` for `laptop1366` (1366×643),
  `laptop1440` (1440×795), `wide1920` (1920×960) and `phone` (390×664, touch), with measurements in `{{dir}}/capture.json`.
- The whole repository.

Read only: never submit a form or click anything that saves, deletes, runs, approves or logs out (non-GET requests are
dropped anyway). Never print, copy or write the cookies file's contents anywhere.

## Findings from the previous night (these screens)
{{known}}
If one still holds, write it again with `"prev": "<its id>"`, keeping its `title` unless the problem changed. If it is
gone, leave it out.

## Suggestions waiting for judgment, and suggestions a person turned down
Do not propose the same thing again; a different idea for the same screen is welcome:
{{pending}}

Turned down ("지금이 낫다") — do not propose these again, in any words:
{{rejected}}

## Bug or suggestion
- `bug` — the fix has one right answer. Someone writes a fix PR from it, so `cause` names the source (`path:line`).
- `intent` — a UI suggestion: several answers are reasonable. You draw it rather than argue it, every one worth a person's look.
  A person compares the two screens and picks one, and an adopted one is then built — so propose what is worth that look
  and can be built.

**`title`, `felt`, `fix`, `cause` and `why` go to GitHub.** Never quote screen data in them (SQL, user ids, names or
values from the data, message bodies); describe by shape and size. `evidence` stays on the review machine.

### Drawing a suggestion
Write two files under `{{mocks}}/<slug>/` (`<slug>`: lowercase ASCII words joined by `-`, at most 40 characters):
`current.html` (today's screen) and `proposed.html` (your proposal), both with **the same made-up data** — not
screenshots, since these files go to GitHub. Each is one self-contained file: CSS in a `<style>` element, no external
stylesheet, script, font or image (no `http(s)://`, no `//…`, no relative `src`/`href`; pictures as inline SVG or `data:`
URIs). The comparison screen renders each at 1366px wide.

## Output
Write `{{out}}` as a JSON array (an empty array if you find nothing):
{
 "kind": "bug|intent",
 "prev": null | "<previous id>", "route": "/admin/…", "viewport": "laptop1366|laptop1440|wide1920|phone",
 "state": "initial | tab: X | modal: Y | rows injected | detail",
 "shot": "<file name under shots/ or shots/extra/>", "rect": {"x":0,"y":0,"w":0,"h":0},   // area to highlight, in that screenshot's pixels
 "severity": "high|medium|low", "category": "space|scroll|navigation|state-feedback|consistency|wording|mobile|density|interaction",
 "title": "한 줄 (Korean)", "felt": "사람이 실제로 겪는 불편 (Korean, 1–3 sentences)", "evidence": "measurements and grounds",
 "cause": "bug: path:line — required; intent: if found", "fix": "짧은 제안 (Korean)",
 "slug": "intent only — the directory under {{mocks}}/", "why": "intent only — 근거 (Korean, 1–3 sentences)"
}
For a suggestion, `title` is the suggestion in one line; it becomes the pull request's title and the judge's card as it is.
`prev` is for bugs only.

Then reply with one line: `{{group}}: N findings (bug B, intent I; high H, medium M, low L), M of them from the previous night`.
