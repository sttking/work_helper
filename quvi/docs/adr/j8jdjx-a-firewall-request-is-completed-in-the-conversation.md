# j8jdjx. A firewall request is completed in the conversation — the agent presents the form, the person's submit is the write — Decision Record

> Partly superseded 2026-10-03: "`/infra` is unchanged" — the 인프라 요청 screen is removed; the conversation's card and status read are the request and its status. The card, its dialog and the status tool stand.
> Partly superseded 2026-10-03 by [uoydd5](uoydd5-the-infra-server-carries-the-fleet-read-and-the-firewall-read-is-dropped.md): §2.1 "a separate app-hosted MCP server", §2.7 "the facts read tools stay as they were" and alternative 4 — `facts` is folded into `infra`, which also carries `fleet_status`; `firewall_list` is removed. The two request tools stand.
> Date: 2026-10-02
> Affects: `../spec/quartermaster_console.md` (I15, §6) · `../spec/claude_agent_harness.md` (I19) · `../spec/mcp_server.md` (I1) · `server/src/modules/infra-request/` · `server/src/controllers/infra-request-mcp.controller.ts` · `server/src/modules/facts/FactsTurnService.ts` (hint) · q-play #1043, #577, #579

## 0. Summary / TL;DR

A firewall request can now be completed inside the conversation. The agent can put a request card in the
conversation. The card's button opens a dialog with four dropdowns, drawn from the live quartermaster policy at the
moment it is pressed. The authenticated person reviews the dialog and submits it, and the submit records the
request through the same quartermaster write route `/infra` uses.

**Presenting the form is not a write; the person's submit is.** The agent never creates an operation and never
chooses the requester. control-plane's pull, its template validation and the human-approved apply are unchanged.
`/infra` stays as the lifecycle console and the manual form.

## 1. Context

