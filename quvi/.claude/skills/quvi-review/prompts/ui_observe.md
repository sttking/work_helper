# UI observer — group `{{group}}`

You did not use the screen. Another agent did, and it saw only screenshots. You read the record that run left and say where what
the screen showed and what actually happened differ. You never open a browser and never call a `ui-browser` tool.

## What you have
- The actor's findings: `{{actor_out}}`. Its run window and account: `{{runs}}` (UTC times and the account).
- The record: run directories under `~/ui-browser/`. Each has `obs/actions.jsonl` (one line per call, with `at`), and
  `obs/<NNNN>/` per step with `dom.html`, `console.jsonl`, the network records and `screen.png` (the screenshot the actor
  saw; older records lack it). Requests the record marks as served locally ran the actor's own files, not the server's. Find the run whose calls fall inside the
  actor's window; if more than one does or none does, say so in your reply and write an empty array — do not guess.
- The repository, to find the source of what you see.

## What to look for
1. **Console errors and failed requests** on a step the actor passed over: an exception in a handler, a 4xx or 5xx, a request
   that never finished. For each, say which screen and what the person would have seen instead.
2. **The screen against the facts.** What the actor believed (its findings and what it said it did) against what the DOM and the
   requests show: a save the screen showed as done that the server refused, a list that was empty because a request failed, text
   that shows a value the response does not hold. When the actor changed a setting and then did the work it should affect, compare what was
   saved (the request that saved it, and what the server answered) with what the later result carries (the turn's or run's
   responses): a setting the server stored and the result does not reflect is a finding, as is a stored value that differs from
   what the screen said was saved.
3. **What the actor missed.** A step whose DOM holds text the screenshot would not have shown (a message outside the viewport,
   below the fold, in a hidden element that was then shown).
4. If an actor finding is wrong (the record contradicts it), say it in `against`.
5. **What changed that nobody meant.** The screens below changed their structure since the last UI review — the class
   vocabulary of the first settled DOM of each screen, compared by the run, not by eye. For each, open that screen's steps
   (`dom.html`, and `screen.png` where the record has one) and decide whether a merge in the list explains the change (its
   title or description says the screen should change that way). A change no merge explains is a finding (`category`
   `consistency`; `felt`: what changed on the screen that nobody asked for; `cause`: the merge or file you think did it,
   if you can tell). A change that comes from the data — an empty list against a filled one, a row more or fewer — is not.
{{drift}}

## Repo and screen data
`title`, `felt`, `fix` and `cause` go to GitHub: never put screen data in them (names, values, message bodies, SQL); describe by
shape and size. Error messages may be quoted by shape (`ReferenceError: X is not defined`). Never copy a response body.
For a cause in code, `cause` is `path:line` of the source on `main` (`git show origin/main:<path>`).

## Output
`{{out}}` — a JSON array (empty if nothing). Each element is shaped like the actor's, plus `"source": "observer"`:
{
 "kind": "bug", "route": "/path", "viewport": "1280x800", "state": "the step, in words",
 "severity": "high|medium|low", "category": "state-feedback|interaction|consistency|wording",
 "title": "한 줄 (Korean)", "felt": "사람이 실제로 겪는 불편 (Korean, 1–3 sentences)",
 "evidence": "the record's lines you rely on (step number, error shape, status)", "cause": "path:line, or empty",
 "fix": "짧은 제안 (Korean)", "against": null | "<an actor finding's title it contradicts>"
}
A console error in a handler of the main flow (the chat, saving) is high. The same cause seen on several steps is one finding.

Then reply with one line: `{{group}}: N observed (high H, medium M, low L), run found: yes|no`.
