# k5wd8r. Commands are kept out of the folders a person blocked, by a mark on their token — Decision Record

> Date: 2026-12-31
> Decision: on Windows a command an agent runs has a token without the group `LOCAL`, and the folders a person blocked get permissions
>   that let every token in but one so marked. Windows then refuses the command, and all it starts, by whatever path. The
>   person's own programs go on as before. What Windows does not refuse that way is told, and asked about first. A deployment may turn it off.
> Rejected: the containment of ADR c7gngq — it opens only what is named and closes the network, and a general shell needs both; restricting
>   SIDs, also for writing only — https fails with `SEC_E_NO_CREDENTIALS`; a sign-in for the network only — the saved passwords
>   are gone; taking away the right to pass through folders — winget and scheduled tasks fail; a local account of its own — an
>   administrator at setup, and none of the person's programs or settings; judging the script by the paths it names — a program that
>   it starts names none.
> 관계: partially supersedes ADR r6h3zd (§2.3, §3, §5 on blocked folders) and ADR c7gngq (no folder's permission is changed).
> 영향 도메인: pc_use, pc_files

## 1. Context

ADR r6h3zd gave agents the command line and said that it reaches files whatever folders are blocked. The first person to use it had put
what must not be touched into one folder and asked how to close it. To them a blocked folder is closed to everything an agent does.

## 2. Decision

1. **The mark.** `quring-hold shell` starts PowerShell with the person's own token, in which `LOCAL` counts for refusing only. Every
   sign-in at the PC has that group, and nothing else is taken away, so passwords, certificates and the network work.
2. **The folder.** Each entry of a blocked folder's permissions that lets the person in gets a condition: the token has `LOCAL`, or is
   one of the network, a scheduled task or a service. An entry for the owner is added, or the owner could always change the permissions back.
3. **When.** As soon as a folder is blocked while the command line is granted, and before each command: a file moved in brings its old
   permissions with it. What the folder had is remembered, and put back when the person unblocks it.
4. **What stays open is asked about, whatever the person chose**: a blocked place that cannot be closed, before every command; and a command
   whose script shows a way round.
5. **`shellKeepsBlocked`**, on until set. Off, commands reach blocked folders and what was closed is put back.
6. **The person's list only.** The deployment's list may hold name patterns and places of the system, which have no such permission to
   change; it keeps to the file tools.

## 3. Why

- **Permissions are what Windows checks on every open**, by any program and any name of the file. Nothing in the app has to foresee the path.
- **ADR c7gngq §2 kept every permission as it was**, since one outlives the app and may lock the person out. This one leaves the person in. It
  holds for blocked folders alone, and only once commands are used.

## 4. What was tried on a Windows 11 PC, in made-up folders

Refused to a marked command: reading, listing, writing, renaming, deleting; a junction there before or made by it, a hard link, the short
name, `\\?\`, `subst`; robocopy with and without `/B`, xcopy, tar, `curl file://`; icacls and takeown; a child process and one started through
WMI; files made later, and files moved in once they were looked at.

As before: the person's own reading, writing, copying and renaming; git with https, web requests, certificates, winget, ssh, services, the
registry, saved passwords. 5,000 files took 1.8 s to close, 0.5 s to look at again and 0.9 s to put back.

**Not refused**: a scheduled task; a program of the person's that is running and is asked to do it, such as Explorer; this PC's own drives as a
network share (`\\localhost\C$`), where the person is an administrator. **Cannot be closed**: a network drive, a disk without
permissions, a file whose permissions the person may not change, a folder the system or programs live in.

These tries were made with scripts that call the functions of Windows the helper calls, the last one in the helper's own order; the helper
itself has not run on a PC yet. The network is let in by the condition since that last one. **Not tried**: npm, WSL and
Docker, installers, an app that runs as an administrator, a domain account, and entering another running process.

## 5. Consequences

- **`pc_use.md`** — PCU-I12 and PCU-C7 are new; PCU-I6, PCU-I7, PCU-A2 and PCU-A4 follow.
- **`pc_files.md`** — PCF-I2 and PCF-I7 point there.
- **Removing the app leaves the condition** on folders still blocked. The person's programs do not notice; unblocking first puts it back.
- **The questions about ways round read the script only.** A program that takes one by itself is not seen, and is not asked about where the
  person chose not to be asked.
- **The screen, mouse and keyboard are the person's own programs** to Windows, so a blocked folder can still be seen and used there (PCU-A4).
- **A Mac** has no list of blocked places yet.

## Appendix

### Changelog
- **2026-12-31** — Written.
