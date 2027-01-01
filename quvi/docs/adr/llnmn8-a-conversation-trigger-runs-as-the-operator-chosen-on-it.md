# llnmn8. A Conversation Trigger runs as the Operator chosen on it, not the one who saved it last — Decision Record

> Date: 2026-11-02
> Decision: A Conversation Trigger's Operator is chosen on the Trigger from the Universe's Universe Admins and System Admins — the
>   people who pass the same check the run makes before it starts. A new Trigger defaults to its creator; a save that
>   does not carry the field keeps it, whoever saves. Choosing someone else is said on the screen and not told to that
>   person. A saved Operator that can no longer run the Trigger is kept on a save that turns it off and
>   refused on a save that leaves it on.
> Rejected: a dedicated service account — every other unattended path runs as a designated person and refuses a
>   substitute identity; running as subscribers the way MCP Event does — a Trigger delivers to named recipients, where
>   MCP Event itself runs as the operator, and a turn per subscriber multiplies LLM turns; letting an operator only take
>   a Trigger over themselves — handing one over would need the receiver to come in; a free-text user id as on a Code
>   Mapping — it accepts accounts that fail at the first run; notifying the chosen Operator — there is no channel that
>   reaches one person outside the product.
> 영향 도메인: conversation_trigger, notification, ui_glossary

## 1. Context

The Conversation Trigger opened its turns as "the operator who last saved it", and the spec left open whether that
should become a dedicated account (issue 2554, "decide: execution identity — first").

"Last saved" moved the identity silently. An operator who fixed one word of a colleague's question became the
Operator, and the turn from then on read what that operator could read — a different set of rows and
masks, with neither of them told. Toggling the switch on the list was a save too.

Every other path that leaves without a person already had an answer. ADR [0144](0144-execution-without-a-person-gets-a-designated-one.md)
put a designated person on Document reads, Code Mapping collection and Query Guard measurement, and refused a
substitute identity when that person was no longer valid. ADR [0167](0167-direct-connections-run-as-the-subject-when-the-connection-says-so.md)
made direct connections switch to that person's role when the connection says so. MCP Event runs a condition as its
subscriber and named the service identity as the thing it must not do (`mcp_event.md` MEV-I1). ADR
[0170](0170-operators-edit-in-the-owners-seat.md) reruns a report saved by an operator as its owner.

## 2. Decision

**The Operator is a field of the Trigger, chosen from the Universe's Universe Admins and System Admins.**

- The candidates are the people who pass the check the run already makes before it starts (in the Universe, Universe
  Admin or System Admin). One judgement serves both, so nobody can be chosen who would then be refused, and nobody is
  refused who could be chosen.
- A new Trigger defaults to its creator. A save that does not carry the field — the list switch, an older client —
  keeps the saved Operator. Saving no longer changes it.
- Choosing someone else is stated under the field: the next turn opens with that person's permissions and the
  conversation appears in their list. The screen says that the person is not notified.
- Whoever holds a deployment-wide role the saver lacks (System Admin) cannot be chosen, is not a candidate, and a Trigger
  already run by such an Operator cannot be saved on by that saver — only a save that turns it off. A turn runs with
  the Operator's roles, and System Admin reads Traces across Universes; a Universe Admin must not borrow that by writing
  the question. Roles have no rank, so the test is "a deployment-wide role the saver lacks", not a comparison.
- If the saved Operator has since left the Universe or lost the role, a save that turns the Trigger off
  keeps it and a save that leaves it on is refused until another Operator is chosen. The run-time refusal is
  unchanged.
- QuviBot Triggers and Orchestrator Triggers take the same field; each screen reads the candidates through its own
  relay.

## 3. Why

**A designated person, not a service account.** The four precedents above agree, and for the reason 0144 gave: an
identity nobody chose is not an absence of identity — it is whatever the deployment's account can read, written down
nowhere. A dedicated account would make the widest read path in an alerting feature, which is exactly what MEV-I1
refused.

**Not the MCP Event shape.** Its subscriber identity only differs from this one when people subscribe for
themselves. A subscription delivered to a named recipient (mail, Webhook) already runs as the operator who set it up
— recipients have no account — and every Trigger delivery is to a named recipient. Running the turn once per
subscriber would multiply LLM turns and conversations, and fits neither QuviBot Triggers (they edit the Semantic
Layer) nor API-call Triggers (the caller holds a key, not an identity). Personal scheduled questions are what outside
orchestrators already do with the person's own token.

**Choosing, not only taking over.** Three shapes were drawn: take-over only, choose from the operators, free text.
Take-over had no consent problem but made every handover wait for the receiver. Free text matched the Code Mapping
field but accepted accounts that would only fail at the first run. Choosing from the operators let a handover happen
in one save and made an impossible choice impossible to make; its cost — a person can be named without knowing — is
stated on the screen rather than hidden.

**No notification yet.** Notification reaches named recipients only (`notification.md` I4) and accounts hold no
address. An in-product signal like the Issue menu dot is possible but is a separate change; the conversation that
appears in the person's list, marked as started by a Trigger (`conversation_trigger.md` I6), is the first sign they
get.

## 4. Consequences

- **`conversation_trigger.md`** — the Operator in Vocabulary is the one chosen; I17 holds the choice,
  its default, the keep-on-silent-save rule and the off/on asymmetry; the contract lists the candidates endpoint; the
  open question on a dedicated account is closed.
- **`notification.md`** — I5 names the Trigger's Operator instead of its last saver.
- **`ui_glossary.md`** — Operator also covers the Conversation Trigger; the screens call the field Operator, as they do
  for Document Query and Code Mapping collection.

## 5. Intended asymmetries / exceptions

- **A save keeps an Operator that can no longer run, but only while the Trigger is off.** Refusing the save
  outright would leave no way to stop the Trigger; accepting it on would fail at every scheduled time.

## Appendix

### Changelog
- **2026-11-02** — Written.
