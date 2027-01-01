# bn4k7w. Every agent boundary has an organization's limit, a person's allowance and a recorded ground — Decision Record

> Date: 2026-12-28
> Decision: The agent's reach is ruled in three layers everywhere: an Organization Limit with numbered versions, a person's Allowance that
>   stands until withdrawn, and a Basis on every line of the record. Screen control starts off and reaches only listed sites and apps.
>   A site is named in the record only when it is on the organization's list.
> Rejected: a record per boundary — "who let this through" would need a different reading for each; allowances that lapse by default — the
>   same question comes back and is pressed unread; keeping differences between limits — one lost difference spoils every later answer;
>   screen control open until limited, as the others are — a browser is signed in to everything the person is; naming every site — it
>   records where a person was, not what the agent did
> Affects: `../spec/agent_boundary.md` (new, BND) · `../spec/audit_log.md` · `../spec/ui_glossary.md`

## 1. Context

quring already limits what the agent reaches: a Group closes or asks tools, a server has a list of who may use it, a PC has blocked places,
an App is shared by its owner. Read on 2026-12-28, the record of those limits had holes:

| Where | What the record could not say |
|---|---|
| a remote command | `approved` stood for a person's press, a remembered approval and a command no rule asks about |
| a call a rule stopped | it was marked allowed, so filtering for blocked lines did not find it |
| a Group's restrictions | that they changed, not to what |
| a server a person connected | nothing at all; the disconnection did not name the server |
| the deployment's PC file settings | nothing at all |

A new boundary, screen control, was about to be added with a scheme of its own.

## 2. Decision

- **Three layers, one vocabulary**, for the boundaries that stand and for new ones. Anyone's block blocks (BND-I1).
- **A version is the whole limit**, one number for the deployment, saved in the same transaction as the change (BND-I3).
- **An Allowance stands until withdrawn.** A deployment may set a period or keep none (BND-I4, BND-C4).
- **A Basis tells a press from an Allowance from a rule** (BND-I5, BND-C1), and a limit's stop is a blocked line (BND-I6).
- **Screen control is off at first and by list** (BND-I8). It is the one exception to "nothing is limited until it is set" (BND-I2).
- **Only a listed site is named**, by host (BND-C5).

## 3. Why

- An auditor asks one question of all boundaries, so the answer has to stand in the same column.
- One number for the deployment lets a line name the limit it ran under with one value, and lets a time be asked without knowing which
  limit to look at.
- The company's rule is that limits are settings and the first value is none. It holds because each boundary so far reaches one thing that
  was named on purpose. A screen reaches whatever is open, so there the list has to come first.
- The person is asked no more than before: all of this is read from what already happens.

## 4. Consequences

- **`agent_boundary.md`** — new. The rules above.
- **`audit_log.md`** — AU-C11 names the Basis and the Limit Version as part of a quring line.
- **`ui_glossary.md`** — Organization Limit, Limit Version, Allowance, Basis.
- A Group restriction, a server's list of people and the PC file settings each gain a step that keeps the version; a change fails when that fails.
- Lines from before have no Basis, and limits from before have no version until they are next changed. Nothing is filled in afterwards.
- The desktop app has to tell the server when an act ran on a remembered approval. Until a PC has that app, its lines say what the old app says.
