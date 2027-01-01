# q0o6ui. On MCP a person decides through the client, by a round trip, not a stream — Decision Record

> Date: 2026-11-26
> Decision: what a console card asks a person, the MCP operator surface asks through the calling client with MCP
>   2026-07-28's Multi Round-Trip Requests: the tool call answers `input_required` with one form elicitation and a
>   signed `requestState`, and the retry runs the card's own path as the person who answered. A client that cannot ask
>   is told nothing was written.
> Rejected: raising no card and saying so — every confirmation, Suggestion, Pull Request, Issue and Decision card was a
>   dead end on MCP; elicitation over a server-to-client stream (POST answered as SSE, or the GET stream) — buffering and
>   idle-cutting proxies at on-premises sites break it, and the 2026-07-28 revision removed server-initiated requests;
>   leaving the decision to the Suggestions screen — a second door for one write, and not every card has a queue.
> 영향 도메인: mcp_server_forward · quvibot
> 관계: partially supersedes ADR [fach2e](fach2e-the-operator-surface-offers-every-tool-quvibot-is-given.md) §2 ("a tool
>   whose effect is a card a person presses raises no card and says so").

## 1. Context

#7981 put every QuviBot tool on the MCP operator surface. The tools that wait for a person's press — the BOT-C30
confirmations, judging a Suggestion, Pull Request verdicts, Issue drafts and edits, the Decision Training cards — had no
press there: they stopped at a preview or refused.

## 2. Decision

- A tool result that would raise a card becomes `input_required`: a form elicitation with the card's choices and its text
  field, and a `requestState` signed by quvi carrying the person, the tool, a digest of the arguments and a 30-minute
  expiry.
- The retry carrying an accepted choice runs what the card's button runs, as that person: the confirmation card's
  [Apply], the Suggestion's apply or dismiss, the version screen's review, decline or merge, the Issue screen's create or
  update. Anything else writes nothing.
- A decision that writes a Version takes the session's Branch, forking from main then as a first write does.
- Only a turn opened with no person refuses these tools.

## 3. Why

The person, not the agent, decides these; on a channel without a screen the client is what stands in front of the person,
and elicitation is how a server asks a person through it. Two plain POSTs survive any proxy that passes the rest of the
surface, and any instance can take the retry since the state rides in it. The state passes through the client, so it is
signed and bound to the person and the call, as the revision requires.

## 4. Consequences

- **`mcp_server_forward.md`** — MSF-C8 (new), MSF-C2, MSF-T1.
- **`quvibot.md`** — BOT-C30, BOT-I2, BOT-C42: on MCP the person decides through the client.

## Appendix

### Changelog
- **2026-11-26** — Written.
