# c7gngq. An agent uses the files of a person's PC except what is blocked — Decision Record

> ⚠️ **Partially superseded by ADR [ev2e05](ev2e05-a-person-grants-the-folders-an-agent-uses-on-their-pc-as-the-work-needs-them.md)** (2026-12-28) — §2 (1) and the rejected "folders to allow": nothing on the PC is open until the person grants its place, and a file that looks sensitive is asked before it leaves; with it §3's list of every folder under a drive, which now only finds what to offer. Everything else stands: the three lists of blocked places, the judgement on the opened file, the helper and its hold, the kept versions, the confirmed sending tools and the open sandbox.

> ⚠️ **Partially superseded by ADR [k5wd8r](k5wd8r-commands-are-kept-out-of-the-folders-a-person-blocked-by-a-mark-on-their-token.md)** (2026-12-31) — that no folder's permission is changed: the folders the person blocked get a condition once commands are run on the PC. The file helper is held as before. Everything else stands, the hold of the file helper among it.

> Date: 2026-12-27
> Decision: with the desktop app running, a conversation's agent finds, reads, changes and makes files on its maker's PC. The
>   person names the folders to block, not the ones to allow. A separate file helper does the work; on Windows it runs in the
>   process isolation of MXC (Microsoft Execution Containers) with the blocked places denied, and where a PC has none the app's
>   own judgement stands alone. A change keeps what stood, so it is not asked; up to ten files a turn go to the recycle bin
>   unasked. The sandbox's network stays open in a conversation that has read a PC file.
> Rejected: folders to allow, as Claude Cowork has them — a question before each piece of work, for folders nobody can foresee;
>   a local account of its own with deny permissions on the folders — an administrator at setup, and permissions left on a
>   person's folders after the app is gone; a restricted token — a folder is closed to it only by writing a permission on that
>   folder; a plain AppContainer — it opens a person's folder only by a permission written on that folder; turning the
>   feature off on a PC without the isolation — many PCs still run Windows 10; asking before each save or read — the asks become a reflex; closing the sandbox's
>   public internet once a PC file was read — the sandbox is there to be used freely, so it is a deployment's setting, off at first.
> 영향 도메인: pc_files · app_shell · quring_identity · audit_log

## 1. Context

Work files are on people's PCs, and banks and public offices on closed networks often have no cloud drive. The app already runs
an agent's commands on servers from the PC, judged again there, with the person's approval and a record. The request was to reach
the PC's own files the same way, blocking only the folders a person names, and to have the operating system hold that block,
since people on Windows do not set folder permissions themselves.

## 2. Decision

1. **What is not blocked may be used.** Three lists block: whole areas blocked from the start, the person's, the deployment's.
   Adding needs no confirmation; a person takes a place off their list only in the app's window.
2. **The PC judges the file it opened**, by its real place and the blocked folder's identity, never by the path's text.
3. **A file helper apart from the app touches the files**, with a fixed set of actions. Where Windows has MXC's process
   isolation with denied paths, the helper runs in it. If the PC has it and the helper cannot start in it, the action is refused.
   MXC is built from its source with its telemetry component left out (`MXC_TELEMETRY_COMPONENT_PATH` set to empty), because the
   published package, and a release build from source without that, send diagnostic data that no setting turns off at run time.
   The recycle bin and the kept versions are denied to the helper; the app itself puts files there and takes them back.
4. **What can be taken back is not asked.** A save keeps what stood on the PC; a delete goes to the recycle bin, unasked up to ten
   files a turn. Files that run, places without a recycle bin and larger changes are asked.
5. **A tool that sends something out is confirmed** in a conversation that has read a PC file. A command in the sandbox is not,
   and the sandbox's network does not change; a deployment may close it by a setting that is off at first.

## 3. Why

- **MXC does what the request asks for without its cost.** For one program it takes the paths to open and the paths to deny, changes no
  folder's permission and needs no administrator, so nothing is left behind. OpenAI's Codex selects it on Windows when it is available;
  its older way creates local accounts at an administrator's approval, and its unelevated way cannot deny a read.
- **MXC opens only what it is given, so the app gives it folders at each start.** A drive's root opened for writing does not open the
  folders under it: MXC's documentation says so and its own test holds it. For a root opened for reading, Codex's adapter relies on
  the opposite and MXC's documentation is silent, so nothing here rests on that. A folder that is opened does open what is under it.
  So the app names every folder directly under each drive, less the blocked ones, and the blocked places as denied; Codex's adapter
  does the same for writing. A denied place wins over a wider folder that is opened, but a folder opened inside a denied one stays
  open, so the app never opens one there. The person still allows nothing, and a mistake falls on the closed side: a folder the app
  missed, or one made after the start, cannot be read until the next start.
- **The app's judgement alone is worth having.** Codex runs commands an agent wrote, so without the system's hold little stands;
  the helper runs only our own actions.
- **MXC does not see a file's other names on the disk** (hard links), so the judgement on the opened file stays on every PC.
- **The open sandbox was chosen knowing its cost.** In January 2026 a hidden instruction in a document made Claude Cowork send a
  person's files out from its sandbox, through a host its allowlist trusted, with no approval. The same way stands open here
  wherever a deployment's sandbox reaches the internet. PCF-A3 says so.

## 4. Consequences

- **`pc_files.md`** — new, PCF-I1–PCF-I17, PCF-C1–PCF-C6, PCF-A1–PCF-A4.
- **`app_shell.md`** — SHL-C11: PC files are one of quring's own kinds; SHL-C12: their content goes in parts.
- **`quring_identity.md`** — PID-I40 row 8: who changes the settings.
- **`audit_log.md`** — AU-C11: the path, where a deployment sets it.

- **Not measured yet**: nothing here ran on a Windows PC when it was written. A trial on Windows 11 with made-up files, network drives
  and OneDrive included, comes before the helper is built. A place where the block does not hold brings this decision back.

## Appendix

### Changelog
- **2026-12-27** — Written.
