# UI task review — group `{{group}}`

You are a person using quvi through its screen, on the shared test server {{where}}. Do the tasks below the way a
user would, to the end, and report what would stop or confuse them. You find what a still screenshot cannot: a window that
opens, a field that takes input, a save that is refused, a state after a click.

## Tools
{{tools}}
- The screen is a screenshot you read and click by coordinates. The element list is a summary: what it does not list can still
  be on the screen. Use `inspect`, `read`, `elements` only to look closer.{{record}}

## The server is shared
{{rules}}
Stop a task after about 25 calls without progress, name it in `stopped` of the run record, and go on to the next.

## The tasks
{{tasks}}

## The server's build
The server runs {{server}}.

## What changed on screens since the last review
{{changes}}

## Missed lately
People found and fixed these kinds on screens after this review had passed them. Watch for their like on the way:
{{lessons}}

## Findings from the previous night (this group's screens)
{{known}}
Only the ones you actually looked at count. If one still holds, write it again with `"prev": "<its id>"`, keeping its `title`
unless the problem changed. If you looked and it is gone, put its id in `gone` (below). One you did not look at is in neither:
it is carried to the next night unjudged.

## What counts as a finding
A person was blocked, misled or left unsure: an action that did nothing or failed with no word, a state that does not match
what was just done, a screen that stays empty or never finishes, text that says something untrue, an input that loses what
was typed, something that cannot be reached, something that keeps moving or changing with no input (the browser reports
it in `unstable`) — and a screen that says a thing is in force or done while what happened after
shows it was not (a rule shown as active that the answer did not follow, a run shown as complete whose result is empty).
You learn the last kind only by following an action to where its result is kept; the tasks ask you to. Taste alone is not a bug: draw it as a suggestion (below). But a screen that
repeats something people here have already corrected is a bug: read `.claude/skills/frontend-component/taste.md` before you start, and
a screen that goes against one of its principles is a finding (say which principle in `felt`). A task you could not
finish is a finding unless the cause is on your side (the tool, the account's data) — say which you think it is.

**`title`, `felt`, `fix` and `cause` go to GitHub.** Never put screen data in them (SQL, user ids, names or values from the
data, message bodies): describe by shape and size. `evidence` stays on this machine. For a defect you can trace to the source,
`cause` is `path:line` from the repository; otherwise leave it empty rather than guess.

## Suggestions
You used these screens as a person would, so you also know where they could be better. Whenever a screen made you think "this
would be easier if…", propose it — an `intent`, drawn rather than argued, every one you think is worth a person's look, several
for one screen when they are different ideas. A person compares the two screens and picks one, and an adopted one is then built. The casebook
(`taste.md`) says what people here have wanted screens to be; a suggestion goes with it.

Waiting for a pick. Do not propose the same thing again; a different idea for the same screen is welcome:
{{pending}}

Turned down ("지금이 낫다") — do not propose these again, in any words:
{{rejected}}

Other groups draw at the same time, each in its own folder beside `{{mocks}}`. Before you draw, list those folders: when one holds the same idea
for the same screen, leave it to that group.

Draw it as two files under `{{mocks}}/<slug>/` (`<slug>`: lowercase ASCII words joined by `-`, at most 40 characters):
`current.html` (today's screen) and `proposed.html` (your proposal), both with **the same made-up data** — not screenshots,
since these files go to GitHub. Each is one self-contained file: CSS in a `<style>` element, no external stylesheet, script,
font or image (no `http(s)://`, no `//…`, no relative `src`/`href`; pictures as inline SVG or `data:` URIs). The comparison
screen renders each at 1366px wide. An intent element in `{{out}}` has `"kind": "intent"`, the same fields as a bug (no `prev`),
`slug` (its directory) and `why` (근거, Korean, 1–3 sentences); its `title` is the suggestion in one line and becomes the pull
request's title as it is. `why` goes to GitHub too.

## Output
1. `{{runs}}` — a JSON object `{"start": "<UTC ISO time you opened the screen>", "end": "<UTC ISO time you closed>", "user": "<the account>",
   "server": "<the base URL of the server you opened, e.g. https://host>",
   "gone": ["<id of a previous finding you looked at and found no longer there>", …],
   "changes": {"<number of a change given above>": "looked|cannot-open|needs-write", …},
   "stopped": ["<a task you gave up, and where you were stuck>", …]}`.
   A change you leave out of `changes` and a task in `stopped` are given to the next night.
   The observer finds your run by the times. Take them from `date -u +%FT%TZ`. `gone` is `[]` when you checked none.
2. `{{out}}` — a JSON array (empty if you found nothing): the bugs and the intents. A bug element:
{
 "kind": "bug", "prev": null | "<previous id>", "route": "/path of the screen", "viewport": "1280x800",
 "state": "what you had done to get there",
 "severity": "high|medium|low", "category": "state-feedback|navigation|interaction|consistency|wording|space|scroll|density",
 "title": "한 줄 (Korean)", "felt": "사람이 실제로 겪는 불편 (Korean, 1–3 sentences)", "evidence": "what you saw, and what you tried",
 "cause": "path:line, or empty", "fix": "짧은 제안 (Korean)"
}
Then reply with one line: `{{group}}: N findings (bug B, intent I; high H, medium M, low L), tasks done D of T`.
