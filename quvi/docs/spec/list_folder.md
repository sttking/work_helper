# List Folders — Business Intent

> ID prefix: LF
> Related: `notification.md` I11, `mcp_event.md` MEV-C4 (the first two lists with folders,
>   which keep their own doors and locks), `report.md` CR-I23 (report list folders, a separate per-person mechanism),
>   `ui_ux.md` UX-I1 (a write has one outlet).

## 1. Purpose / Why

Operator lists grow per team and purpose — event conditions, Notification recipients, Document
Queries, Code Mappings, people, API Keys, DB Sources, MCP Servers — and a person's Saved SQL grows the same way. Past a
few dozen rows, names alone stop telling which row belongs to which work: test copies mix with live ones, and an owner's
change is invisible in the list. A folder groups rows of one list under a name, one level deep. It is a way to **read**
a list, not a setting of the items in it, so it can be added to any list without touching what that list's items do.

## 2. Vocabulary

### States

| State | Meaning |
|---|---|
| placed | the item is in exactly one folder of its list |
| unplaced | the item is in no folder |

### Actions

| Action | Meaning |
|---|---|
| create | Add a named folder to a list's folders. |
| rename | Change a folder's name. |
| delete | Remove a folder; its items become unplaced. |
| place | Put an item in a folder, or take it out (unplace). |
| wash | When folders are written, drop placements that point at a folder or an item that no longer exists. |
| group | Show a list's items by folder, with the unplaced items apart. |

### Other terms

- **Folders of a list**: the folders and placements one list has for one owner (LF-I2). Lists never share folders.
- **Owner**: whose folders they are — a Universe, the deployment, or one person.

## 3. Invariants

#### LF-I1 · A folder tidies a list and changes nothing of its items
- **Applies to**: every create, rename, delete and place on every list in LF-I2
- **Rule**: none of these actions changes an item — its definition, state, on/off, runs, recipients, approval, sharing,
  owner, permissions or Version stay as they were. None of them is a request: they take effect at once, need no approval,
  and make no revision, Resources Version or Users Version entry. Deleting a folder deletes no item. Placing an item does
  not move it between Universes, share it or show it to anyone who could not see it before.
- **Why**: a list is reorganised often and by whoever is reading it. If tidying could change what runs, who is notified or
  who can see what, the cost of a person's tidying hand would fall on the people and systems the item serves; and if
  tidying were a request, a second operator would be asked to approve a reorganisation.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListFolderService`
- **Tests**: `ListFolderServiceTest`
<!-- /generated -->

#### LF-I2 · Whose folders a list has, and who reads and changes them
- **Applies to**: the lists that have folders
- **Rule**: a list has folders only if it is in this table, and its folders belong to the owner shown. Reading and
  changing them is open to the people shown, and to nobody else.

| # | List | Owner | Reads and changes the folders |
|---|---|---|---|
| 2 | event conditions | the Universe | as MEV-C4 |
| 3 | Notification recipients | the Universe | as `notification.md` I11 |
| 4 | Document Queries | the Universe | read: whoever reads the Universe's Documents; change: whoever may edit the Semantic Layer |
| 5 | Code Mappings | the Universe | read: whoever reads the Code Mapping list (CM-C7); change: Universe Admin, System Admin, Semantic Layer Editor and up |
| 6 | people on the Users screen | the deployment | System Admin and Access Admin only (LF-A2) |
| 7 | API Keys | the deployment | System Admin |
| 8 | DB Sources | the deployment | System Admin |
| 9 | MCP Servers (Webhooks included) | the deployment | whoever reads the MCP Server list |
| 10 | Saved SQL | each person | that person only (LF-A1) |
| 11 | Pipelines | the deployment | System Admin |
| 12 | any other list | — | the list has no folders |

- **See**: LF-I1 · LF-A1 · LF-A2
- **Why**: the folders belong to whoever owns the list. A Universe's list is maintained by its operators together, so
  "the event condition in that folder" must mean the same to all of them; a deployment-wide catalog is one catalog; a person's
  Saved SQL list mixes their own and others' shared items, like the report list (CR-I23). Who may tidy a list is who may
  read or change that list — folders open no list and close none.

<!-- generated: spec-links — do not edit -->
- **Code**: `FolderedList` · `ListFolderScopes#scopeOf`
- **Tests**: `ListFolderScopesTest`
<!-- /generated -->

#### LF-I3 · A placement follows the item across Versions
- **Applies to**: lists whose items exist per Semantic Layer Version (Document Queries, Code Mappings)
- **Rule**: a placement names the item by what stays the same across Versions — the Document Query, the Column Hint — not
  by a Version's row. Folders are outside Versions: placing on a Branch is seen on main and every other Branch, and is
  never part of a Pull Request. An item that exists only on another Version keeps its placement.
- **Why**: an operator switching Branches must see the same folders. A placement keyed by a Version's row would empty the
  folders on every Branch switch and on every merge.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListFolderScopes#scopeOf`
- **Tests**: `ListFolderScopesTest`
<!-- /generated -->

#### LF-I4 · Folders are one level, few, and named once
- **Applies to**: create, rename, place
- **Rule**: a folder holds items, never folders. An item is in at most one folder of its list. A name is 1–40 characters
  after trimming and unique in the list ignoring case. A list has at most 50 folders. Only an item that stands in the
  list can be placed, and only into a folder of that list.
- **Why**: the name is what tells folders apart when a person chooses where an item goes, so two equal names cannot be
  told apart.
  The limits match report list folders.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListFolderService#assign` · `ListFolderService#create` · `ListFolderService#rename`
- **Tests**: `ListFolderServiceTest`
<!-- /generated -->

