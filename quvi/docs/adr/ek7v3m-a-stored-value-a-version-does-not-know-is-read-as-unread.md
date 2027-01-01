# ek7v3m — A stored value a version does not know is read as UNREAD, and a new value says what that does

> Status: accepted (2026-12-27)
> Affects: `data_layer` (DL-I23) · `quring_identity` (PID-I31)

## Context

Two versions of quring's agent run on one database while a deploy drains, for as long as the old one has turns. The schema
was kept compatible in both directions (DL-I22); the values in it were not. On 2026-12-27 the new version stored a Group
restriction of a kind added in that same deploy, and every read of restrictions on the old one failed: turns still running
there could no longer use the tools that read them. DL-I23 already said to store such a value one deploy later, but the check
only warned, and the change was merged past the warning.

JPA reads an enum column with `Enum.valueOf`, so one unknown name fails the whole query, not the row.

## Decision

| # | Decision | Basis |
|---|---|---|
| 1 | Every enum stored in a column has a constant `UNREAD`. A name this version does not know is read as it. A stored enum without one stops the start | An unknown value becomes one row's matter, and the compiler points at every exhaustive `switch` that must say what it means |
| 2 | What `UNREAD` does is decided where the value is used, and never opens anything: a restriction closes the tool and the server it names for everyone; a role, a membership, an attribute give nothing; a trigger does not fire; an item is not listed | A version that does not know a rule must not act as if there were none |
| 3 | `UNREAD` is never written, and a write that replaces a whole set is refused while the set holds one | Rewriting the set would delete what the newer version stored, and with a restriction that opens what it closed |
| 4 | A new stored value is merged only with a written ground why the version before may read it as `UNREAD`, or marked `@ReadFirst`: read in this deploy, refused by the server when stored, and stored from the next | A person must decide it, and only the person adding the value knows |
| 5 | The check blocks the merge | The warning was there and did not stop this one |
| 6 | A column of text that holds a code lists its values and what an unknown one means (`@StoredCodes`); an enum kept as text or in JSON is marked `@StoredEnum`. A column named like a code without the list fails the check, and a test that stores an unlisted value fails | Half of the coded columns are text, and an unknown visibility was read as "everyone may see it" |
| 7 | A comparison with a stored code names the values that open, never the one that closes | `<> 'requester'` lets every later value through |
| 8 | JSON that is stored, or sent from one instance to the other, is read without the fields a newer version added | One added field made the saved tuning unread and the relay between instances refuse the call |

## Alternatives

- **Always one deploy to read and one to store.** Safe without a tolerant reader, but doubles every such change, and does not cover a
  rollback past the reading version. Kept for the values `UNREAD` cannot stand for (4).
- **The new version refuses to store a new value while an older instance lives.** Needs no rule for the author, but a drain has no time
  limit, so a feature would be refused for hours, and a value written by background work would fail there with no one to tell.
- **Skip the row.** A skipped restriction is no restriction.

## What others do

- Protocol Buffers: an open enum keeps a value it does not know, and the first value is to be an "unspecified" one
  (<https://protobuf.dev/programming-guides/enum>, <https://protobuf.dev/best-practices/dos-donts/>).
- Kubernetes: adding an enum value is not a compatible change for a client that assumes it knows them all
  (<https://git.k8s.io/community/contributors/devel/sig-architecture/api_changes.md>), and a storage version advances only after a
  release that reads both (<https://kubernetes.io/docs/reference/deprecation-policy/>).
- GitLab: expand, migrate and contract go in separate releases, because versions run side by side
  (<https://docs.gitlab.com/development/multi_version_compatibility>).

## Consequences

- A version deployed before this decision still fails on an unknown value: the protection starts with the second deploy from here.
- A restriction whose value names neither a tool nor a server, or one that lists what is allowed, is not kept by closing the name.
  Such a kind is added with `@ReadFirst`.
- The kind of a PC call stays open: a registered MCP Server names its own kinds, so an unknown kind cannot be told from one of
  those. A new kind of quring's own is read one deploy before it is made.
- The agents of a custom context that this version does not know are left out, as quvi-data does; that rule is quvi-data's.
