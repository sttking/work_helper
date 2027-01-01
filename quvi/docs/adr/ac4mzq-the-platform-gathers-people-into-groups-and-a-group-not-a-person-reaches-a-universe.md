# ac4mzq. The platform gathers people into Groups, and a Group, not a person, reaches a Universe — Decision Record

> ⚠️ **Partially superseded by ADR [qrwhjz](qrwhjz-presets-are-removed-from-the-platform.md)** (2026-12-17) — the Groups' restrictions no longer compose between a preset's organization and person layers, as there are no presets; they apply to the turn directly (PID-I31). The rest stands.

> Date: 2026-12-16
> Decision: on quvi-platform one deployment is one company. People are gathered into Groups, many to many — pushed by the customer's IdP through SCIM or sign-in claims, or made on the platform. A Group is linked to Universes, narrows what its members use and shares skills and memories; a person's attributes become Request Attributes in the token; each conversation chooses one of the person's Universes and is fixed to it. Permissions — built-in roles, Custom Roles, Permissions, given to a person directly or through IdP role mappings — stay as they are; a Group does not replace them.
> Rejected: one Universe per person on the platform (ADR 0092's premise carried over) — it makes the Universe an organization, so every team that reads the same data needs its own Universe or loses its own rules; a layer above the company (multi-tenant) — no customer asks for one, and one deployment per customer is already the boundary; Universe as the unit for shared Orchestrator skills and memories (as on the data surface) — it ties a team's shared instructions to the data it happens to read, and a team linked to no Universe could share none; giving every permission through Groups (merging Custom Roles into Groups, or Custom Roles held only through Groups) — the permission structure already works and has a direct grant and IdP role mappings, and folding it into Groups would rebuild it with nothing gained; reading LDAP or Active Directory directly — a directory reaches the platform through SCIM or sign-in claims.
> 영향 도메인: platform_identity, agent_custom_context, preset, ui_glossary

## 1. Context

ADR 0092 made the Universe the one axis on the data surface: a person stands in exactly one Universe, and that Universe decides their data, their Semantic Layer, their shared context and whom they see beside them. Its §3.1 rested on one observation — no person had more than one Universe — and the schema fixed it.

The platform carried that over: an account held one Universe, the token named it, and the organization-owned skills and memories loaded for everyone because the platform had nothing between the deployment and the person.

Two things broke the premise on the platform. The platform is deployed per company, as Slack, Notion and Asana are, so the company is already the outer boundary and the Universe was doing a second job — separating people. And customers think in teams and directories: their IdP already has groups and attributes, and asks to push them (SCIM). A team that reads two databases with two meanings needed two accounts, and a rule such as "the sales team sees its own region, the director sees all" was pushed toward a Universe per team, though it is an Access Rule inside one Universe reading a Request Attribute.

## 2. Decision

- One deployment is one company; there is no layer above it.
- The platform keeps **Groups**, many to many with accounts. An IdP group comes from SCIM or from the ID token's group claim at sign-in and changes only from the IdP; a platform group is made by an Access Admin, may carry a join condition over Request Attributes, and is what a deployment without a directory uses.
- A person's **attributes** come the same two ways and travel in every token as top-level claims, which the data surface already reads as Request Attributes. Access Rules, not Universes, split people inside one meaning of the data.
- A Group carries what used to hang on the Universe for people: **links to Universes**, **restrictions** that only narrow (tools off, models allowed, tools that ask first), and **shared memories and skills**. The LLM provider and agent behaviour stay with the deployment and the person, who chooses within what the deployment and their Groups allow.
- A **conversation chooses one Universe** among the person's and is fixed to it (CV-I14's rule, moved); `quvi_universe_id` in the token is the conversation's Universe, not the account's.
- On the first start over a quvi deployment's people, **each Universe gets one platform group** with the people assigned to it, its Assignment Condition as the join condition, and its Orchestrator memories and skills as the Group's — so behaviour right after the switch is what it was.
- Roles (Universe Admin, Semantic Layer roles), Custom Roles and Permissions stay on the account, as they are, given directly or through IdP role mappings. A Group is the unit of Universe links, restrictions, shared context and attributes, not of permissions.

## 3. Why

ADR 0092 was right for the data surface: there a Universe is where a Semantic Layer and its versions live, and one person per Universe was what the data showed. On the platform the question it answered — "does a person have more than one Universe?" — has a different answer, because the platform sits above several Universes and the customer's directory, not the Universe, is how people are organized. Keeping the Universe as the organization would have forced either a Universe per team (duplicating Semantic Layers that mean the same) or one account per Universe (splitting one person). Moving the people side to Groups leaves the Universe with only its data meaning, which is what the data surface needs from it, and changes nothing there: the token still carries one Universe and Request Attributes.

Restrictions compose across every Group that applies, as preset layers do, so a narrowing cannot be escaped by joining another Group. Shared context follows the Group that reaches a Universe, so the people who shared it on the data surface still share it.

## 4. Consequences

- **`platform_identity.md`** — Groups, join conditions, kept Request Attributes, SCIM and the session's Universe: PID-I27 to PID-I33, PID-C5, PID-A3; PID-C1's `quvi_universe_id` and attribute claims; Signup Codes carry Groups (PID-I8, PID-I24); a Universe Admin reads and acts across the Universes it shares (PID-I20 row 4). "Assigning a Universe" and "SCIM" leave Out of scope; permissions through a Group and LDAP or Active Directory enter it.
- **`agent_custom_context.md`** — a third ownership, group-owned (ACC-I25); the import brings Universe-owned items in as the Group's (ACC-C17 row 5).
- **`preset.md`** — the Groups' restrictions compose between the org and person layers (PST-I1).
- **`ui_glossary.md`** — the `Group` row.

## 5. Intended asymmetries / exceptions

- On the data surface a person still stands in one Universe (ADR 0092, UNI-I1); only the platform lets one person reach several, and each conversation still reads one.
- The SCIM door takes PUT, PATCH and DELETE though every other seam takes only GET and POST (PID-A3).

## Appendix

### Changelog
- **2026-12-16** — Written.
