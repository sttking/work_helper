# Market — Business Intent

> ID prefix: MKT
> Related: `quvi_app.md` (QAP — what an App is and how its calls run) · `agent_custom_context.md` (ACC — a Skill, the personal context setting ACC-I3, person-owned items ACC-I27) · `app_shell.md` (SHL — the rail that opens the market) · ADR [gp6tw1](../adr/gp6tw1-a-market-for-apps-and-skills-anyone-puts-up-only-pickers-get-it.md)

## 1. Purpose / Why

Apps and Skills had two places: the organization's (an Approval Request or `quring.app.publish` puts them in front of everyone) and, for Skills, a person's own (only its owner has it). Something one person made could not reach a colleague without going in front of everyone, and a person's own Skill was out of reach once they left. The **market** is a third place, one screen with a tab per kind: anyone puts an app or a Skill up with no review, it reaches only the people who pick it, it keeps a history of revisions and a maintainer who outlives its author, and who uses it is shown to everyone. Both tabs follow one set of rules, ported from q-play's Skill market, and every put-up goes through one door so that a review step, if one is decided, stands in one place.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| up | The item is in the market: listed, pickable, carried by its picks. |
| down | The item was taken down: not listed, no picks; its revisions, proposals and uses stay. |
| held | A pick carries the revision it holds. |
| following | A pick carries the latest revision. |
| hidden | A pick whose alias something else the person sees took since; it is not carried. |
| open | A proposal no one has decided or withdrawn. |
| taken · declined · withdrawn | A proposal the maintainer took as a revision, turned down, or its author took back. |

### Actions

| Action | Meaning |
|---|---|
| put up | Make an item up at its first revision, with the putter as its maintainer and a following pick of theirs. |
| move | Remove a person's own Skill as the market Skill is put up from it, in the same step. |
| pick | Make a person's pick of an item, held at the revision they were shown. |
| take back | Delete the person's own pick. |
| move on | Set a held pick to the latest revision. |
| follow | Turn a pick to following, or back to held at the revision it carried. |
| carry | Put a picked app in the person's app list, or a picked Skill in the person's turn, under the alias. |
| save | Add a revision on top of the latest. |
| propose | Keep a whole content someone offered the maintainer, on the revision they saw. |
| take | Save an open proposal as the next revision and mark it taken. |
| decline | Mark an open proposal declined. |
| withdraw | Mark an open proposal withdrawn by its author. |
| offer | Stand an offer for someone to become the maintainer, or take it back. |
| accept | The one offered becomes the maintainer. |
| set | An admin of the tab names a new maintainer. |
| take down | Make an item down and delete its picks, in one step. |
| refuse | Answer a write with its reason; nothing is kept. |
| count | Keep one use of an item by a person. |
| show | List to a signed-in person. |
| record | Write one Audit Log line. |

### Other terms

- **market**: the third place for Apps and Skills, apart from the organization's and a person's own; one screen with two tabs, apps and Skills.
- **item**: one app or one Skill in the market. Its **name** is one in its tab: an app's is the word of its address, a Skill's is the word the model calls it by.
- **revision**: the unit an item is saved in, numbered from 1 — an app's bundle (by its hash) and the name its manifest gives; a Skill's application condition and body. A revision is never changed.
- **pick**: one person's subscription to an item — the **alias** it is carried under for them and the revision it holds, or that it follows updates.
- **maintainer**: the one person who keeps an item — saves its revisions, decides its proposals, writes what it needs, hands it over.
- **proposal**: a whole content someone offered the maintainer on the revision they saw, numbered per item.
- **what it needs**: free text the putter writes and the maintainer keeps, up to 1024 characters.
- **use**: for a Skill, a turn of the picker's that loaded it; for an app, a day on which the picker opened its screen.
- **admin of a tab**: for apps a holder of `quring.app.publish`, for Skills a holder of `quring.shared-context.write` — the people a deployment already trusts with the organization's items of that kind.
- **left**: a maintainer whose account can no longer sign in.
- **names a person sees**: for apps, the addresses of the organization's Apps and of the person's other picks; for Skills, the Product skills, the organization's Skills, the Skills of every Group the person is in, the person's own Skills and their other picks.

