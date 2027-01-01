# 7tnv2r. What a person puts into the loop is knowledge, not labour — Decision Record

> Date: 2026-11-26
> Decision: Keep ADR 0106's decision (no autonomous loop) and its reason (the judgment material is tacit knowledge
>   outside the workspace), and correct the direction of improvement it drew: what stays with people is the facts only
>   they hold and the judgment on them, not their effort. Whatever the data can settle is the agent's. Improvement means
>   fewer and sharper questions that are cheaper to answer, so that the customer's own staff who know the business
>   answer them, without an engineer the vendor sends on site.
> Rejected: "not reducing their involvement" as the stated direction (`quvibot.md` §1, from ADR 0106 §2 and §3(4)) —
>   read as written, it counts Survey and Prospector, which exist to take work off people, as moves the wrong way;
>   an autonomous loop in its place — ADR 0106 §3(1)–(3) still hold: the material and the judge are outside the
>   workspace.
> 영향 도메인: quvibot
> Relation: corrects the direction in ADR 0106 §2 and §3(4). 0106's decision and §3(1)–(3) stand, so it is not
>   superseded (precedent: 0106 correcting the reason in 0011).

## 1. Context

ADR 0106 put the case against an autonomous loop on where the judgment material is — the organization's tacit
knowledge, outside the workspace — and drew a direction from it: a person's involvement is not a cost to take out of
the loop but its input. `quvibot.md` §1 carried that as "improvement means making what people know cheaper to put in,
not reducing their involvement".

Since then the product has been moving people's work to the agent. Survey (ADR q8sv3r, ADR c6ws2k) measures the
Semantic Layer against the data and asks only what the values cannot settle. Prospector (ADR pve2l8) reads finished
turns unattended and leaves Suggestions. A Conversation Trigger opens a QuviBot turn with no one present. Each was
argued as consistent with 0106 §3, and on the decision each is. But each also reduces how much a person does, and the
stated direction reads that as the wrong way.

The direction also leaves out who the person is. Building a deployment has meant an engineer of ours on site, carrying
the organization's knowledge into the Semantic Layer by hand. The surfaces above let the customer's own staff, who hold
that knowledge, put it in directly.

## 2. Decision

- **0106 stands.** No autonomous loop on the operating axis; a person's answer is the judgment material, and a person
  judges progress.
- **What a person contributes is knowledge and judgment. A person's labour is a cost, and reducing it is
  improvement.** Whatever the data or the workspace can settle — measuring, comparing, drafting, finding what to ask —
  is the agent's.
- **Improvement is measured on the person's side**: fewer questions, each sharper (the evidence beside it, options to
  pick), cheaper to answer.
- **The person the loop is designed for is the customer's own staff who know the business**, not an engineer the vendor
  sends on site. A surface that only someone who knows the product's internals can work falls short of this.

## 3. Why

**(1) 0106's argument is about information, not effort.** §3(1)–(3) show that the agent cannot have the facts and
cannot judge progress without them. They do not show that a person must do more than supply the facts and judge. "Not
reducing their involvement" went one step past the argument that carried it.

**(2) Read as written, the old direction counts Survey and Prospector as regressions.** They ask fewer and better
questions and take measuring and drafting off people. That is what 0106 §3(4) asked for ("a pick with evidence beside
it is cheaper than a conversation", ADR q8sv3r §3). The direction should name this as the goal, rather than leave each
new surface to argue that it is not a violation.

**(3) What 0106 §3(4) guards against still holds.** Auto-approval, bulk approval and "proceed without confirming" remove
the facts and the judge, not the labour. That gives the test for a proposal: does it remove a fact or a judgment only a
person has (it does not pass), or work the agent can do from the workspace (it is the direction)?

**(4) Who answers decides what a deployment costs.** If the person has to be our engineer on site, every deployment
costs our engineers' time and the knowledge enters second-hand. If the customer's staff answer, the knowledge enters from
where it lives, and the number of deployments no longer grows with our headcount.

## 4. Consequences

- **`quvibot.md`** — §1's paragraph on what a person brings states the corrected direction: the reason is cited to ADR
  0106, the direction to this ADR.
- **ADR 0106** — the body is unchanged and its Changelog points here. A proposal for an autonomous loop still answers
  0106 §3 first.

## 5. Intended asymmetries / exceptions

- **Fewer questions is not fewer judgments.** A merge still needs a person, and a Suggestion still needs a press. The
  agent takes the work around a judgment, never the judgment.

## Appendix

### Changelog
- **2026-11-26** — Written.
