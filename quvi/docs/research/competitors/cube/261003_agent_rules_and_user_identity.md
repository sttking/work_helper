# Agent rules scoped to users, and the querying user's identity at the source

## Overview
- **Vendor**: Cube Dev
- **Product**: Cube Cloud
- **Subsystem**: agent-identity
- **Doc URL**: https://docs.cube.dev/admin/ai/rules (primary) · https://docs.cube.dev/admin/deployment/oidc (per-user tokens) · https://docs.cube.dev/docs/data-modeling/data-access-policies (member-level grants)
- **Captured at**: 2026-12-30
- **Repo cross-read**: `cube` @ `6e5407865a` (2026-10-02) — `docs-mintlify/` sources of all three pages, plus commit `b42a9c2a2a` (`#11934`) for the access-policy change. Both live pages were fetched the same day and match the source. Re-read 2026-12-14 against `77b03e26e`: `ca2b6d1d8` (`#13722`) rewrites the rules page — how `agent_requested` rules are picked, what happens when rules disagree, which keys fail validation (below); the OIDC page's per-user token section did not move; the data-access-policies page now states what a policy with no `member_level` grants (below). All three live pages were fetched the same day and match the source. Re-read 2026-12-16 against `d55e1eaa7`: the OIDC page's workload-identity subject-format text moved (which `sub` the agent's cloud token carries, for a Bedrock trust policy); its per-user token section, the rules page and the access-policies page did not. The live pages were not re-fetched. Re-read 2026-12-28 against `9fe42daab`: the per-user token page (now its own page, `/admin/deployment/oidc/per-user-tokens`) restates what a pre-aggregation bypasses and adds that Cube's access policies do not cover a direct read of its tables (below); the rules page and the access-policies page did not move. The three live pages were fetched the same day. Re-read 2026-12-29 against `ac9823969`: the rules page restates which groups and attributes a condition checks (below); the per-user token page adds that a `must-revalidate` query also rebuilds a stale pre-aggregation with the user's token; the access-policies page did not move. The live rules and per-user token pages were fetched the same day and match. Re-read 2026-12-30 against `31e87b83b`: `2c830f399` (`#14870`) says that an invalid rule file is skipped instead of stopping the model, as of v1.8.48 (below); the other two pages did not move. The live rules page was fetched the same day and matches.
- **Topics**: agent rules, `always` / `agent_requested`, rule `conditions`, top-five rule retrieval, rule precedence, user attributes, groups, signed embedding, OIDC workload identity, per-user tokens, security context, `driverFactory`, fail-closed driver, pre-aggregations, access policies, `member_level`, `member_masking`

## Summary
Three changes Cube shipped between 2026-09-28 and 2026-10-02, captured together because each one decides how one deployment serves many users. **(1) Agent rules can be limited to some users.** A rule (an instruction given to Cube's analytics agent, kept as Markdown in the data-model repo) gains `conditions` on user attributes or groups. Cube states the boundary itself: *"Conditions decide which instructions the agent gets. They don't restrict data."* **(2) The data source can see the querying user** (preview, Enterprise plan). A per-user OIDC token, minted for the signed-in user, reaches the driver through the security context, so the warehouse authorizes the person rather than a service identity. Two exceptions are documented: queries served from pre-aggregations never reach the source, and embedded users get no token. **(3) An empty member-level grant now fails to compile.** It used to expand silently to every member and could switch off masking in the same policy.

## Snapshot context
Fourth Cube capture. [Data modeling](260814_data_modeling_cubes_views.md), [SQL API](260814_sql_api_query_rules.md) and [MCP server](260814_mcp_server.md) cover what the model is, how a query against it is constrained, and how an outside agent reaches it. This one covers **who the question comes from**: which instructions the agent gets for that person, under whose identity the warehouse runs the statement, and what a policy that configures nothing grants. It was found during the [2026-10-03 `competitor-sync`](../AGENTS.md) inside 51 commits that touched none of the existing three reads, which is why it is a new capture and not a refresh.

## Key Insights

### Rules are versioned instructions, in two activation modes
Rules live in `agents/rules/*.md` (or inline in `agents/config.yml`) next to the cubes and views, *"so you change, review and ship them like the rest of the data model."* **An invalid rule file is skipped, not refused:** *"Cube skips an invalid rule file. The agent still gets your other rules."* The data model still compiles, *"so you don't get an error"*; the only sign is an `Agents config files skipped` entry in the IDE's logs. *"Before Cube v1.8.48, an invalid file stops the data model on that branch from compiling instead."* An error in `agents/config.yml`, or in another YAML file that configures spaces or agents, still stops the model from compiling.

| Type | When the agent gets it |
|---|---|
| `always` | *"With every message."* |
| `agent_requested` | *"When it's among the five rules closest in meaning to the user's message."* |

**Selection is retrieval, not the agent's judgment.** *"Cube compares the user's latest message with each rule's `description` and text, and gives the agent the five closest rules. There's no minimum similarity, so with five or fewer `agent_requested` rules, the agent gets all of them with every message."* Rules the user's `conditions` exclude are dropped before the comparison. Because *"only the latest message is matched,"* a follow-up such as *"and last month?"* may not bring the rule back; the vendor's remedy is to make a rule `always` *"if it must hold for a whole conversation."* [Automation](https://docs.cube.dev/docs/explore-analyze/automations) runs apply only `always` rules.

In a multi-agent setup, rules attach to a **space** (`agents/rules/<space-name>/`, or a `space` key; a file whose `space` names an undeclared space is skipped, where a misnamed folder hands the rule to the default agent). **Rules outrank the agent's other instructions, and nothing ranks rules against each other:** *"Rules take precedence over the agent's other instructions. Cube doesn't rank rules against each other: the agent gets every rule that applies as one list."* *"Two rules that disagree leave the agent to guess"*, and a rule limited by `conditions` *"doesn't replace a general rule. Users who meet the conditions get both."* The vendor's guidance is to edit or merge rules before adding one that contradicts another. The precedence over other context is used deliberately: an `always` rule can tell the agent not to repeat a figure from a memory without querying again.

### ⭐ `conditions` scope an instruction to a user, and Cube refuses to call that a permission
```markdown
---
type: always
conditions:
  - user_attribute: marketplace_id
    values: ["acme", "acme-eu"]
  - group: analysts
---
Campaigns named `us#...` are US campaigns.
```
- All conditions must hold. The vendor's example use is *"one client's naming conventions in a deployment that serves several clients through signed embedding."*
- *"Conditions check the user's attributes and groups in Cube, not the groups that `context_to_groups` returns. A user without the attribute or group doesn't get the rule."* (wording of 2026-12-29). An access policy's `group` match does use what `context_to_groups` returns when it is set, so on such a deployment the same group name can select different people for an instruction and for data.
- For Chat API requests with a Cube token the page allows only `email` in conditions: *"Conditions don't check the groups or attributes in the token."* The address matched is the one stored when the user was created, *"so a later request can carry a different one."*
- **The page names the failure it guards against, and validation catches part of it:** *"When you put a key such as `marketplace_id: acme` outside `conditions`, Cube either ignores the key, so the rule applies to everyone, or treats the rule as invalid."* `group`, `groups`, `user_attribute` and `values` may appear only inside `conditions`, and a rule that has `conditions` may hold no unknown property. In a rule without `conditions`, *"Cube ignores most properties it doesn't know"*, so a stray attribute name there still widens the rule to everyone without an error. A rule caught as invalid reaches nobody.
- *"`values` are strings. Quote numbers and booleans, such as `"00123"` or `"true"`: an unquoted one makes the rule invalid. Values are case-sensitive."*

### ⭐ Per-user tokens: the warehouse authorizes the person
*"Set Token subject to `Signed-in user` to mint a token for each Cube user instead of one per deployment, so the data source sees the querying user rather than a service identity."* The token is not written to a file. It appears in the user's security context as `securityContext.cubeCloud.oidcTokens.<name>` for Playground, the REST and SQL APIs, and Analytics Chat. It *"lives one hour and is re-minted… after half of that."* The subject defaults to `{user_email}`, and custom claims may template user attributes (`scp` = `session:role:{user_attribute:snowflake_role}`), with substituted values limited to `[A-Za-z0-9_.@+-]` *"so an attribute cannot add a second scope."*

The wiring is the customer's code, and the documented example **fails closed**:
- `driverFactory` hands the user's token to the driver. Anyone without a token gets *"a credential Snowflake rejects"* (`"no-per-user-token"`).
- *"Never pass an empty `oauthToken`. The Snowflake driver then reads the deployment's token file, and the query runs as the deployment instead of the user."* A missing value falls back to the broader identity unless the code prevents it.
- *"Don't fall back on a missing `cubeCloud.username`. Requests authenticated with your own JWT or `checkAuth` have no Cube user either, and would run with the deployment's grants."*
- Each user and each re-mint needs its own orchestrator, so *"each re-mint (about every 30 minutes) starts the user on a new orchestrator with an empty cache and new connections."* Per-person identity costs cache and connection reuse.

**Two exceptions, stated by the vendor:**
- *"A pre-aggregation is a copy of your data, so the data source's per-user policies don't apply to what a query reads from it. The query returns the data the pre-aggregation's builder could see, whoever runs it."* The vendor's remedy, access policies, *"apply only in Cube: users who can read the pre-aggregations schema or dataset can also query its tables directly"* (wording of 2026-12-27). A cached layer between the agent and the warehouse puts authorization back in Cube for every query it answers.
- *"Embedded users do not receive per-user tokens, so the example refuses their queries."* The multi-client embedding case that rule `conditions` was written for is the case per-user identity does not cover.

### An empty grant used to mean "everything", and now fails to compile
From `#11934`: *"`memberLevel: {}` silently expands to every measure, dimension and segment of the cube — the opposite of how an empty block reads."* Worse, the same empty block silently disabled masking: with no restrictive `rowLevel`, *"this compiles clean today and returns the raw value for the member it was meant to mask"*:
```js
accessPolicy: [{ group: 'analyst', memberLevel: {}, memberMasking: { includes: ['ssn'] } }]
```
The fix is **a presence rule, not a resolved-grant rule**: an empty `member_level` is rejected, while `includes: "*"` stays valid *"because that is an explicit statement of intent rather than an accident."* An *absent* block still means everything: the policies page says *"a policy with no `member_level` spans **every member**"*, and *"A policy with no `member_level` and no `row_level` filter gives every member this full access,"* which wins over another matching policy's `member_masking`. The reference now warns that *"a member granted by `member_level` is unmasked on every row the policy grants, so a member that must always be masked… has to be left out of `member_level` — use `excludes` for it."*

## Practical Takeaways
- Scoping an *instruction* by user and scoping *data* by user are separate jobs, and a vendor that offers both says which is which in a warning box. An instruction that leaks to the wrong tenant is a correctness and confidentiality problem, but it is not an access-control failure, and treating it as one gives a false guarantee.
- Every one of the three changes is about the same hazard: **a missing or empty value that resolves to the broadest case.** An unrecognised rule key applies to everyone, an empty token runs as the deployment, an empty grant covers every member. Cube addressed the token in documentation, the empty grant in the compiler, and the rule key partly in validation: a misplaced condition key makes the rule invalid, so it is skipped, and most other stray keys in a rule without `conditions` are still ignored. An absent `member_level` still grants every member.
- Passing the user's identity through to the warehouse stops working at any layer that answers without asking the warehouse. A result cache, a pre-aggregation or a materialized summary each puts the authorization decision back in the middle tier.

## Related Posts
- [MCP server (Cube)](260814_mcp_server.md)
- [Spotter AI context (ThoughtSpot)](../thoughtspot/260814_spotter_ai_context.md)
- [GenAI governance and deployment (Denodo)](../denodo/260821_genai_governance_deployment.md)

## Competitive read

Four vendor positions, each with the section that holds the other side; nothing about the other side is stated here.

(1) **⭐ An instruction can be scoped to the asker, and the vendor says the scope is not a permission.** Cube's rule `conditions` select instructions by the user attributes and groups held in Cube, which need not be the groups its access policies match on, under the explicit warning that *"they don't restrict data."* The question this decides: whether registered instructions carry a third axis, *whose question this is* (tenant, group, attribute), and if they do, whether the mechanism is kept visibly separate from the one that decides what data that person may reach. → `docs/spec/agent_custom_context.md`.

(2) **⭐ The warehouse sees the person, and the vendor documents where that stops.** Per-user OIDC tokens let the data source enforce its own per-user policy on the statement, but pre-aggregation hits never reach it, embedded users get no token, and an empty token silently runs as the deployment. *(🔁 Found by `competitor-sync` on 2026-10-08, commit `bbbaea4de`, `#12152`: the same cached layer skipped Cube's own masking too. A masked member read from a rollup came back as the raw stored column, because the pre-aggregation substitution ran before the mask check. Now the mask is applied on top of the stored column, and a mask the rollup cannot render rules that rollup out — *"may fail the query or go to the source, never be skipped."*)* The question: where per-user authorization is decided (in the product, in a customer-side gateway, or at the source under the person's own identity), and which execution paths, such as caches, summaries or embedded callers, skip that decision. → `docs/spec/proxy.md`, `docs/spec/mcp_server_forward.md`.

(3) **Empty must not mean everything.** Cube had shipped `memberLevel: {}` as a full grant that also cancelled masking in the same policy, and fixed it with a compile-time presence rule rather than by reinterpreting the empty block. Leaving the block out still spans every member, and with no `row_level` it gives every member full access over any matching mask. The question: whether any permission or masking setting in the product can resolve to its broadest form when left blank, and whether that is refused when the setting is registered rather than discovered at query time. → `docs/spec/access_shaping.md`.

(4) **Rules are code-reviewed files, retrieved by similarity, with no order among them.** Instructions live in the model repo and ship with it, but a broken rule file is skipped with a log entry while the model compiles and ships without it (since v1.8.48; before that it stopped the compile). An `agent_requested` rule reaches the agent only when it is among the five closest to the latest message, so a follow-up turn can lose it. Rules outrank the agent's other instructions, but *"Cube doesn't rank rules against each other"*: two that disagree *"leave the agent to guess,"* and a user-scoped rule arrives beside the general one rather than replacing it. The question: whether instructions are versioned with the catalog they describe, whether an invalid one is refused or silently left out, whether one reaches a turn by a declared scope or by similarity to the latest message, and what decides between two that conflict, an order in the system or the model's judgment at answer time. → `docs/spec/agent_custom_context.md`, `docs/spec/semantic_layer.md`.