## 3. Invariants

#### MKT-I1 · Anyone puts an item up, with no review, through one door
- **When**: a signed-in person whose account is usable puts an app or a Skill up
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | put up | move |
|---|---|---|---|---|
| 1 | a Skill, **and** the personal context setting is off | yes | no | no |
| 2 | a Skill, **and** it is not one of the person's own Skills | yes | no | no |
| 3 | the content fails its kind's checks (an app's bundle as `/api/apps` checks it, with no `needs`; a Skill's as a person's own Skill is checked) | yes | no | no |
| 4 | the tab has an item up of that name, **or** an app's name is the address of an organization App | yes | no | no |
| 5 | the name is among the names the person sees (their own Skill being moved aside) | yes | no | no |
| 6 | an app | no | yes — one of the person's own apps as a copy, theirs staying as it is | no |
| 7 | otherwise | no | yes | yes |

- **Also**: an app is one of the person's own apps (one they own, not one shared with them) or a bundle from outside. An own app's address is taken while the app lives (row 4), so its market name is made from that address, the same each time, and the same app is refused while it is up. The data it reads is not shared with it, and the person is told so before they put it up. No Permission is needed — `quring.app.publish` publishes the organization's apps, not market ones. Both kinds go through the same put-up step after their own checks; nothing looks at the item before it is up.
- **See**: MKT-I4 · MKT-I10 · MKT-A1
- **Why**: "anyone puts it up freely" was the decision; the guard is MKT-I2, not a gate. Moving a person's own Skill, rather than copying it, never shows them two Skills of one name. One door, because a review step for both kinds — following the apps' approval rule — is expected but undecided, and should be added in one place.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppUploads.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java`
- **Tests**: none
<!-- /generated -->

#### MKT-I2 · An item reaches only the people who picked it
- **Applies to**: every item that is up
- **Rule**: an app is carried only into the app list (and the empty conversation's Starter Questions) of the people who picked it; a Skill only into the turns of the people who picked it, where MKT-I10 allows. No one else's list or turn has it, whatever their roles or Groups. While a Group of the picker's turns the market off (PID-I43), the pick is kept and not carried.
- **See**: MKT-I10 · QAP-C2 · PID-I43
- **Why**: an app's calls and a Skill's instructions run with the picker's rights; one person's upload must not land in everyone's screen and turns.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppStarters.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppsController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java`
- **Tests**: none
<!-- /generated -->

#### MKT-I3 · A pick holds the revision the person was shown, unless they follow updates
- **When**: a person picks, moves on, or turns following on or off
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | pick | move on | follow |
|---|---|---|---|---|---|
| 1 | picking or moving on, **and** the revision the person sends is not the latest | yes | no | no | no |
| 2 | picking | no | yes, held at that revision | no | no |
| 3 | moving on | no | no | yes | no |
| 4 | otherwise | no | no | no | yes — on carries the latest from then on; off holds the latest at that moment |

- **Also**: the putter's own pick follows updates. A maintainer's held pick is moved on to each revision they save.
- **Why**: a change reaches a picker only when they take it, or chose to take every one unseen. Holding a revision the person never saw — the newest at the moment the request lands — would carry something they did not look at, so a stale one is refused rather than replaced.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketPick.java`
- **Tests**: none
<!-- /generated -->

#### MKT-I4 · A name is one per tab; a person who already sees it picks under an alias
- **When**: a person picks an item
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | pick |
|---|---|---|---|
| 1 | the person already picked it | yes | no |
| 2 | the alias (the item's name when none is given) is not of its kind's form — an app's address word, a Skill's name | yes | no |
| 3 | the alias is among the names the person sees | yes, naming the clash | no |
| 4 | otherwise | no | yes, under that alias |

- **Also**: names and aliases are compared ignoring case. An organization App is refused an address that is a market app's name or anyone's app alias.
- **See**: MKT-A2
- **Why**: an app's address and a Skill's name each have to mean one thing for one person — the address opens one screen and the model calls one Skill by its name. "First come keeps the name" would refuse the item to anyone whose own thing shares it.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppsController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java`
- **Tests**: none
<!-- /generated -->

