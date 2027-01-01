# Announcement — Business Intent

> ID prefix: ANN
> Related: `quring_identity.md` (PID-I16 — the Permission that gates writing) · `app_shell.md` (SHL-C3 — the shell's own updating state) · `audit_log.md` · `auth_and_roles.md` (AR-C10 — quvi-data's own Announcement) · `ui_glossary.md`

## 1. Purpose / Why

Operators need to tell everyone using the console something at once — maintenance tonight, an update that just went out — without reaching each person. An Announcement is that message: it stands over the top of every screen while it is up, and the ones an operator marks as updates stay readable afterwards as the update history. Announcements belong to the console as a whole, not to one Universe or one screen, so quring owns them: one list for the deployment, read by everyone signed in, written only by the people the customer trusts with what every screen shows.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| scheduled | Its start is still ahead, by the server's clock. |
| live | Its start has come and its end has not; with no end it stays live until taken down. |
| ended | Its end has passed. |

### Actions

| Action | Meaning |
|---|---|
| show | Draw the live Announcement over the top of the screen. |
| dismiss | A person closes the shown Announcement in their browser; the server does not record it. |
| take down | Pull a live Announcement's end to now. |
| collect | List an Announcement in the update history. |
| drop | Remove an ended Announcement from the stored list for good. |
| refuse | Answer a request without changing anything. |
| record | Write one Audit Log line. |

### Other terms

- **Span**: from an Announcement's start up to, not including, its end; with no end, without limit.
- **Announcement group**: a named group an operator makes. It carries a template that fills the message of an Announcement written in it, and whether its Announcements are collected in the update history.
- **Update history**: the Announcements of collected groups that are live or ended, latest start first.

## 3. Invariants

#### ANN-I1 · At most one Announcement is live at any moment
- **Applies to**: writing an Announcement — creating, changing, taking down
- **Rule**: no two Announcements' spans overlap. A write whose span would overlap another's is refused, names the Announcement it overlaps, and changes nothing. A start left empty or already past is now. An end must be after now and after the start. A live Announcement keeps its start; an ended one cannot be changed; only a live one can be taken down.
- **Why**: one banner is the whole surface, so two live Announcements would hide one of them; a start that already happened cannot be rewritten, and an ended Announcement is a record.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/announcement/Announcements.java`
- **Tests**: none
<!-- /generated -->

#### ANN-I2 · What the update history collects
- **Applies to**: the update history
- **Rule**: it collects the Announcements of groups marked for the update history that are live or ended, latest start first; a scheduled one is not collected yet. An Announcement whose group was removed is no longer collected; removing a group removes none of its Announcements.
- **Why**: the history tells people what already changed, so it never lists what has not happened yet; and an operator removing a group should not erase what people were told.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/announcement/Announcements.java`
- **Tests**: none
<!-- /generated -->

#### ANN-I3 · Ended Announcements outside the update history are kept up to 50
- **Applies to**: every write to the list
- **Rule**: after the write, ended Announcements that are not collected beyond the 50 with the latest end are dropped. Collected ones are never dropped.
- **Why**: without a cap the stored list only grows; the update history is the record people read, so it is not capped.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/announcement/Announcements.java`
- **Tests**: none
<!-- /generated -->

## 4. Contracts

#### ANN-C1 · Everyone signed in reads; only the Permission's holders write
- **Applies to**: quring's Announcement endpoints
- **Evaluation**: first matching row, top to bottom

| # | Condition | Refuse | Record |
|---|---|---|---|
| 1 | the caller is not signed in | yes | no |
| 2 | reading the live Announcement or the update history, by a person whose Group turned announcements off (PID-I43) | yes | no |
| 3 | reading either, by anyone else signed in | no | no |
| 4 | listing Announcements or groups, or writing either, by a person who does not hold `quring.announcement.write` (PID-I16) | yes | yes — the refusal |
| 5 | otherwise | no — a write refused by ANN-I1 or an invalid value changes nothing | yes for each write that changed something: who, which Announcement or group, and what kind of change — never the words |

- **See**: PID-I15 · PID-I16 · PID-I43
- **Why**: the words reach every person's screen, so writing them is opened only to the people the customer trusts with that; the banner and the update history are for everyone.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-agent/src/main/java/com/daquv/quviagent/announcement/AnnouncementController.java` · `quvi-agent/src/main/java/com/daquv/quviagent/announcement/AnnouncementPermissions.java`
- **Tests**: none
<!-- /generated -->

#### ANN-C2 · The banner on every console screen
- **Applies to**: the live Announcement in the console's frame
- **Rule**: the frame shows the live Announcement after it loads, as text only, never as markup. Closing it is remembered in that browser by the Announcement's last change, so a changed Announcement is shown again to whoever closed it. A shown Announcement leaves the screen by itself when its end comes. A warning one is announced to assistive technology at once. While the frame shows its own updating state (SHL-C3), that state stands in the banner's place. A failed read shows nothing.
- **Why**: operator text on every screen must not become stored script; a person who closed it should not see it again until it says something new; and an open screen left all day must not keep a notice that is over.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/announcement/ShellAnnouncement.tsx` · `quvi-web/frontend/src/components/AnnouncementBanner.tsx`
- **Tests**: none
<!-- /generated -->

#### ANN-C3 · The update history is a card in the conversation
- **Applies to**: a person asking for the update history
- **Rule**: the agent puts up a card (QRG-I9) that opens a window listing the update history, each line the start time and the group name above the message. An empty history says there are no updates yet; a failed read says it could not load and why.
- **See**: QRG-I9
- **Why**: people look back on what changed when they choose to, not only while a banner is up.

<!-- generated: spec-links — do not edit -->
- **Code**: `quvi-web/frontend/src/announcement/UpdateHistoryModal.tsx`
- **Tests**: none
<!-- /generated -->

## 5. Out of scope

- **The screen where the Permission's holders write Announcements and groups**: the admin screens'.
- **quvi-data's own Announcement and who writes it there**: `auth_and_roles.md` AR-C10. quring's list starts empty and never reads quvi-data's — nothing carries over between the two.
- **What calls one person back to a conversation**: `conversation_list.md` (CVL-I15).
- **The shell's updating state and the frame the banner stands in**: `app_shell.md`.
- **Who holds a Permission and how it is judged**: `quring_identity.md` (PID-I14 · PID-I15).
