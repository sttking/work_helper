# c8j8ua. docmill is an MCP server a conversation picks; its own claude harness goes, and a report's writing is the conversation's — Decision Record

> Date: 2026-10-06
> Affects: `../spec/docmill_integration.md` · `../spec/console_chat.md` · `../spec/app_prompt.md` · `../spec/claude_agent_harness.md` · `../spec/chat_delivery.md` · `../spec/async_jobs.md` · `../spec/deploy_runtime.md` · `../spec/ui_ux.md` · `../spec/code_exploration.md` · `../cp_share/deployment.md` · `server/src/modules/docmill/` · `server/src/controllers/docmill-mcp.controller.ts` · `server/src/modules/orchestrator/OrchestratorTurnService.ts` · `server/src/modules/webchat/{chat-setup,ChatSetupService}.ts` · `server/drizzle/0052_docmill_skills.sql` · `docmill/lib/{mcp_call.py,mcp_call.sh,handoff.sh}` · `docmill/{1_qvc,2_geumgo,3_domain1,4_solution}/generate.sh`
> Partly supersedes [9qk2vh](9qk2vh-the-entry-scripts-leave-policy-is-the-apps-code-and-every-prompt-is-an-app-prompt.md) (docmill's prompts as app prompts, the report agent). Issue #962.

## 0. Summary / TL;DR

`/docmill` ran a claude harness of its own beside the conversation: a one-shot `-p` with docmill's MCP, a stateless
composition chat that replayed its history every turn, and a report agent (`bin/docmill-agent`) in the middle of
`generate.sh`. A second conversation system with no transcript, no compaction, no memory and no skills.

Now:

- **docmill is an MCP server a conversation picks** (`docmill` in the setup's MCP). The app answers it itself at
  `/mcp-relay/docmill`, as it does the YouTube and filebox servers.
- **docmill's own tools run on docmill's box, one process per call** (`lib/mcp_call.sh` → `lib/mcp_call.py`, the
  server's own definitions). The conversation's files cross: every path argument is taken out of the sandbox into a
  directory of that call, and what the tool wrote is laid back at the same path. A path outside the working directory
  is refused.
- **The reports are the app's jobs, started from the conversation** (`report_start`, `capture`): a named target puts an
  account card in the conversation; the account goes into the report process's environment and nowhere else. One run
  per report number, for everyone; no new report while the slot is retiring. Progress is the anchor line in the
  conversation, the documents come back as result-file chips and are archived.
- **A report that writes its body hands the writing to the conversation that started it.** The script stops there
  (`ENGINE=handoff`, `lib/handoff.sh`), the app carries the materials into the sandbox and puts the task in as the
  conversation's next message, the conversation writes it with the report's skill and calls `report_continue`; the
  script takes the files back and goes on with its own checks and typesetting.
- **The procedures are skills** — `docmill-compose`, `docmill-form` and `docmill-report-{qvc,geumgo,domain1,solution}`,
  shared skills seeded at revision 1, kept by admins as the app prompts were. A report that writes its body starts only
  in a conversation that picked its skill.
- **Gone:** the `/docmill` command and its cards, the composition session, the one-shot path, the report agent, the
  download tokens and `/docmill-dl`, and `/docmill update`.

## 1. Context

- #962 (2026-10-01): the harness was built before conversations were live SDK sessions (ADR qp0154). Nothing in the
  orchestrator or the sandbox referred to docmill, and a person working with docmill had none of what the conversation
  gives.
- docmill's MCP server is stdio-only and holds report jobs in its process's memory. Its tools
  take absolute paths on the box docmill runs on (`docmill_integration.md` I32); the conversation's files are in its
  sandbox's volume, which neither the app nor that box can see (ADR qp0048).
- Reports 1–4 call a model mid-script and validate what it wrote afterwards (`<img>` count, the quality hash); their
  pre-steps need the box's tunnel, the quvi checkout and the account, which the conversation cannot have.
- The runner starts only a fixed list of commands, and argv elements do not travel by mount name — the working
  directory and the environment do. Measured while building this: `python` is refused, `tar -C <path>` on
  the server's path names nothing on a runner box with another root.
- The decisions in the conversation of 2026-10-06: the server runs where docmill runs now (the app
  serves it, not the sandbox image — #789's option was declined); the files come back as the conversation's result-file
  chips; the account through a card the app puts up; the duplicate-run lock and the drain refusal stay; `/docmill
  update` goes; everyone may pick it (the allow list stays empty, as it was); and the report agent goes too — "같은 PR에
  ㄱㄱ", with the reports' writing done by the conversation through skills.

## 2. Decision

| Decision | Value | Evidence | Basis |
|---|---|---|---|
| (1) Where the server runs | The app answers `/mcp-relay/docmill` with a turn token pinned to docmill; a tool call runs `lib/mcp_call.sh call <tool>` in the execution tree on docmill's box | decided 2026-10-06 | The renderers, the venv, chromium and the tunnel are already there; the sandbox holds nothing of docmill |
| (2) Who may pick it | Anyone, as `/docmill` was (the allow list is empty); listed while docmill is on | decided 2026-10-06 | Its reach (wiki, git, capture) stays inside its tools; accounts come through cards |
| (3) Files | Path arguments in the working directory are carried in; files the tool wrote after the call started are laid back at the same path; any other absolute path argument is refused; links from the sandbox are dropped | security | A path of docmill's box names its credential file or another conversation's files |
| (4) What a person gets | Documents written under `outputs/` are chips; a report's documents (and up to six of its captures) are laid under `outputs/docmill/<job>/` and hung on its completion line; documents are archived as before | decided 2026-10-06 | The download link's reason went with Google Chat (ADR 1waich) |
| (5) Accounts | A card the app puts in the conversation; the dialog's values go into the report process's environment only | decided 2026-10-06, I3–I5 | The model never sees them |
| (6) Locks | Per report number for everyone; no new report or capture on a retiring slot; a running job's directory is not swept | decided 2026-10-06, I6–I7 | The script's cleanup trap; a 30-minute job dies with its slot |
| (7) Reports' writing | `ENGINE=handoff`: the script writes `task.json` and waits for `done`/`abort`; the app hands the task to the conversation, which writes with the report's skill and calls `report_continue`; a capture mid-writing is `report_capture`, with the report's account | decided 2026-10-06 | The script keeps its own validation and typesetting; the conversation needs no shell on docmill's box |
| (8) The wait | Inside the report's limit (30 minutes from its start), no new number | reused | — |
| (9) Procedures | Shared skills seeded by migration; a report that writes its body is refused unless its skill is picked | decided 2026-10-06 | Admins edit them as they did the app prompts; the handoff message invokes the skill by name |
| (10) `/docmill update` | Removed; the deploy is the execution tree's only supplier | decided 2026-10-06 | It already refused in prod (#962 comment); nothing else needs the source checkout |
| (11) `/docmill` | Not a command any more — typed, it is plain text for the conversation, as other retired commands | A retired command gets no notice | — |
| (12) Job directories | Swept hourly after 12 hours, as before | reused | `report.log` stays for an investigation |

## 3. Alternatives

- **Bake docmill into the sandbox image (#789).** The files and the outputs would be the sandbox's own. Declined:
  the image grows by the renderers and chromium, and the account would have to enter the container.
- **Keep the stdio server per conversation, long-lived.** Its report jobs would live with it, but a process per
  conversation on docmill's box has to be kept, found again after a deploy and killed; the app already owns the report
  jobs. One process per call needs nothing kept.
- **Keep the report agent, move only the one-shot and the composition.** Offered; moving the reports'
  writing too was chosen, in this change.
- **Split each report script into a "prepare" and a "finish" run.** The script's state between the two (computed
  paths, the quality hash, the quvi checkout) would have to be saved and reloaded; a script that waits keeps all of it.
- **Skills in the repository, placed when docmill is picked.** Rejected: the procedures were app prompts so that admins
  edit them without a deploy; shared skills keep that.

## 4. Consequences

- A conversation's own docmill documents are archived only when a docmill tool writes them under `outputs/`; a document
  the model writes by hand is a chip, not an archive row.
- The composition conversation's start card (audience, capture, format, use of the attachments) is gone — the
  conversation asks. The source-version card is gone — a conversation picks its repositories.
- A report's writing costs the person's conversation a turn, and a conversation busy with something else delays it
  within the report's limit.
- The skills are written from the app prompts' first revisions; an admin's later edit of a `docmill.*` app prompt is not
  carried and has to be redone on the skill. The app prompts' rows stay, unlisted.
- Writing a report is no longer verifiable without the customer's account and the company network: the first runs of
  each report after this change are its test.
- The runner's revision no longer covers a report agent — `bin/docmill-agent.ts` is gone from its inputs.