#### MKT-I5 · Only the maintainer saves; anyone else proposes; every write starts from the latest revision
- **When**: a person saves, reverts, proposes, takes, declines or withdraws
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | save | propose | take | decline | withdraw |
|---|---|---|---|---|---|---|---|
| 1 | saving, reverting, taking or declining, **and** the person is not the maintainer | yes | no | no | no | no | no |
| 2 | proposing, **and** the person is the maintainer | yes | no | no | no | no | no |
| 3 | withdrawing, **and** the person is not the proposal's author | yes | no | no | no | no | no |
| 4 | taking, declining or withdrawing a proposal that is not open | yes | no | no | no | no | no |
| 5 | saving, reverting or proposing on a revision that is not the latest, **or** taking a proposal made on one | yes | no | no | no | no | no |
| 6 | saving or proposing content that fails its kind's checks (MKT-I1 row 3) | yes | no | no | no | no | no |
| 7 | saving, reverting or taking content equal to the latest revision's | yes | no | no | no | no | no |
| 8 | saving or reverting | no | yes | no | no | no | no |
| 9 | proposing | no | no | yes | no | no | no |
| 10 | taking | no | no | no | yes | no | no |
| 11 | declining | no | no | no | no | yes | no |
| 12 | otherwise | no | no | no | no | no | yes |

- **Also**: a proposal made on an older revision stays open; its author withdraws it and proposes again on top. A picker who copies a picked app into an App of their own (QAP-I11) saves nothing here: the copy is theirs and the item is unchanged.
- **See**: QAP-I11
- **Why**: one keeper, and a write made on an older revision would silently undo what came between.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketProposal.java`
- **Tests**: none
<!-- /generated -->

#### MKT-I6 · The maintainer changes only by an accepted offer, or by an admin when they left
- **When**: a person offers, accepts or sets the maintainer
- **Evaluation**: first matching row, top to bottom

| # | Condition | refuse | offer | accept | set |
|---|---|---|---|---|---|
| 1 | offering, **and** the person is not the maintainer | yes | no | no | no |
| 2 | offering or setting to an account that is not usable, **or** offering to the maintainer | yes | no | no | no |
| 3 | answering, **and** no offer to the person stands now | yes | no | no | no |
| 4 | setting, **and** the person is not an admin of the tab | yes | no | no | no |
| 5 | setting, **and** the maintainer has not left | yes | no | no | no |
| 6 | offering to someone | no | yes | no | no |
| 7 | answering yes | no | no | yes | no |
| 8 | setting | no | no | no | yes |
| 9 | otherwise | no | yes, the offer is taken back | no | no |

- **Also**: row 9 is offering to no one, or answering no. A maintainer who left is shown as such on the item. An offer taken back or made to someone else in between is not answered.
- **Why**: an item outlives its author; the departure is already known from the account, and an admin naming a keeper is the way out of an item no one can keep — only then, since otherwise the maintainer hands it over.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketItem.java`
- **Tests**: none
<!-- /generated -->

#### MKT-I7 · The maintainer or an admin takes an item down, and its picks go with it
- **When**: a person takes an item down
- **If all**:
  - the item is up
  - the person is its maintainer **or** an admin of its tab
- **Then**: take down — its picks are deleted in the same step, its revisions, proposals and uses stay, and its name is free
- **Otherwise**: refuse
- **Also**: putting the name up again makes a new item; the old picks do not come back and each person picks it anew.
- **Why**: a pick of an item that is down carries nothing and would hold its alias against the person; restoring picks on a re-upload would put something back into lists and turns its pickers did not choose again, and a re-upload may be a different thing under the same name.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketItem.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketPickRepository.java`
- **Tests**: none
<!-- /generated -->

#### MKT-I8 · Every person's uses of every item are shown to everyone
- **Applies to**: uses of an item by the people who picked it
- **Evaluation**: first matching row, top to bottom

| # | Condition | count |
|---|---|---|
| 1 | a turn of the picker's loaded the picked Skill under the alias it carried, the load did not fail | yes, once per Skill per turn |
| 2 | the picker opened the picked app's screen in the console | yes, once per app per day (UTC) |
| 3 | otherwise | no |

- **Also**: the market shows, per item, each person who used it, how often and when last, to every signed-in person; picking says so. Uses stay when the item is taken down.
- **Why**: who uses an item tells whether it is alive and whom to ask. Picking is not using. An app has no turn, so its equivalent of "a turn that called it" is a day on which the picker opened it — counting each open would count refreshes, and an app may call no tool at all.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppsController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketUseRepository.java` · `quvi-web/frontend/src/AppScreen.tsx`
- **Tests**: none
<!-- /generated -->

