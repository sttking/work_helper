# vaaem8. A Data Endpoint runs as whoever calls it, and its owner may share it — Decision Record

⚠️ **Partially superseded by ADR [knwbbb](knwbbb-a-saved-write-is-approved-once-when-made-and-each-call-runs-unasked.md)** (2026-12-17) — §2 point 4, "each call asks the person calling": a call of a shared write runs unasked, as the caller. Still in force: only an operator makes, edits or approves a write, and it is called only while its owner holds that role; the rest of the record.

> Date: 2026-12-11
> Decision: A Data Endpoint is called by its owner and by the people it is shared to, and every call runs as the caller —
>   their Universe gate, Tool Policy, Access Rule and masking — on the owner's sentence and DB Source. The owner shares to
>   named people of the Universe; only an operator shares to the whole Universe, their own endpoints only. Updating,
>   deleting and approving a write stay the owner's, and only a Universe Admin or System Admin makes a write; a shared
>   write is confirmed by whoever calls it. Shared endpoints kept
>   as tools are listed to the people they are shared to.
> Rejected: open to anyone who knows the `endpointId` — every endpoint made under "owner only" would widen at upgrade
>   without its owner choosing it; ask the caller to have `ExecuteSql` open for a SELECT the owner wrote — sharing is the
>   owner's consent to the sentence and the rows are shaped by the caller, as a shared report's viewer is not asked for it
>   either; keep shared tools off the recipient's `tools/list` — an endpoint behind `CallDataEndpoint` carries no sentence
>   saying when to use it, so an agent that did not make it does not reach for it; gate a shared write by who shares it —
>   the question is who stands behind the statement, which is the maker's role, so the gate sits where it is made.
> 영향 도메인: mcp_server_forward (MSF-IR1 · MSF-IR2 · MSF-IR4 · MSF-IR9 · MSF-IR10, MSF-IR11 new) · sql_execution (SX-C9) · report (CR-C41)

> ⚠️ This record partially supersedes ADR [kbamkg](kbamkg-a-write-saved-as-a-data-endpoint-is-approved-when-made-and-confirmed-on-each-call.md): "a write endpoint is called by its owner only, as that person" now reads "a write endpoint is called by whoever it is shared to, each as themselves, and confirmed by them".

## 1. Context

MSF-IR2 let only the owner call a Data Endpoint, because "an endpoint reruns SQL as its owner; anyone else reaching it
would read through the owner's permissions". That reason holds only while the run is the owner's. The run already went
through the caller's identity for shaping and masking — the caller just always was the owner.

Owner only made the endpoint useless as the data path of an app many people use. The cases that hit it (#9987): an app
that collects a figure for one recipient had the recipient register the endpoint under their own account, and changing
the recipient meant making it again; a screen every employee sees could not say whose endpoint it calls, so it read the
DB with a service key outside quvi instead.

Reports and Saved SQL already share this way: the sentence and its execution coordinate are the owner's, the run is the
viewer's (CR-I20, CR-I22). Sharing a report does not help an app outside quvi: saving a report copies each endpoint's SQL
into the report's own Saved SQL (CR-C4), so a shared report's viewer never calls the endpoint, and the endpoint's own
Saved SQL shows in no list.

## 2. Decision

1. **The run is the caller's.** Every call, the owner's included, runs on the owner's sentence and DB Source under the
   caller's Universe gate, Tool Policy for `CallDataEndpoint`, Access Rule and masking. No owner permission enters.
2. **Sharing uses the report widths.** PERSONAL (the default, and what every existing endpoint stays), USERS (named
   accounts of the Universe, set by the owner) and UNIVERSE (set only by an operator, on their own endpoint). Only the
   owner unshares. Set through `UpdateDataEndpoint`; no screen.
3. **Changing stays the owner's.** Update, delete and write approval are the owner's; a person it is shared to who tries
   them is told so. A Canvas draft or report embeds only its author's own endpoints.
4. **A write is made by an operator and confirmed by the caller.** Only a Universe Admin or System Admin makes, edits or
   approves a write endpoint, and it is called only while its owner holds one of those roles. The statement keeps its
   owner's approval; each call asks the person calling and runs as them. Writing to the source DB from an app built on
   QUVI is what the customer asks for; the role is what makes it one the deployment allowed.
5. **Shared tools are listed.** After the person's own tools, in the order shared to them, at most 50; a name the list
   already holds leaves the later tool out rather than renaming anything.
6. **The trace names both.** The REPORT turn and Audit Log line are the caller's and name the owner when they differ. The
   50 cap counts only an owner's own endpoints.

## 3. Why

What a permission protects is the rows, and the rows come from the run. Running as the caller makes a shared endpoint
show each person only what they may already see, so sharing needs no new permission model — the one reports and Saved
SQL use carries over, widths and operator gate included (CR-I26: a list in front of the whole Universe is opened by an
operator, or it fills with personal notes). Unlike Saved SQL, an endpoint goes with its owner's account, so the owner
alone unsharing leaves nothing stranded.

## 4. Consequences

- `CallDataEndpoint`, `ListDataEndpoints` and the data surface's `tools/list` look up endpoints shared to the caller as
  well as the caller's own; lookups for update, delete and embedding stay owner-only.
- Sharing needs a visibility and a USERS list per endpoint, so it adds stored state and a changeset.
- An app every employee uses can call one operator's UNIVERSE endpoint instead of reading the DB outside quvi.