- **Reads were already in the conversation.** `fleet_status` and `firewall_list` (#577, #749) answer from the
  projections control-plane pushes; quartermaster is not on that path.
- **Writes were on `/infra`** (#579). The form has four dropdowns from the policy quartermaster answers. The server
  takes the requester from the login session and forwards only the four values. quartermaster checks the policy,
  spends the per-requester allowance and stores an operation. `/infra` also shows pending operations and verdicts.
- **Nothing connected the two** (#1043), so "that's closed, open it" broke halfway.
- **The first version of #1055 handed the person to `/infra`** with a prefilled link. The form preselected only
  values that exactly matched the live policy, and the person submitted there. That design was safe: the link was a
  hint, and the form remained the write boundary.
- **Review pointed out a second design** that keeps the same authority boundaries: a structured form inside the
  conversation, which the person submits. The prefilled link made the person leave the conversation, and no result
  came back to the thread.
- **HJ chose completion in the conversation** (PR #1055 review, 2026-10-02). The team already finishes its GitHub
  work from the chat, so the chat is where people expect to finish things.

## 2. Decision

Firewall requests may be completed inside the conversation through a structured form/dialog that the authenticated
person submits. The agent may propose candidate values and may ask for the form to be shown, but the agent does not
create the infrastructure operation. The requester comes from the session of the click; the form is built from the
live quartermaster policy; quartermaster performs the existing write validation when the person submits.

1. **A separate app-hosted MCP server, `infra`** (`/mcp-relay/infra`), attached to a turn when the quartermaster
   window is configured. It has two tools, and neither is a write:
   - `firewall_request_form` takes optional candidates for `protocol`, `port`, `source` and `target`, and nothing
     else. It posts one card into the token's own conversation and calls quartermaster not at all: no read, no
     write, no allowance.
   - `firewall_request_status` takes no argument. It reads quartermaster's existing console state once and returns
     only the token's own pending operations and verdicts (published with its pull request, rejected with its
     reason). Matching is case-insensitive.
2. **No identity comes from the model.** The tools read the speaker and the conversation from the turn token. The
   card's button carries the four candidates and nothing else. On submit the requester is the clicker, taken from
   the login session through the chat row, never from the card, the dialog or a tool argument.
3. **The dialog is built at the press, from live policy.** The card carries no policy value. A candidate is
   preselected only if it is byte for byte in that field's set: no trimming, no case-folding, no aliases, no
   inference from another field. Each dropdown starts with an empty choice, and all four must be chosen.
4. **The submit is the write.** It calls the existing `QuartermasterWriteClient` with the four values. The handler
   duplicates no quartermaster logic: policy, allowance, bastion checks and storage remain quartermaster's.
   - A recorded request settles the card as recorded, with its operation ID and the four values. The card never says
     applied, opened or approved.
   - A card whose name is not in the clicker's own space is refused. The click route dispatches on the action alone,
     so the handler checks this itself.
5. **One request per card, held in this process.**
   - A recorded card stays taken.
   - A refusal stored nothing, so the card is given back to correct and retry.
   - An outcome that cannot say whether the request was stored keeps the card taken: a timeout, an unreadable
     answer, a lost connection or an error after the call. The request may already be stored, so a second submit of
     the same card could record it twice. The card says this, and claims neither success nor failure.
   - The set lives in memory, so a restart forgets it. A new card can always record a new request, under
     quartermaster's per-requester rate limit. `/infra` has no stronger guard either.
6. **Status is pulled on demand.** Nothing polls quartermaster, and no verdict is pushed into the thread. Once
   control-plane has opened `qm/<op-id>`, the agent can read that pull request with its usual GitHub tools.
   quartermaster returns at most 200 rows per group across every requester, so the tool says that a missing row
   does not prove a request does not exist.
7. **The facts read tools stay as they were** (#577): two read-only projection tools with no arguments. Their hint
   ended with "changing the firewall cannot be done here", which this decision makes misleading. It now says only
   that these read tools do not change the firewall.

**`/infra` is unchanged.** It remains the manual request form, the lifecycle console (pending operations and
verdicts) and the fallback for state that only quartermaster holds. The first version's link handoff and its prefill
are not shipped.

### The control-plane decision on quartermaster's console remains compatible

That decision makes writes "a form" and makes pending operations and verdicts a console surface. The write is still a
structured, human-submitted form; this decision only places it inside the conversation. Nothing in the write path
parses language, so its rejected alternative — a natural-language write path that rebuilds the slot extractor,
refusal prose and gate in quartermaster — does not return. The lifecycle surface stays on `/infra`. This record
cites that decision and does not amend it.

## 3. Alternatives

1. **A direct agent write tool.** Rejected. The agent or model would itself cause the operation, spending the
   person's allowance in their name on the strength of text it read, some of it untrusted.
2. **A prefilled `/infra` handoff.** Safe and technically valid, and it was the first implementation of #1055. It
   was replaced after review because the chosen product priority is completing the request without leaving the
   conversation. The link opened a new tab, and the recorded result never came back to the thread.
3. **Keep the split.** Rejected, because the read → request journey stays broken.
4. **Put the two tools on the facts server.** Not chosen. The facts surface is projection reads that never reach
   quartermaster, and #577's tests hold it to that. A server that reads and writes through the quartermaster
   clients is a different thing, so it is its own.
5. **Dropdowns directly on the posted card.** Not chosen. Their options would be fixed when the card is posted. A
   dialog built at the press reads the policy at that moment, which is as fresh as `/infra` is when it opens. This
   is a freshness and UX choice, not a security requirement: quartermaster re-checks on submit either way.

## 4. Consequences

- A person can read, request and check status without leaving the conversation. No model or agent can create an
  operation or name a requester.
- There are now two presentations of the one write: the `/infra` form and the conversation's dialog. Both call the
  same quartermaster route with a session-derived requester.
  - The conversation records the chat row's address, which may differ in case from the session address `/infra`
    records as it arrived.
  - quartermaster counts the allowance on a folded address, so the limit is shared.
  - The status tool matches case-insensitively.
- The refusal wording exists twice, in the dialog handler and on `/infra`.
- Duplicate suppression is per card and per process (§2.5). This is the same strength `/infra` has, not more.
- Verdicts reach the thread only when someone asks. A pushed update is not built.
- **Open:** the production write path has not been exercised end to end. The first version of this record found,
  on 2026-10-02, that no request had been submitted through `/infra` in production and that no control-plane pull
  request from a console-recorded operation existed; that was not re-measured for this revision. Verifying it takes
  one controlled, permitted submission whose resulting pull request is closed unmerged.