#### MKT-I9 · Two writes on one item never interleave
- **Applies to**: every write on an item
- **Rule**: each write's checks — that the item is up, who keeps it, which revision is the latest, whether an offer stands — hold until it is made, from either of a deployment's servers. A second write that no longer fits is refused, never half made. Two claims of one name, alias, revision number or proposal number made at once leave one; the other is refused, never a server error.
- **Why**: every rule above is a check followed by a write.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketItemRepository.java` · `quvi-agent/src/main/resources/db/changelog/v1.0.0/039-create-market.xml`
- **Tests**: none
<!-- /generated -->

#### MKT-I10 · A market Skill loads where the person's own Skills load
- **When**: the Orchestrator builds a turn's system prompt
- **If all**:
  - an account opened the turn, and it picked the Skill
  - the personal context setting is on (ACC-I3, ACC-I27)
- **Then**: carry the Skill in that turn, under the alias, in the Skill list after the person's own Skills (`## Market skills`)
- **Otherwise**: do not carry it
- **Also**: picking a Skill and putting one up are refused while the personal context setting is off — nothing is picked that would not load. Taking a pick back is always allowed.
- **See**: ACC-I3 · ACC-I27
- **Why**: the setting is a deployment's decision whether per-person instructions may steer its answers (ACC-I3); a Skill a person picked from a colleague is such an instruction, and one that bypassed the setting would let any upload change answers in a deployment that kept them closed. The same closing of the registration surface as ACC-I3 keeps a person from picking something that silently never loads.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContextBlock.java` · `quvi-agent/src/main/java/com/daquv/quviagent/customcontext/CustomContexts.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### MKT-C1 · What the market shows
- **Applies to**: `GET /api/market`, to every signed-in person whose account is usable and whose Groups do not turn the market off (PID-I43)
- **Rule**: every item that is up, each with its kind, name, what it needs, maintainer (and whether they left), a standing offer, its latest revision (an app's bundle and manifest name; a Skill's application condition and body), how many picked it, how many proposals are open, the caller's own pick (alias, following or the revision held, hidden or not), and each person's uses. Also the tabs the caller is an admin of, whether the personal context setting lets people pick and put up Skills, and the caller's own Skills that can be put up. A revision list, one revision, and an item's proposals are read on their own.
- **Why**: the screen draws both tabs from one read; the content a save or proposal starts from is the one the person was shown (MKT-I5).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/MarketApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketController.java`
- **Tests**: none
<!-- /generated -->

#### MKT-C2 · The writes
- **Applies to**: every write under `/api/market`
- **Rule**: put up an app (`POST /api/market/apps` — an `app-input` body without `needs`, its `id` the name, or the `appId` of one of the caller's own apps) or a Skill (`POST /api/market/skills` — one of the caller's own Skills by id); pick, take back, move on, follow (`POST …/{id}/pick`, `…/pick/delete`, `…/pick/move`, `…/pick/follow`); save, revert, what it needs, take down (`…/revisions`, `…/revert`, `…/requirements`, `…/delete`); propose, take, decline, withdraw (`…/proposals`, `…/proposals/{n}/take|decline|withdraw`); offer, answer, set (`…/handover`, `…/handover/answer`, `…/maintainer`). A write names the revision it started from where MKT-I3 and MKT-I5 ask for one. A refusal is the common error envelope with a `market.*` code. The actor is the person signed in; only an offer and a set name another person.
- **See**: MKT-I1 · MKT-I3 · MKT-I5 · MKT-I6 · MKT-I7
- **Why**: GET reads and POST writes, as every seam of the product (`service_seam.md`).

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/contract/MarketApi.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketController.java`
- **Tests**: none
<!-- /generated -->

