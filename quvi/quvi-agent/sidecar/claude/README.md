# claude sidecar

The process that holds one Claude session for the agent's `claude` adapter. It speaks orchestrator-wire v1 (the examples
in `contracts/fixtures/orchestrator-wire`) as lines on standard input and output.

`refreshTurnCredentials` carries the turn's relay `token` and, when there are any, its `instructions` (quring's rules and
custom context). The instructions are appended to the session's system prompt — not given as the relay server's, which
Claude Code cuts short — so a change reopens the session between turns, as a resume. The session is opened with
`snapshot: false`: a recorded system prompt is sent again on a resume, whatever the new one says.

While background work runs the reopening waits for the first turn after it, because closing the session ends the work. Until then
the session keeps the instructions and the effort it was opened with. Changed instructions are not put with the words: they carry
the speaker's Memory, and words stay in the record that another person's turn goes on with. A
tool newly turned off does not wait: the session is reopened, a `notice` says the work was ended, and Claude is told with the words.

It carries `heldTokens`, the earlier tokens the agent still answers for. While background work runs on one of them the session
stays on it and the new token is not put on, because another relay connection cuts a running sub-agent off its tools for good.
The reply then says `kept`: the turn runs on the earlier token, and the agent takes the new one back. Without `heldTokens` (an
older agent, or one that took over after a deploy) the new token goes on.

It also carries `toolsOff`, the quring tools turned off for that turn; none when absent. `OWN_TOOLS` in `src/options.ts` maps
them to Claude Code's own tools for the same work, which the session is then opened without. A change reopens the session as
well, a tool newly turned off even while background work runs. The `opened` reply says `takesToolsOff`; an agent that turns something off on a sidecar that does not say it logs a warning.

`view` in `toolsOff` means that image attachment is closed to the turn's person. Claude Code has no switch for that, so
`src/images.ts` takes the images and PDF pages out of what `Read` and `Bash` return before the model gets it (a `PostToolUse`
hook), and puts a backslash before an `@` that starts a word, since Claude Code opens a mentioned file by itself. The `opened`
reply says `takesViewOff`; the agent logs a warning on a sidecar that does not.

It carries `model` too when the conversation's choice may have changed since the session opened; empty means Claude Code's
default, and absent leaves the model as it is. A change goes on the live session at the next turn, without a reopening, so
background work goes on.

Words sent into a running turn wait in Claude's queue until its next tool boundary. They become a `userMessage` item when Claude
takes them, not when they are sent, so the item stands where they reached the model. Until then an `untaken` event (and the
`opened` reply) says which words wait, in the order they were sent. Words Claude took as the turn ended open the next turn. Words it can no longer take, because
its process ended, still become an item, with a `notice`.

`withdraw` takes back words that wait, and its reply says whether it did. Claude is asked only after it said the words are in its
queue (`command_lifecycle`): asked earlier it answers that it cancelled nothing and may drop them later all the same. The `opened`
reply says `takesWithdraw`.

An `interrupt` leaves the words that wait in Claude's queue, and they open the next turn, together and in the order sent
(claude-agent-sdk 0.3.354, seen by running it). The SDK's priority `now` is not used: it puts the last words ahead of those already
waiting and gives each a turn of its own, and it too ends the running call instead of moving it. `yield` has the running turn take
the words at once: the shell commands and sub-agents it waits for go to the background and end their calls. Its reply says `yielded`
false when Claude is writing or runs a call that cannot be moved. The `opened` reply says `takesYield`.

`tasks` says what each task left running in the background is and has done, as far as Claude said it, and `stopTask` ends one of
them; the turn and the other tasks go on. Its reply says `stopped` false when no such task runs. An agent recognises a sidecar
without the two by its `unknown_op`.

While a turn runs, an `active` event says at most every 30 seconds that Claude still speaks, for what it sends that is no event
of its own (a draft, thinking, a sub-agent's words). The agent stops a turn that says nothing for too long, and only on a sidecar
whose `opened` reply says `tellsActivity`. A `close` does not wait for the requests before it, so it ends a session whose
`interrupt` is never answered.

The `opened` reply says `takesInstructions`. A sidecar in a container outlives an agent deploy, so an agent gives a
sidecar that does not say it the instructions as the relay server's as well.

An `open` that names an `orchestratorSessionId` Claude Code has no record of is answered with `recordMissing: true`. The next
message then begins a new record under that id, and the agent sends the conversation so far with it. Claude Code writes a record
at the first message, so a session closed before one leaves none.

An `open` with `newRecord: true` and no `orchestratorSessionId` ends the session the sidecar still holds, a running turn included,
drops the events it kept and begins a new record; the reply says `attached: false`. The agent asks for it when the conversation came
back from another orchestrator, since the old record lacks the turns in between. Without it an `open` that names no record attaches
to the session held.

Claude Code wants a few calls approved even with approvals off, such as an `rm` of the working directory or a parent of it.
Nobody can approve one, so it is refused: the model is told Claude Code's reason and that nothing in the call ran, and a
`refused` event (`tool`, and `reason`: `removal`, `other`, or `unknown` when none came) lets the agent log it. The event never
carries the command.

An `open` with `numbered: true` asks for numbered events. Each event then carries a `seq`, and the `opened` reply says the
`life` of this process, whose numbers start at 1. The agent sends `ack` with the last `seq` it has written down; until then the
event is kept (`src/kept.ts`), also while the agent is attached. An agent that takes over opens with that `life` and `afterSeq`
and gets what follows. Over the bound, the pieces (`item.delta`) of an item that stands completed go first; if more had to go, a
`gap` (`from`, `to`) comes before the rest. `active` is neither numbered nor kept. An `open` may name an `ownerEpoch`: a lower
one than before is refused as `stale_owner`, and so is every request of a connection that was replaced, `close` included.

Two processes, so the session outlives the agent:

- `dist/daemon.js` holds the session and listens on a Unix socket (a file; no network port). It lives on when the agent goes away.
- `dist/attach.js` is what the agent starts: it carries its standard input and output to the daemon, starting the daemon if none runs.

Claude Code finishes the turn it is in when its input ends, tool calls included, so a CLI whose daemon died would work on beside the
one that resumes the record. `src/left-behind.ts` ends it: a daemon that gets a signal ends its CLI first, and for one that was
killed `attach.js` does, or the next daemon before it listens. The daemon writes the pids and start times beside the socket (`.cli`).
While background work runs, its pid also stands in `.work` there: the agent does not replace a container that has one.

When the daemon goes away under it, `attach.js` says how on standard error (`[session-channel] …`): the daemon's exit code or signal if
it started that daemon, and the container's out-of-memory kills since it attached. The agent logs only lines that begin this way, so
nothing of the conversation may go in one.

Environment: `QUVI_SIDECAR_SOCKET` (required, the socket's path), `QUVI_SIDECAR_CWD`, `QUVI_SIDECAR_IDLE_MS`, `QUVI_CLAUDE_BIN`;
the lease is `CLAUDE_CONFIG_DIR` or `CLAUDE_CODE_OAUTH_TOKEN`. Nothing else of the starter's environment reaches the Claude CLI.
`QUVI_SIDECAR_QUERY_MODULE` names a module exporting `query` in place of the SDK — a test seam.

    npm ci && npm test        # build, then vitest (the shared examples, the process tests)
    QUVI_REAL_CLAUDE_CONFIG_DIR=<logged-in dir> npx vitest run test/real-claude.test.ts test/tools.test.ts   # against the real CLI; never required
