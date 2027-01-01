# rwa2s8. 컨텍스트 관리 is at `/context` and draws the new conversation's default as console rows — Decision Record

> Partly superseded 2026-10-02 by [k3p8vw](k3p8vw-a-new-conversation-starts-from-a-named-preset.md): §2 (1) — the switch rows are a preset's, inside its sheet, and save it through `/webchat/setup-preset`; the page lists the presets. The rest stands.
> Date: 2026-10-02
> Affects: `../spec/console_chat.md`(I45) · `web/src/context/Context.tsx`·`Context.css` · `web/src/islands/context.tsx` · `web/src/chat/chat.css`·`setup.tsx` · `web/src/chat/composer.tsx` · `web/src/home/More.tsx` · `web/vite.config.ts` · `server/src/controllers/context.controller.ts`·`old-docs.controller.ts` · `server/src/console/island-pages.ts` · `server/src/java-routes.spec.ts`

## 0. Summary / TL;DR

[pvj837](pvj837-context-management-edits-the-new-conversations-default.md) put the [새 대화] pickers on 컨텍스트 관리 and
moved their styles to `setup.css`, imported from `setup.tsx`. In production that file was never loaded: the [새 대화]
panel and the new section both lost their styles. The page now draws the default as **console rows**, one switch per
MCP, skill, memory and auto memory, and each switch **saves at once**. The pickers' styles are back inside the chat's
own stylesheet. The screen moves from `/docs` to **`/context`**, and an old `/docs` address redirects there.

## 1. Context

- **The stylesheet no page linked.** Two islands (webchat, docs) imported `setup.tsx`, so the build put it in a shared
  chunk, and the CSS it imported became that chunk's `assets/setup.css`. A console page links only
  `/app/assets/<island>.css` (`server/src/console/frame.ts`). Shipped in #996, seen on production 2026-10-02.
- **Two visual languages on one console screen.** The chat panel's bordered boxes, and its colour and radius literals
  (as fallbacks), sat inside a screen built from `.section`·`.card`·`.item`. That breaks `../spec/ui_ux.md` I4 (only
  the shared frame pieces and tokens) and I8 (no colour literal, radii through tokens).
- **`/docs` is a leftover.** It is the address of the earlier 설명서 screen. #961 renamed the label and deliberately left
  routes alone. The screen's subject is context now, and the address shows it.

## 2. Decision

1. **Console rows.** Each of MCP, skills, the memory a new conversation carries, and auto memory is a `.section` with a
   `.card` of `.item.still` rows, with a `.switch` on the right. That is the console's on/off row (the 알림 screen's
   "스위치를 누르면 바로 저장"). A switch saves the whole default at once through `/webchat/setup-default`. A refusal (a
   quvi link with no account id) is a toast, and the switch is redrawn from the server's answer.
2. **A quvi link's account and a quvi of one's own** open a sheet with `.field` inputs. They use the chat's endpoints
   (`/webchat/quvi-account`, `/webchat/quvi-link`, `/webchat/quvi-link-delete`).
3. **Repositories are not drawn here.** They are picked where a conversation starts, and a save keeps the ones the
   default already has.
4. **`/context`.** The screen, its island (`context`) and its writes (`/context/choose`·`save`·`revert`, `GET
   /context/data`·`history`) move. `GET /docs` and anything under it redirects to `/context` (302), the same as old
   `/history` addresses. The Java-era `POST /docs/*` writes are declared as no longer addresses here
   (`java-routes.spec.ts`).
5. **A stylesheet shared by islands is shared by CSS `@import`** (as `bell.css` → `notifications.css`), which inlines it
   into each page's own file, **never by a JS import from a shared module**. The setup pickers are used by one island
   again, so their rules return to `chat.css`.

## 3. Alternatives

- **Keep `SetupPanel` and `@import` its styles into both pages.** That would fix the missing styles but keep the chat's
  boxes and literals on a console screen (I4·I8).
- **Link every CSS a page's entry needs from the build manifest (`frame.ts`).** That is the general fix, and it would
  also load `lib/island.css`, which has the same problem today. It changes the frame for every screen, so it belongs in
  its own change.
- **An explicit [저장] under the sections.** The console saves its on/off rows at once, and one button below four
  sections reads as belonging to the last one.

## 4. Consequences

- **A bookmark or link to `/docs` still works.** A `/docs` page left open from before the move fails its next write.
  Reloading lands on `/context`.
- **Each switch is one request.** Flipping several in a row saves each time, and the switches are disabled while one
  saves.
- **`lib/island.css` (the loading and failed-load lines) is still not loaded on any page** for the reason in §1. That is
  recorded here and not fixed.
