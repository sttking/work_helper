# t4w8pc. A person grants each thing of their PC once, in one frame, and deployments close what they do not want — Decision Record

> Date: 2026-12-31
> Decision: whatever an agent uses of a person's PC besides its files — a camera, a microphone, a speaker, the screen, the mouse, the
>   keyboard, the command line — is granted in one frame: one window that asks, one list on the PC, the same two lengths (this
>   conversation, or until withdrawn), one copy on the server, and a switch for each kind that starts on. The camera is the first in it.
> Rejected: opening the camera to the server's own pages — any page of the server could then turn it on, and it would work only while
>   the page is in front; a question for every picture — "a little more to the left" asks each time and the answer becomes a reflex; a
>   grant that covers the whole PC — one press for the camera would open the keyboard; a frame for each kind — each asks and ends in its
>   own way; putting the things into the grants of files — those are about paths, and none of what they check applies.
> 영향 도메인: pc_use, pc_files

## 1. Context

The desktop app let an agent use the files of a person's PC and nothing else of it. People asked to have a conference camera on their
desk looked through, and for the app to be given permissions as computer-use agents are: for whatever they generally can do, with
options to limit it.

## 2. Decision

1. **A grant names one kind of thing**, and which one where a PC has several. Its id tells the kind, so the server's copy, the Audit
   Log and the list of Allowances need no new form.
2. **The app asks in one window** for everything a piece of work needs, and the person picks how long.
3. **A deployment closes a kind with a switch of its own.** Each starts open, apart from the switch of the PC's files.
4. **The app takes the picture itself**, in a page of its own that no server page can reach, and shows a small window while the camera
   is on. The server's pages still get no camera.
5. **A turn is said in degrees from where the camera points**, and the app makes the camera's own numbers of it.

## 3. Why

- **Asked once and taken back in one place** is what people know from their phones and from macOS' privacy settings.
- **Chromium already turns cameras.** Its pan, tilt and zoom work with cameras that take an absolute position, which is how
  most conference cameras are made. No driver or program of our own is needed. A camera that takes only relative moves cannot be turned
  this way; ADR m6r2vn turns those.
- **The page must be visible to turn a camera** — Chromium refuses otherwise — so the window that tells the person is also what
  makes it work.

## 4. Consequences

- **`pc_use.md`** — new: PCU-I1–PCU-I4, PCU-C1–PCU-C3, PCU-A1.
- **`pc_files.md`** — the grants of files keep their own rules; the window that lists them lists the other things too.
- **Both sides have to be new**: a server without this offers no tool, and an app without it is told of as too old.
- **Not measured yet**: a real conference camera on Windows — whether it stays where it was turned once it is off, and how
  long it takes to settle.

## Appendix

### Changelog
- **2026-12-31** — Written.
- **2026-12-31** — Cameras that take only relative moves: ADR m6r2vn.
