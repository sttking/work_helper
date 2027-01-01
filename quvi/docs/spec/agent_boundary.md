# Agent boundary — Business Intent

> ID prefix: BND
> Related: `audit_log.md` (AU-C11 — quring's lines) · `quring_identity.md` (PID-I31 — what a Group closes · PID-I5, PID-I37 — server grants) · `remote_dirs.md` (RD-I4–RD-I7 — remote calls · RD-I29, RD-I30 — who may use a server) · `pc_files.md` (PCF — files on the PC) · `quvi_app.md` (QAP-I4 — who an App is shared with) · `approval.md` (AP — a Permit is another thing) · `quring.md` (QRG-I4 — a write is confirmed)

## 1. Purpose / Why

quring's agent acts beyond the conversation: it calls attached servers, runs commands on servers and on the person's PC, uses the PC's files, and shares what it made. Each of these has rules of its own on who may do what. A company that puts an agent to work asks three questions across all of them: what does the organization allow at most, what did each person allow on top of that, and on what ground did this one act run. This file owns the three answers — the Organization Limit, the Allowance and the Basis — so that every boundary, those that stand and those still to come, answers in the same words. It adds no question to the person: what is asked stays each boundary's own.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| standing | An Allowance that lets its act run. |
| ended | An Allowance that no longer does (BND-I4). |
| blocked | An act that an Organization Limit, the product or the person's own block stopped. |
| declined | An act its person was asked about and said no to. |

### Actions

| Action | Meaning |
|---|---|
| run | Let the act happen. |
| ask | Wait for the person's decision before the act. |
| refuse | Do not let the act happen, and say why. |
| allow | Make an Allowance. |
| withdraw | End an Allowance by hand. |
| number | Give a change of an Organization Limit the next Limit Version. |
| record | Append one line to quring's Audit Log. |

### Other terms

- **Boundary**: one way the agent reaches beyond the conversation, with its own spec: attached servers, remote servers, commands on the PC, PC files, sharing, and screen control.
- **Organization Limit**: what the organization lets the agent do at most, set by an administrator: what a Group closes, what it asks first, who may use a server, what the deployment lets PC files do, and the list of sites and apps for screen control.
- **Limit Version**: one number of the deployment that rises at each change of any Organization Limit.
- **Allowance**: a person's own standing yes, inside the Organization Limit, by which later acts run without asking: a command remembered on a PC, a folder opened on a PC, a server connected. A yes to one card is not one; it is used up by that act.
- **Basis**: the ground on which one act ran or was stopped (BND-C1).
- **screen control**: the agent looking at and pressing a site or an app on the person's PC as the person would.

## 3. Invariants

#### BND-I1 · Anyone's block blocks
- **Applies to**: every act of the agent at every boundary
- **If all**:
  - the product does not close it
  - no Organization Limit closes it
  - the person has not blocked it
- **Then**: run it, or ask first where the boundary says so.
- **Otherwise**: refuse. No Allowance, no yes on a card and no instruction in a conversation opens what one of the three closes.
- **Why**: a person who can allow past the organization makes its limit a suggestion, and an organization that can open past the person's own block makes that block one.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### BND-I2 · A limit is a setting, and nothing is limited until it is set
- **Applies to**: every Organization Limit but the one on screen control
- **Rule**: a new deployment has none. A boundary keeps the first values its own spec gives; this file closes nothing that was open.
- **See**: BND-I8
- **Why**: a limit nobody chose stops work nobody meant to stop, and the first person it stops learns only that the agent cannot do it.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### BND-I3 · Every change of a limit makes a new version, and the older ones stay
- **When**: an Organization Limit is changed, whoever changes it and from wherever
- **Then**: number it, in the same step that saves the change. The version holds who, when, which limit, and the whole of that limit as it stands after the change.
- **Otherwise**: a change that leaves the limit as it was makes no version.
- **Also**: no version is edited or deleted, the Audit Log's retention included. When the version cannot be kept, the change is not made.
- **See**: BND-C2
- **Why**: "what could the agent do last Tuesday" is asked after something went wrong, when the limit has usually been changed since. A list of differences answers only while every difference is there; a whole one answers alone. Unlike a line of the Audit Log (AU-I6), the version is part of the setting: a limit whose number is missing would be named by the lines that follow under an older content.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/group/GroupLimits.java` · `quvi-agent/src/main/java/com/daquv/quviagent/limit/LimitVersions.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/ServerManagers.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/PcFileSettings.java`
- **Tests**: none
<!-- /generated -->

#### BND-I4 · An Allowance is the person's own and stands until it ends
- **Applies to**: every Allowance
- **If any**:
  - the person withdrew it, or an administrator withdrew it for them
  - an Organization Limit now closes what it lets run
  - the deployment set a period for Allowances and it is over, or set that none is kept (BND-C4)
  - what it is about is gone: the conversation, the PC's link, the server
- **Then**: it is ended: ask before the next act, or refuse it, as if it had never been made. An ended Allowance does not come back; the person allows anew.
- **Otherwise**: it stands, with no end of its own.
- **Also**: nobody makes an Allowance for another person, and one person's never lets another's act run.
- **See**: BND-A2
- **Why**: a yes that lapses by itself asks the same question again, and people who are asked the same thing learn to press without reading. An organization whose rules demand a period sets one.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/allowance/Allowances.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/remotedir/RemoteCalls.java`
- **Tests**: none
<!-- /generated -->

#### BND-I5 · Every act says on what ground it ran or was stopped
- **Applies to**: every line of quring's Audit Log that tells how an act at a boundary ended, or that a person was asked about one
- **Rule**: the line holds the Basis (BND-C1) and the Limit Version in force at that moment. A person's press, an Allowance and a rule that asks nothing are three different grounds and never share a word.
- **See**: AU-C11
- **Why**: "approved" for all three tells an auditor that a person looked at what nobody saw.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditEntry.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/ToolGate.java`
- **Tests**: none
<!-- /generated -->

#### BND-I6 · Blocked is what a boundary stopped; a person's no is an answer
- **Applies to**: whether a line is allowed or blocked (AU-I2), for an act at a boundary that did not run
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | an Organization Limit, the product or the person's own block stopped it | blocked |
| 2 | the person was asked and declined, stopped everything, or did not answer in time | allowed, with the person as its Basis |
| 3 | otherwise | allowed, with what went wrong as its Reason |

- **Also**: what the desktop app refuses before anything ran is row 1. It does not tell a blocked file from a missing one
  (PCF-I17), so a missing one is there too.

- **Why**: who filters for blocked lines looks for what somebody tried and could not do. A declined card is the check working as meant, and counting it there buries the others.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/QuringAuditLog.java`
- **Tests**: none
<!-- /generated -->

#### BND-I7 · The record never holds what was seen, typed or read
- **Applies to**: every line, Limit Version and Allowance quring keeps
- **Rule**: they hold names, codes, ids, counts and times. They hold no picture of a screen, no typed value, no secret, no content of a file or a page, and no text a person wrote — but what an administrator wrote as the limit itself, a pattern or a blocked place, is in the Limit Version, which holds that limit whole (BND-I3). A folder on a PC is told as a folder of that PC, without its name, unless the PC files spec lets the deployment record paths (PCF-C6). A site is told as BND-C5 says.
- **See**: AU-C11
- **Why**: the record is read by more people, and kept longer, than what it is about.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### BND-I8 · Screen control is off until the organization turns it on, and reaches only what is listed
- **Applies to**: screen control on every deployment
- **If all**:
  - an administrator turned it on
  - the site or the app is on the organization's list
  - the person allowed that site or app
- **Then**: run it, or ask first where the act is hard to undo.
- **Otherwise**: refuse.
- **See**: BND-A1
- **Why**: a browser is signed in to the person's bank, their approvals and their payroll. A server a person connects chose to serve agents and says what it offers; a site seen through the screen did not, and its owner's terms are not asked by the press. The other boundaries reach one named thing at a time, and this one reaches whatever the person can.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### BND-I9 · Tightening takes effect at once; widening is the hand of the one it concerns
- **Applies to**: a change of an Organization Limit, a person's block, and an Allowance
- **Evaluation**: first matching row, top to bottom

| # | Condition | run | ask |
|---|---|---|---|
| 1 | the person withdraws an Allowance or blocks something of their own, in a conversation or on a screen | yes, from the next act on | no |
| 2 | the person allows | no | yes, that person, at the place where the act would otherwise be asked |
| 3 | an administrator changes an Organization Limit or withdraws another person's Allowance in a conversation | no | yes, that administrator, on a card (QRG-I4) |
| 4 | otherwise | no | yes |

- **Also**: an act that is already running when its Allowance ends is not cut off by that; stopping it is the boundary's own.
- **Also**: a PC that is not connected when an Allowance ends learns of it later, and an act it reports as run on that Allowance meanwhile is refused where the server still holds the act back.
- **Why**: a question before tightening only slows it. A widening asked anywhere else than of the one it concerns is what an attacker would want.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/EditAreasTool.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/AllowancesArea.java`
- **Tests**: none
<!-- /generated -->

#### BND-I10 · This record adds no question
- **Applies to**: every boundary
- **Rule**: keeping versions, Allowances and grounds asks the person nothing. A boundary asks at the first use of something, and before an act that is hard to undo; what else it asks is its own spec's, with its reason there.
- **Why**: each needless question takes weight from the ones that matter.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### BND-C1 · The words of a Basis
- **Applies to**: the Basis of a line (BND-I5)
- **Evaluation**: first matching row, top to bottom

| # | Condition | record |
|---|---|---|
| 1 | an Organization Limit stopped it, or, on the line of a question, made it ask | `limit` |
| 2 | the desktop app stopped it by its own judgement, such as for a place it always blocks or one the person blocked | `app` |
| 3 | the product stopped it | `product` |
| 4 | the person decided this one act, yes or no, or let its question lapse; or had left out the tool themselves | `person` |
| 5 | it ran on an Allowance | `allowance`, with the Allowance's id where it has one |
| 6 | otherwise | `rule` |

- **Also**: `rule` on the line of an act says that no rule asked; on the line of a question, that the tool, its server or the
  boundary's own rule asked.
- **Also**: a line from before this rule, or of an act whose app does not say, has no Basis, and none is made up for it.
- **Why**: a reader asks who let this through — a person, a person earlier, or nobody because no rule asked — and who stopped it. What exactly the rule was stands in the line's Reason and Target.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditEntry.java` · `quvi-web/frontend/src/audit/AuditLog.tsx`
- **Tests**: none
<!-- /generated -->

#### BND-C2 · Reading the limit of a moment
- **Applies to**: a question of what the Organization Limit was at a time or at a Limit Version
- **Rule**: the answer is each limit as its last version up to then holds it, with who changed it and when. A limit that had no version by then is told as not recorded, never as absent. Who reads it is who reads every line of quring's Audit Log (AU-C12); a Universe Admin, who reads only some, does not. It is read in a conversation, by a time or by the number a line holds, and nobody changes it there.
- **Why**: a limit is about everybody, so a reader of some people's lines cannot be shown a part of it that means anything. What stood before versions were kept is not known, and saying "none" would be a false record.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/LimitsArea.java`
- **Tests**: none
<!-- /generated -->

#### BND-C3 · One list of a person's Allowances
- **Applies to**: every Allowance of every boundary
- **Rule**: the person asks for the list in a conversation and is shown each one: what it lets run, on which PC or server, since when, and whether it stands. They withdraw one, or all of them, there. An administrator who manages people reads and withdraws another person's the same way, without the text of what it lets run. Making and ending an Allowance is each one line of the Audit Log.
- **See**: BND-I9
- **Why**: Allowances given one at a time in several places are forgotten; one that nobody remembers is one nobody withdraws.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/allowance/AllowanceSource.java` · `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/AllowancesArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/mcpregistry/McpAllowances.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcGrantCopies.java`
- **Tests**: none
<!-- /generated -->

#### BND-C4 · What a deployment sets for Allowances
- **Applies to**: the Allowances quring itself decides the life of (BND-A2)
- **Rule**: a period in days after which one ends, unset at first; and whether any is kept at all, kept at first. Where none is kept, the choice to be asked no more is not offered, and those that stood end. Both are Organization Limits, so a change has its Limit Version. A place on a PC has settings of its own for the same two (PCF-C5).
- **Why**: most organizations want neither; one with an audit rule on standing permissions needs one of the two.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/areas/settings/AllowanceLimitsArea.java` · `quvi-agent/src/main/java/com/daquv/quviagent/settings/AllowanceSettings.java` · `quvi-desktop/src/main/relay/relay.ts`
- **Tests**: none
<!-- /generated -->

#### BND-C5 · How a site is named in the record
- **Applies to**: a line about screen control of a site
- **If all**:
  - the site is on the organization's list
- **Then**: record its host name, such as `hr.example.com`, with no path, query or title.
- **Otherwise**: record that a site outside the list was refused, without its name.
- **Why**: a listed site is the organization's own choice, so its name tells nothing private. An unlisted one is where the person happened to be, and a hospital's or a job board's name is theirs.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### BND-A1 · Only screen control starts closed
- **Applies to**: the first value of each boundary
- **Rule**: BND-I2 leaves every other boundary open until limited; screen control is closed until opened.
- **Why**: see BND-I8. The rule that limits are settings holds for both; only the first value differs.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### BND-A2 · A connected server's life is not quring's to set
- **Applies to**: the connection of an attached server
- **Rule**: BND-C4 does not reach the connection of an attached server. It ends when the person or an administrator withdraws it, when that server no longer honours it, or when the server is removed from quring.
- **Why**: the server that issued the grant decides how long it lives, and ending it early on quring's side would send the person through a sign-in elsewhere that the other side did not ask for.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

#### BND-A3 · An Allowance made on a PC runs only while the PC's and the server's both stand
- **Applies to**: an Allowance made on a PC
- **Rule**: an Allowance made on a PC is kept there, and quring keeps a copy: its id, server, PC, conversation, times, and a digest of what it covers, never the command. An act runs unasked only while both stand (RD-I2a); of a place on a PC (PCF-I19) quring's copy has no name, and what comes from one withdrawn is not taken even while the app has not heard of it. quring's copy is made only when the person chooses so in the window of that PC, so it is listed and withdrawn in one place, and ending it is enough: the next act is asked.
- **Why**: a server that could make one alone would let whoever reaches the server run commands on every PC; a PC that kept one alone could not be told to stop from anywhere else, and one it lost touch with would go on.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/allowance/Allowances.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcCalls.java` · `quvi-agent/src/main/java/com/daquv/quviagent/pccall/PcGrantCopies.java`
- **Tests**: none
<!-- /generated -->

#### BND-A4 · The data surface keeps its own record
- **Applies to**: what the data surface refuses or approves
- **Rule**: a Basis and a Limit Version stand on quring's lines only. What the data surface refuses or approves is in its own Audit Log (AU-A5), whose lines already name who approved a saved write (AU-C9).
- **Why**: the two records are joined by the Call ID (AU-C16); copying quring's ground into the other would be a second authority for one fact.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **What each boundary asks, and its card**: its own spec.
- **Access to data** — rows, columns and masking: `access_shaping.md`. **A one-time release from masking**: the Permit of `approval.md`.
- **How screen control looks and presses**: not written yet; this file sets only what it must obey.

## Appendix

### Open questions

- What the PC's record is worth: what ran on a PC reaches the server as the app tells it, so a changed app can tell it wrongly. The act itself was handed out by the server and is recorded there; its Basis is the app's word.