#### LF-I5 · What deleting takes with it
- **Applies to**: deleting a folder, an item, a Universe, or a person
- **Rule**: deleting one of these affects folders as the table shows, and in no other way.

| # | Deleted | What happens to folders |
|---|---|---|
| 1 | a folder | its items become unplaced |
| 2 | an item | its placement is no longer shown, and is washed at the next write of that list's folders |
| 3 | a Universe | the folders of all its lists are deleted with it |
| 4 | a person | their Saved SQL folders are deleted with them |
| 5 | anything else | nothing |

- **See**: LF-A1 (a person's folders do not wash items out of sight)
- **Why**: a folder is only a grouping, so losing it must not lose items; and folders must not outlive their owner, or a
  reused person id or Universe would inherit someone else's grouping.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListFolderService#delete` · `ListFolderService#purgeForUserDeletion` · `ListFolderService#purgeUniverse` · `UniverseConfigTeardown`
- **Tests**: `ListFolderServiceTest` · `McpEventFolderUnreadableConditionsTest` · `NotificationFolderUnreadableRecipientsTest`
<!-- /generated -->

## 4. Contracts

#### LF-C1 · Storage and concurrent writers
- **Applies to**: storing folders
- **Rule**: each list's folders for one owner are one text_store slot; no table is added. A write reads the latest slot,
  changes it and washes it under one lock, so two operators editing the same folders never overwrite each other. A slot
  that cannot be read shows as no folders, and a write to it is refused rather than overwriting it. Every write answers
  with the whole folders of the list, the same as a read.
- **Why**: folders are revertable in one step (remove the slot kind and the doors). An unreadable slot overwritten with
  an empty one would silently delete every operator's folders.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListFolderService` · `NamedLock`
- **Tests**: `ListFolderServiceTest`
<!-- /generated -->

#### LF-C2 · One door per list
- **Applies to**: the outlets of folder reads and writes
- **Rule**: folders are read and written by the operator tools and on the screen of their list (UX-I20); there is no external API. Lists 4–9 and 11 of LF-I2 share one operator door, `/list-folders/{list}`; Saved SQL folders go through the
  Saved SQL door of the conversation screen; lists 2–3 keep the doors their own specs name. Every door has the same
  shape: read `GET`, create `POST`, rename `POST /{folderId}`, delete `POST /{folderId}/delete`, place `POST /assign`
  (`itemId`, and `folderId` empty to unplace).
- **See**: UX-I1
- **Why**: every console operation is on the operator tools (ADR pcz014), and placing items is work an agent can do in bulk where a
  screen takes one drag per item. Nothing outside the console needs folders.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListFolderPart` · `SavedSqlController` · `quvi-data/src/main/java/com/daquv/quvi/controller/ListFolderController.java`
- **Tests**: `ListFolderPartTest`
<!-- /generated -->

#### LF-C3 · How a list with folders is shown
- **Applies to**: every screen of a list in LF-I2
- **Rule**:
  - with no folder, the list is shown exactly as without this feature;
  - otherwise the person sees the items by folder, each folder with its name and item count, and the unplaced items
    apart;
  - an empty folder stays visible, so an item can be put into it — except while a filter is applied, when a folder with
    no match is not shown;
  - a list cut into pages counts each folder over the whole list, and a folder empty over the whole list stays
    reachable, so there is somewhere to put the first item;
  - a person who may change the folders can place an item into a folder or take it out of one. The move shows at once,
    and a refused write never stays shown as done;
  - a person who may read but not change the folders sees the groups and cannot change them;
  - if folders cannot be read, the list is shown without them and the person is told.
- **Why**: the list must stay usable when folders fail, and a person who never makes a folder must see nothing new.

<!-- generated: spec-links — do not edit -->
- **Code**: none
- **Tests**: none
<!-- /generated -->

## 5. Intended asymmetries

#### LF-A1 · Saved SQL folders are per person, and keep placements out of sight
- **Applies to**: Saved SQL folders
- **Rule**: each person has their own Saved SQL folders; nobody else sees them. A Saved SQL shared to the Universe can go
  in my folder, and that changes nothing for its owner. A write does not wash placements of Saved SQL the person cannot see
  now; the screen just does not show them.
- **Why**: the Saved SQL list is a personal list that mixes the person's own and others' shared items, so a shared
  grouping would let one person reorganise another's view (the same reason as CR-I23). What a person sees depends on their
  current Universe, so washing by what is visible now would erase their grouping in one Universe each time they work in
  another.

<!-- generated: spec-links — do not edit -->
- **Code**: `ListFolderScopes#scopeOf`
- **Tests**: `ListFolderScopesTest` · `ListFolderServiceTest`
<!-- /generated -->

#### LF-A2 · People folders are for deployment-wide viewers only
- **Applies to**: folders on the Users screen's people list
- **Rule**: only System Admin and Access Admin read and change them. A Universe Admin, who sees only the people of their
  Universe, sees that list without folders.
- **Why**: the people list is the deployment's, but a Universe Admin sees a part of it. Showing them the deployment's
  folder names would show how people outside their Universe are grouped. A folder does not change a person's roles,
  Universe or the data they see (LF-I1).

<!-- generated: spec-links — do not edit -->
- **Code**: `ListFolderScopes#scopeOf`
- **Tests**: `ListFolderPartTest` · `ListFolderScopesTest`
<!-- /generated -->

## 6. Out of scope

- Ordering folders by hand, ordering items inside a folder, folders inside folders.
- Turning a whole folder's items on or off, or any act on all items of a folder at once.
- Folders on lists not in LF-I2 and on the report list (CR-I23 owns it).
- Moving a folder between owners, or copying folders between Universes.
- Searching or filtering by folder.
