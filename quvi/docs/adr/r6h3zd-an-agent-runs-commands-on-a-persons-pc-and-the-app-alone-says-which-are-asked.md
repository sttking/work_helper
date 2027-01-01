# r6h3zd. An agent runs commands on a person's PC, and the app alone says which are asked about — Decision Record

> ⚠️ **Partially superseded by ADR [k5wd8r](k5wd8r-commands-are-kept-out-of-the-folders-a-person-blocked-by-a-mark-on-their-token.md)** (2026-12-31) — what §2.3 and §3 say of blocked folders: Windows keeps commands out of those the person blocked. §5 "running held" is taken in this other way. Everything else stands: the one tool, its queue, its grant, how the person picks what is asked, and the app as the only judge.

> Date: 2026-12-31
> Decision: a conversation runs commands and scripts on the PC of the person who made it, with one built-in tool that every
>   orchestrator has. The command line is one more thing of the PC in the frame of ADR t4w8pc: granted once in the app's window, which
>   says that it reaches files whatever folders are opened or blocked. The person picks there whether risky commands are asked about
>   (how it starts), none, or every one. The app alone judges which are risky.
> Rejected: commands held to the folders a person opened — a shell held so is none, and the hold is not there on every PC; no commands
>   at all and only tools for single things — what people expect of an agent on their computer is what a computer can do; a list of
>   forbidden commands — quring bounds by options, and a list that can be walked around promises what it does not keep; the server
>   judging too, as for remote servers — it would need a second copy of rules that read PowerShell with PowerShell itself; a time limit
>   on a command — a conversion or a build takes as long as it takes, and the person has a stop.
> 영향 도메인: pc_use, app_shell, pc_files

## 1. Context

The desktop app let conversations use a PC's files, folder by folder, and its camera. The person who decides what the product is asked
whether that was all the app should be given, and chose: what computer-use agents generally can do, an agent here can do too, and
options set the measure. Of three ways to ask they chose "only risky commands" as the first value.

ADR p3c7vn had rejected "a built-in tool of quring-agent that runs commands on the PC", for two reasons: quring would own command rules
and kinds it had no customer for, and a deployer's tools are separate services. ADR brad93 already took back the first for remote
servers: the rules are quring's. The second does not hold for a person's own PC, which belongs to no deployer's service.

## 2. Decision

1. **One tool, `UsePcShell`**: run a script, look at one that goes on, stop it, bring a file or a whole output into the workspace, end
   the grant. PowerShell on Windows, bash on a Mac. The three orchestrators have the same tool.
2. **It goes through the queue of PC calls**, as files and the camera do. A command that takes longer than its call waits goes on in the
   app; the call's id is its name, and later calls about it go to the PC that runs it.
3. **A grant of its own, apart from files.** The window says in one line that commands reach files whatever folders are opened or blocked.
4. **The person picks how they are asked** in that window: risky ones, none, all. A deployment sets what it starts as, may keep people
   from choosing to be asked less, and has the switch of the frame.
5. **Risky** is what deletes, installs, changes settings, stops things, sends data out, or runs code the app does not read. On a Mac
   it is the ask list of the person's internal servers with what a Mac has besides. On Windows, PowerShell's own parser reads the
   script into parts without running it, and the app judges the parts. What cannot be read whole is asked about.

## 3. Why

- **A shell reaches everything the person can.** Held folder by folder it would seem safe and not be: said in one line where the person
  decides, it is true.
- **Judging in one place.** The server cannot see what a PC has, and two judges of one script can only differ. This is how the places of
  files are judged already (PCF-A1).
- **PowerShell read by PowerShell.** Quotes, aliases, nested blocks and splatting read by an expression of our own would be read wrong.
- **The rules are help for the person, not a wall.** A program that runs may do what its command does not say. Whoever wants a wall
  closes the switch or asks about all.

## 4. Consequences

- **`pc_use.md`** — PCU-I5–PCU-I7, PCU-C4, PCU-C5, PCU-A2.
- **`app_shell.md`** — SHL-C11 names the kinds.
- **ADR p3c7vn** — its rejected "built-in tool that runs commands on the PC" is taken.
- **Both sides have to be new**: an older app is told of as too old, an older server has no tool.
- **Not measured yet**: Windows PowerShell 5.1 and a Mac. The scripts of the tests were read and run by PowerShell 7 on Linux.

## 5. Not taken now

- **Running held, by the containment of ADR c7gngq, as an option.** That hold names each folder a program may open. It fits the
  app's own helper, which opens a few files. A general shell also loads modules, profiles and programs from all over the system, and each
  would have to be named, so most commands would fail in ways that do not say why. It can be added as another way to run without changing what
  is decided here.
- **Commands as an administrator without the system's own question.** Windows and macOS ask the person themselves.

## Appendix

### Changelog
- **2026-12-31** — Written.