#### MKT-C3 · Every write and refusal leaves one Audit Log line
- **Applies to**: every write and refusal under `/api/market`
- **Rule**: record one line naming the actor, the item (`market:<app|skill>:<id>`, a refusal `market:<id>`, a refused put-up `market:<app|skill>`) and what was done or the refusal's code. No name, body, bundle or what-it-needs text is in it.
- **Why**: an item reaches its pickers' screens and turns, so who changed it is the first thing asked when something goes wrong; the content stays with the item.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/market/MarketAudit.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditEntry.java` · `quvi-agent/src/main/java/com/daquv/quviagent/relay/AuditKind.java`
- **Tests**: none
<!-- /generated -->

#### MKT-C4 · The market is a tab of 둘러보기, with two tabs of its own
- **Applies to**: the console's market screen
- **Rule**: 둘러보기 has the apps the person opens and the market, and the market opens at its app tab. Its tabs are the apps and the Skills; each lists the items up as cards, has its own put-up — an app's starts at the person's own apps to pick from, and a folder of the computer is the second way — and opens an item's page with its revisions, proposals, uses and — for its maintainer or an admin — its keeping. Picking says the use will be shown to everyone; following says a change arrives unseen.
- **See**: SHL-I6 · SHL-C2
- **Why**: one place for both kinds, as decided. A person looks for an app among their own first and in the market when it is not there, so the two stand side by side.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/explore/ExploreScreen.tsx` · `quvi-web/frontend/src/market/Market.tsx` · `quvi-web/frontend/src/market/api.ts`
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### MKT-A1 · A market app has no `needs`, and organization apps keep their own door
- **Applies to**: the app tab and `/api/apps`
- **Rule**: an app put up in the market has no `needs`; who sees it is who picked it. The organization's Apps stay published by `quring.app.publish` and shown by `needs` (QAP-C2), untouched by the market.
- **See**: QAP-C2 · MKT-I2
- **Why**: a role condition on top of a pick would show nothing to a picker who lacks the role, or something to nobody; the organization's apps answer a different question — what everyone in a role sees.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/apps/AppUploads.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java`
- **Tests**: none
<!-- /generated -->

#### MKT-A2 · A pick shadowed after it was made is not carried
- **Applies to**: a pick whose alias something else the person sees took after it was picked
- **Rule**: the pick is hidden: an organization App with that address, or a Skill of that name ahead of it in the list (Product, organization, Group, own), is the one carried, and the market shows the pick as hidden until the person picks it again under another alias.
- **See**: MKT-I4
- **Why**: a person's own Skills are also written on the data surface's owner screen, which knows nothing of the market, so a clash cannot always be refused when it is made; carrying both would put two lines of one name in front of the model, and the earlier layer already wins a call by that name.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/adapter/nativeloop/NativeLoopSession.java` · `quvi-agent/src/main/java/com/daquv/quviagent/market/Market.java`
- **Tests**: none
<!-- /generated -->

## 6. Out of scope

- **A review or approval before an item is up**: none now. Whether both kinds take the apps' approval rule is open (see Open questions).
- **Moving an item from the market to the organization's**, or from the organization's to the market: neither exists.
- **A conversation saving its change to a picked market Skill**: quring's turns do not offer Skill drafts, and the Orchestrator's context tools edit only the organization's, Groups' and the person's own items; the market is changed on its screen only.
- **A notice of a handover offer or a proposal**: seen on the market screen only.
- **What an App may call and how**: `quvi_app.md`. **What a Skill may say**: `agent_custom_context.md` (ACC-I1-S).
- **An App the product ships**: never in the market.

## Appendix

### Open questions

- Whether apps and Skills put up in the market go through the apps' approval rule before they are up, and what that rule is — undecided (조원호, 2026-12-17). The put-up door (MKT-I1) is where it would stand.
