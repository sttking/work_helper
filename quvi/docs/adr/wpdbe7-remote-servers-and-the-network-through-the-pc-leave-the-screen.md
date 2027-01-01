# wpdbe7. Remote servers and the network through the PC leave the screen — Decision Record

> Date: 2026-12-24
> Decision: the chat screen has no control for a conversation's remote servers or for its network through the PC. Remote servers
>   are reached as any MCP Server is: the agent asks with the remote servers MCP Server's write and the maker confirms on its
>   card. The network through the PC is a value the person's default chat gives a session as it hands it work or speaks in it.
> Rejected: keeping both in the model chip's menu — a menu that picks a model is not where a person looks for a server, and the
>   composer pays for it in every conversation; moving them to the chat head — the same controls in another place, still on the
>   screen; a tool and a confirmation card of its own for the network — the desktop app already asks its person before each
>   address is opened, so the card would ask twice.
> 관계: partially supersedes [fzkken](fzkken-remote-directories-are-attached-through-a-remote-machine-mcp-server-that-asks-the-maker-with-a-form.md)
>   §2 (6), [6am553](6am553-the-card-that-asks-for-a-remote-server-opens-the-apps-picker.md) where the window stays beside the
>   card, and [o4wn7s](o4wn7s-remote-directories-log-in-as-the-person-and-the-network-through-the-pc-is-one-switch-of-the-conversation.md)
>   §2 (6) — the switch's place, and the header that shows the app's link.
> 영향 도메인: console_chat · remote_dirs · app_shell · sub_session · ui_ux

## 1. Context

In q-play both stood in the conversation's setup sheet and its presets (ADR o4wn7s §2 (6)). quring removed the sheet and the
presets (#11018), and the two were left without a place, so they went into the menu under the model chip, the one menu the
composer still had. The menu that says which model answers then also held a group of servers, a window behind it, a switch, and
the state of the desktop app's link. Nobody decided that a server belongs beside a model; it was where there was room.

Since then two things have taken over what the menu did. The remote servers MCP Server lets the agent ask for a server on a
card, and the card opens the desktop app's picker (ADR fzkken, ADR 6am553). And a person's default chat hands work to sessions
of its own (SBS-I2), so the one that knows what the work needs is no longer the person at a menu.

The direction, from the product's side: the screen holds as little as it can; a remote server is an MCP Server's matter; and
the network through the PC is a setting the default chat gives a sub-session.

## 2. Decision

1. **No control on the screen.** The 원격 서버 group and its window, the PC 경유 네트워크 switch and the display of the app's link
   are removed from the chat screen. The model chip's menu holds what picks how the agent answers.
2. **Remote servers through their MCP Server only.** Attaching and taking off are its write, confirmed by the maker on the card,
   or the app's picker that card opens. The routes the picker and the card read and write stay, with the names an installed app
   reads; the route that took one off, which only the window called, is gone.
3. **The network is a value of handing work over.** Open and say in the default chat's session tool may turn a session's network
   through the PC on or off (SBS-I11). It uses the switch the conversation already keeps, set before the words go. Only sessions
   the default chat may speak in can be set, so never one shared with others (SBS-I3).
4. **No card for it.** The app asks its person once for each host and port in a conversation before it connects (RD-I17), and
   that answer is the consent.
5. **Words instead of a state on the screen.** When the app is not linked or the switch is off, the refusal the agent gets says
   so and says what to do, and the agent tells the person.

## 3. Why

Every control on the composer is read by everyone in every conversation, and these two matter to a few people in a few of them.
What a person wants is the work done on that server or behind that VPN; asking for the work already says it. The window was kept
earlier so the maker could attach without spending a turn and could browse (ADR fzkken); browsing moved to the card, and a turn
is what the person was about to spend on that server anyway.

The cost is accepted: a person who turned their default chat off has no way to turn the network on, and a deployment that does
not register the remote servers MCP Server has no way to attach a server.

## 4. Consequences

- **`console_chat.md`** — CCH-I53 says the screen has no control for either. CCH-C5, routes of the setup sheet, is gone.
- **`remote_dirs.md`** — RD-I8, RD-I13, RD-C1, RD-C2 and RD-C9 no longer name the window; 자주 쓴 곳 is defined in RD-C9.
- **`app_shell.md`** — SHL-C10: the maker's default chat turns the switch on or off. SHL-C14 no longer speaks of presets.
- **`sub_session.md`** — SBS-I11, new.
- **`ui_ux.md`** — UX-I1's exception for a remote server names the card and the picker.

## 5. Intended asymmetries / exceptions

- A session whose switch was on before this decision keeps it on. It is turned off by the default chat, or by the app's
  [지금 모두 중지].
- The switch still says "the conversation's" in the code and the store: what changed is who sets it, not what it belongs to.

## Appendix

### Changelog
- **2026-12-24** — Written.
