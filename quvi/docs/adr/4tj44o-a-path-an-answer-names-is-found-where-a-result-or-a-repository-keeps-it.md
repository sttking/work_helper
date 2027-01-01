# 4tj44o. A path an answer names is found where a result or a repository keeps it — Decision Record

> Date: 2026-12-09
> Affects: `../spec/conversation_files.md` · `server/src/modules/files/ConversationFiles.ts` · `web/src/chat/FilesPanel.tsx`

## 0. Summary / TL;DR

An inline-code path in an answer opens the 파일 tab. It used to be read from the working directory's root only, but an
answer names a file the way a result chip does (`os-rollout-tracker.diff`, held at `outputs/os-rollout-tracker.diff`)
or the way a repository does (`docs/spec/0012-….md`, held at `control-plane/docs/spec/0012-….md`, or just
`deploy-plane.md`). Both said "cannot read" while the same result still downloaded (#2089). The read now tries, in
order, the path as named, `outputs/<path>`, and then the workspace listing — as `<top folder>/<path>`, then as the tail
of a longer path. It opens a file only when exactly one is meant and the listing was complete, and it tells a missing
file, an ambiguous name, a search cut short and a sandbox that did not run apart.

## 1. Context

Two reports of `그 파일을 읽을 수 없어요 — 없거나, 일반 파일이 아니에요.` on a result file and on a spec file of the
`control-plane` repository, while the other files of the same answers opened and downloaded. The files had not gone: a
chip's download resolves its path under `outputs/`, a clone sits in `<working directory>/<repo>`, and the read
resolved only against the working directory's root. Nothing about Markdown or diffs mattered — any file named without
its prefix failed.

Two things in the read step made it worse. Every non-zero exit — a missing file, a link out, a folder, a sandbox that
did not run — was worded as a file problem. And the lookup that fixes the first problem searches a listing that
stops at a cap, which a first version of the fix did not look at: with the cap reached, a name seen once was opened as
the only one and a name not seen was answered "not there" although it existed (cap lowered to 3–4 over two real
matches: 37–40 of 40 reads said "not found", 3 of 40 opened one of the two).

## 2. Decision

1. **Lookup order.** Each step runs only when the one before found no regular file:
   1. the path as named — relative, absolute under the working directory, or with `./`;
   2. `outputs/<path>`, read directly;
   3. the workspace listing, as `<top-level folder>/<path>` (one segment of prefix), then as any path ending in
      `/<path>` — the tail matches whole segments, case-sensitively, a bare file name included.
   The first step with at least one hit decides; a nearer step wins over a longer one.
2. **Direct, so a result never depends on the cap.** Steps 1 and 2 ask for one path each and need no listing, so a
   chip's name opens even where the listing cannot be completed.
3. **Exactly one, or nothing.** One hit opens. Several hit: nothing opens, and the answer lists them in path order, five
   at most and "외 N개" for the rest, so the five shown are the same each time. No hit: the file cannot be read.
4. **A truncated listing settles nothing.** The listing holds at most 50,000 files (`FILES_CAPS.listed`) and walks in no
   fixed order. When it stopped at the cap, a name seen once is not known to be the only one and a name not seen is not
   known to be absent, so nothing opens from it: the answer says the search was cut short, names what it did see, and
   asks for the full path. A full path still opens.
5. **Containment is unchanged.** The listing does not follow links, and every candidate — the named path, `outputs/…`
   and each listed one — is read by the one step that resolves it with `realpath` and requires it to be a regular file
   inside the working directory (conversation_files.md I2). A path above the directory is refused before any lookup.
   A file that resolves outside, a missing one and a folder are answered alike, so the answer does not say that a file
   outside exists.
6. **A step that did not run is the sandbox's, said as it is.** The read step answers `missing` and exits 0 for what is
   no regular file inside the directory; a non-zero exit — the directory not there, no `realpath`, `docker exec`
   failing — is the sandbox's and is worded as such, never as a file problem.
7. **The answer carries the file's own path, relative to the working directory, and the panel shows and drags it.** Neither
   an error, a candidate list nor a file answer carries the host's or the sandbox's absolute path, even when the
   question named it.

## 3. Alternatives

- **Have the agent always write a full path.** The app prompt already tells it not to put a result's path in an answer,
  and an agent cannot know every way a person reads a name.
- **Make the chip a link to the 파일 tab.** Mends the chip only, not a repository path named in prose.
- **Probe candidate paths inside the read step** (the path, `outputs/…`, one folder deep) **and skip the listing.** Tried
  first; it cannot find a bare name in a nested folder (`deploy-plane.md` under `docs/…`), which is how answers name
  most files.
- **Walk the whole directory without a cap.** Time then depends on what a clone holds; the listing's cap is the bound
  the tree and the name search already live with.
- **Open the first hit, or the shortest path, when several match.** A wrong file opened silently is worse than a
  message; the person names one more folder and it opens.
- **Open a lone hit from a truncated listing.** Seen once is not unique once the listing is partial (§1).
- **Resolve only against the repositories the conversation was set up with.** They are not recorded where the read can
  see them, and a path may belong to a clone made later.

## 4. Consequences

- A name that also exists at the root opens the root's file; the `outputs/` copy of it is reached by its full path.
- A name that is true in one folder today and in two later says so then, instead of opening one.
- A file the listing leaves out — a gitignored one, anything under `.git` or `node_modules` — is not found by a
  fallback; it still opens by its full path or by `outputs/<path>` (spec §5, I3).
- A miss costs one listing: 45 ms over 36,000 files on the host (2026-12-09), bounded by the cap. In a workspace past
  the cap a bare name from a repository asks for its path; a chip's name does not.
- Every top-level folder counts as a place for `<folder>/<path>`, not only a git clone, so `attachments/<name>` is
  found by its name as well.
