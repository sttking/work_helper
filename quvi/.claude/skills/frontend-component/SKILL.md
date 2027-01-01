---
name: frontend-component
description: >
  quring-web(React) 화면의 부품 목록과 저작 규칙 — 새 화면·목록·폼·모달·칩·표를 만들거나 화면 CSS 를 쓰기 전에 본다.
  Use when: "새 화면", "화면 만들기", "목록 화면", "admin 화면", "CSS 작성",
  "모달 추가", "뱃지", "칩", "표 추가", "필터 줄", "페이징", "frontend component", "CSS class 이름 변경", "quring-web 화면", "공용 부품"
---

# 화면 부품 — 화면 CSS 를 쓰기 전에 본다

quring-web(`quvi-web/frontend`, React) 화면의 부품 목록과 규칙이다. 부품은 web_quvi 의 것을 **같은 class 이름·모양·변형**으로
옮겨 온 것이라, 화면 하나에 쓰는 말과 모양이 web_quvi 와 같다. 판단은 [taste.md](taste.md) 사례집이 준다 — 사람이 에이전트가 만든
화면을 다시 고친 까닭을 모은 것이고, 사례는 web_quvi 화면에서 왔지만 결은 그대로 걸린다.

## 0. 어디에 있나

- 부품: `quvi-web/frontend/src/components/<부품>.css` + `<Name>.tsx`. `main.tsx` 가 토큰 시트 다음, 화면 CSS 보다 먼저
  `components/index.css` 를 한 번 싣는다 — **화면은 부품 CSS 를 import 하지 않는다.** 새 부품은 `index.css` 에 한 줄 더한다.
- 화면 CSS(`<화면>/<화면>.css`)에는 **그 화면에만 있는 배치**만 남는다. 버튼·입력칸·표·칩·탭·모달·배너를 화면 CSS 로 다시 그리지 않는다.
- 견본: `npm run dev` 뒤 `/parts.html` — 부품마다 모든 변형이 서 있다(`?theme=dark`, `?part=<부품>`, `?lang=en`). 빌드에 들지 않는다.
  부품을 고치면 견본도 고친다. 밝은·어두운 캡처는 `quvi-web/e2e` 의 `npm run parts`(파일 머리에 쓰는 법).
- web_quvi 에서 가져온 자원(아이콘·글꼴·로고·favicon·답 그리기 파일·라이브러리)은 **`src/vendor/` 에 복사해 두었다** — web_quvi 는
  `main` 에서 지워졌다(옛 코드를 보는 커밋은 `AGENTS.md` 의 Architecture). 화면 코드는 `@vendor/…` 로 읽고, 배치는 web_quvi `static/` 의 그것 그대로다
  (`src/vendor/README.md`). 새로 그리거나 새 라이브러리를 들이기 전에 web_quvi 에 있던 것인지 본다.

## 1. 규칙 셋

1. **화면 CSS 를 쓰기 전에 이 목록과 견본을 본다.** 표·모달·뱃지·페이징·빈 상태·필터 줄은 이미 있다.
2. **부품에 없는 변형이 필요하면, 화면에 다시 그리지 말고 부품에 modifier 를 더한다** — CSS 는 `<부품>.css` 에 `.<부품>--<변형>`,
   React 는 prop 하나, 견본에 한 칸. 다시 그리면 다음 화면이 또 다시 그린다.
3. **부품 파일에 화면 이름을 넣지 않는다.** 한 화면에서만 쓰는 이름은 그 화면의 CSS 에 둔다.
4. **화면을 만들거나 고치기 전에 [taste.md](taste.md) 를 읽는다.** 사례와 같은 상황이면 사례처럼 한다.

## 2. 부품 목록

### 판정 vs 분류 — 칩을 고르는 질문

> **색을 바꿨을 때 사용자가 "잘됐다/잘못됐다"로 읽나, "다른 종류다"로 읽나?**

앞쪽이면 `StatusBadge`(판정, `success`·`error`·`warning`·`running`·`neutral`), 뒤쪽이면 `Pill`(분류, 색 여섯 + `neutral`). **계열은 이 둘뿐이다.**
판정 칩의 강조색(`running`)은 지금 돌고 있는 일에만 쓴다. 그 밖에 판정 칩에 파랑·보라가 필요해지면 축이 틀린 것이다. 분류 칩으로 성패를 말하지 않는다.

### 목록 화면의 골격 — 셋이 같이 온다

표가 주인인 화면은 `AdminList`(루트) + `AdminFilters`(조건 줄, 건수가 맨 앞) + `AdminTable` + `AdminPagination` 이다. **하나만 쓰고 나머지를
자기 CSS 로 그리면 간격과 높이가 어긋난다.** 조건 줄·page 바는 고정하고 표만 스크롤한다 — 스크롤은 `admin-table-scroll` 이 갖는다(다른 곳에
`overflow` 를 다시 걸면 sticky 머리가 죽는다). 조건 줄은 안의 컨트롤 높이를 스스로 정한다 — 그 안에서 height 를 다시 쓰지 않는다.
- 행 전체가 링크면 `RowLinkCell`(`<a>` — ctrl·가운데 클릭 새 탭이 산다). `onClick` 으로 옮기지 않는다.
- 수량 칸은 `th`·`td` 에 `admin-table__num`. 화면 CSS 에서 `text-align: right` 를 따로 쓰지 않는다.
- 길이가 정해지지 않은 글(질문·이름·사유·경로)은 `Clip` — 한 줄, 전문은 `title`. 펼쳐도 되는 칩·짧은 값만 `cell-wrap`.
- 목록에서 들어온 항목 하나의 화면에만 `AdminPageHeader`. 레일에서 바로 여는 목록 화면엔 제목 줄이 없다 — 어느 화면인지는 레일과 탭 제목이 말한다.
- 고른 것이 없으면 `AdminBulkbar` 는 없다(비활성 button 은 왜 못 누르는지 말하지 못한다).
- 목록이 거르기 없이 비었으면 「없음」과 만드는 길을 한 카드에서 말하고 조건 줄·표 머리는 걷는다(taste #9863). 거르기가 걸려 0 건이면 `AdminTableEmpty`.

### 단추

- 새 단추를 자기 CSS 로 그리지 않는다. 빨강은 `danger` 하나(지우기·멈추기·거절). 표 행 끝의 손잡이는 `size="xs"`. 주 단추(`primary`)는 화면에 하나.
- **아이콘만 그릴지 글자로 쓸지**: 모양만 봐도 아는 조작(새로고침·다른 작업 ⋯·닫기·다운로드·복사)이 조건 줄·도구 줄·머리줄에 서면 아이콘만 —
  `square` 에 `aria-label`·`data-tooltip` 은 반드시. 창 아래 확정·취소, 제품에만 있는 조작, 목록 「더 보기」는 글자.
- 목록을 더 펼치는 것은 「더 보기」(`part.showMore`, 한 번에 열리는 수를 알면 `part.showMoreCount`) — `Button variant="dark" size="sm"`. 드문 조작을 묶는 메뉴는 이름 없는 `Menu`(⋯ 「다른 작업」).
- 주소로 가는 조작은 `ButtonLink`(`<a>`).

고르는 줄(`Tabs`·`Segmented`·`ChoiceList`·`Checklist`)의 항목은 `evalCaseId` 를 받는다 — 시험이 쓰는 id 를 안쪽 span 에 달지 않는다.

### 목록·표

| 부품 | React | 비고 |
|---|---|---|
| 목록 골격 | `AdminList({panel?})` | 화면 루트. 조건 줄·bulkbar·page 바는 고정, 표만 스크롤. **셋(조건 줄·표·page 바)이 같이 온다** |
| 조건 줄 | `AdminFilters({count?, stacked?})` · `AdminFilterRow({sub?})` · `AdminFilterEnd` · `AdminFilterActions` · `AdminFilterGroup({label})` · `AdminFilterInput({set?})` · `AdminFilterSelect({set?})` · `AdminFilterSearch` | 건수가 맨 앞(`count` null 이면 「—」). 줄이 컨트롤 높이를 스스로 정한다 — 안에서 height 를 다시 쓰지 않는다 |
| 표 | `AdminTable({inertRows?, compact?, edges?, stickyHead?, capped?, empty?})` · `AdminTableEmpty` · `SortHeader({column, sort, onSort, firstDir?})` · `RowLinkCell({href})` · `Clip({text})` | 칸 class(`admin-table__num`·`__pick`·`__actions`·`cell-wrap`·`cell-fill`·`cell-clip`)는 web_quvi 그대로 `th`·`td` 에 단다. 길이가 정해지지 않은 글은 `Clip`(한 줄, 전문은 `title`). 카드·판 안의 표는 `capped`(20rem 안에서 스크롤). 행이 아니라 칸 하나가 답이면 `td.admin-table__cell--marked` |
| 페이지 바 | `AdminPagination({page, pageCount, onPage, steps?, note?})` | page 는 1부터. 한 쪽이면 그리지 않는다. `steps` 면 번호 대신 [이전] n / N [다음](서버가 쪽을 자르는 목록 — web_quvi `paged-list.js` 의 바). `steps` 의 `note` 는 바 왼쪽 한 줄(거른 건수를 조건 줄 대신 표 아래에 둘 때) — 한 쪽이어도 선다 |
| 다 실어 온 목록의 정렬·쪽 | `parseSort` · `formatSort` · `sortRows` · `paginate`(`tableSort.ts`) | web_quvi `table-sort.js`. 주소 값은 `열,방향`, 기본 정렬은 주소에 적지 않는다. 정렬한 뒤 쪽을 자른다 |
| 고른 것 줄 | `AdminBulkbar({count, actions?, bottom?})` | 0 이면 없다 |
| 상세 머리 | `AdminPageHeader({backHref?, left?, right?})` | 목록에서 들어온 항목 하나의 화면 전용. 뒤로는 들어온 목록 주소(조건 포함)로 가는 `<a>` |
| 빈 상태 | `EmptyState` | 표 안은 `AdminTableEmpty`(글은 문장 하나, `Loading`·`LoadFailed` 같은 덩어리도 받는다) |

### 입력·액션

| 부품 | React | 비고 |
|---|---|---|
| button | `Button({variant?: primary·secondary·danger·dark·ghost·icon·dashed, size?: xs·sm·md·lg, square?, full?, busy?})` | 아이콘만이면 `square` + `aria-label` + `data-tooltip`. `busy` 는 막고 글자 자리에 스피너(글자는 그대로). 카드가 쌓인 목록의 끝에서 하나를 더하는 자리는 `dashed` + `full` |
| 주소로 가는 button | `ButtonLink({variant?, size?, …, href})` | `<a>` 라 새 탭이 산다. `<a>` 에 `button` class 를 손으로 달지 않는다 |
| 링크 모양 button | `LinkButton` | |
| 폼 | `FormGroup({label, htmlFor, required?, inline?, hint?, error?, labelExtra?})` · `Checklist` · `TagsInput` | `.form__group` 안의 맨 `input`·`select`·`textarea` 는 부품이 그린다. `labelExtra` 자리에 `InfoTip`. 한 칸의 거절 사유는 `error`(칸 아래 한 줄), 여러 칸에 걸린 거절은 저장 줄의 `Alert` |
| 폼 골격 | `AdminForm` · `AdminFormBar({note?, actions?})` · `AdminFormBody` · `AdminFormPanel({wide?})` · `AdminFormActions` | 표가 아닌 화면의 루트. 패널은 45rem 기둥 |
| 설정 줄 | `SettingsFields({beside?, wideControl?})` · `SettingsFieldsGroup({title})` · `SettingsField({label, htmlFor, desc?, labelExtra?, control, switch?, fill?, short?, off?, stacked?})` · `SettingsFieldSub({onSubmit?})` | `Card` 안에 `[라벨 · 설명 ⋯ 컨트롤]`. 컨트롤 오른쪽 끝선이 한 줄. 줄의 단추가 그 줄 바로 아래에 펼치는 칸(비밀번호 칸 셋)은 `SettingsFieldSub` — 안에 `.settings-field__sub-label` · `.settings-input` · `.settings-field__sub-actions` |
| 설정 조각 | `.settings-title` `.settings-hint` `.settings-input(--multiline)` `.settings-table` | class 로 쓴다 |
| 스위치 | `Toggle({checked, onChange, label?, mini?})` | 켬/끔은 전부 이것 |
| 하나 고르기(짧은 값) | `Segmented({options, value, onChange?, sm?, wrap?, full?, disabled?})` | 아래 목록 전체를 갈아 끼우는 고름은 `full`(놓인 폭을 나눠 쓴다). option 의 `faint` 는 골라도 남는 것이 없는 칸(흐리게, 고를 수는 있다). option 에 `href` 면 링크 — `onChange` 가 있으면 보통 누름은 주소를 읽지 않고 그것을 부른다(새 탭·새 창 누름은 주소로). 저장하는 동안 `disabled` |
| 하나 고르기(카드) | `ChoiceList({options, value, onChange, row?, framed?})` | 내가 가진 것의 목록에서 하나를 고르면 `framed`(한 틀의 줄, 덧말은 오른쪽 끝) |
| 누르면 곧 답인 선택지 | `ChoiceButtons({options, onPress, pressed?, disabled?})` | 뒤에 보내기 button 을 두지 않는다. 되돌리기 어려운 것은 `danger` |
| 탭 | `Tabs({tabs, value, onChange, idPrefix?, sm?, pill?, head?, actions?})` · `tabPanelProps` | 제목 아래에 카드가 쌓이는 화면은 `pill`(밑줄 없는 알약). 다른 물건을 갈아 끼울 때만. 한 목록의 상태는 필터다 |
| 업로드 | `Upload({onFile, accept?, onReject?})` | 끌어 놓기 포함 |
| 아이콘 | `Icon({name, size?: sm·lg, label?})` | 이름은 web_quvi 아이콘 이름(`iconNames()`, 견본 `?part=icon`) |
| 로고 | `Logo` | web_quvi 의 QUVI 글자 로고, 테마에 따라 파랑·흰색 |

### 겹·알림

| 부품 | React | 비고 |
|---|---|---|
| 모달 | `Modal({open, onClose, title, footer?, footerLeft?, message?, messageTone?, closable?, size?, scroll?, tall?, medium?, app?, pinned?, sheet?})` | 포커스 가둠·Esc·처음 포커스·돌아갈 포커스가 안에 있다. 저장 거절·시험 결과는 `message`(바닥 줄, 스크롤에 밀리지 않는다. 통과·주의면 `messageTone`, 안에 `Alert` 를 다시 넣지 않는다). 가져가기 전에 닫히면 안 되는 결과(한 번 보이는 비밀값)는 `closable={false}`. 뒤 화면을 쓰기 전에 골라야 하는 창(조회 목적)은 `pinned` — 머리를 끌어 옮기지 못한다(옮긴 창은 막을 걷어 뒤 화면이 눌린다) 폰에서 하나를 고르는 창은 `sheet`(화면 아래에서 올라와 폭을 다 쓴다) |
| 부를 도구와 인자 | `CallLines({head?, lines})` | quring 이 스스로 묻는 확인의 글. 긴 값과 9번째부터의 인자는 접고 전체 길이를 말한다. 글을 링크로 바꾸지 않는다 |
| 접히는 글 | `Folded({text, chars, rows, draw?})` · `SaidLines({lines, draw?})` | 확인 카드의 긴 값과 서버의 말. 접힌 글은 전체 길이나 남은 줄 수를 말하고 그 자리에서 끝까지 펼쳐진다. 자르지 않는다 |
| 확인 | `await confirmDialog(msg, {title?, confirmLabel?, danger?})` → `boolean` | web_quvi `ConfirmDialog.show` 와 같은 쓰임. `window.confirm` 금지. `danger` 면 처음 포커스가 [취소] |
| 토스트 | `showAlert(msg, type, timeout?, {href?, detail?, action?, icon?, urgent?})` | web_quvi `SemanticUtils.showAlert` 와 같은 쓰임. 새 것이 위, 셋까지, 6초(확인할 메시지가 온 것도 같은 부품 — app_shell 의 토스트 규칙). `href` 면 눌러 그 자리로. 문장 하나면 `msg` 만, 제목과 설명이 갈리면 `detail`(제목은 마침표 없이). 바로 할 일이 하나 있으면 `action`(20초 선다). 바탕은 늘 테마 색이고 빨강·노랑은 아이콘뿐이다. `window.alert` 금지 |
| 메뉴 | `Menu({label?, items, size?, alignStart?, up?})` | label 이 없으면 ⋯ 「다른 작업」. 목록은 화면 맨 위 층에 떠 둘레의 스크롤 상자에 잘리지 않는다 — 누르면 뜨는 목록을 새로 만들 때도 `onTop.ts` 의 `useOnTop` 으로 띄운다 |
| 툴팁 | **부품이 없다** — `data-tooltip="…"`(`data-tooltip-pos`) 속성만 | |
| 설명(i) | `InfoTip({text} \| children)` · `InfoTipHead` | 라벨·제목 바로 뒤. 여러 줄 설명만, 한 줄 이름표는 `data-tooltip` |
| 인라인 경고 | `Alert({tone, compact?, onClose?, summary?, detail?})` | 사유가 붙은 한 줄 결과도 이것. 종류는 옅은 바탕·테두리와 아이콘이 말하고 글은 본문 색이다. 왼쪽 띠를 긋지 않는다 |
| 항목 상세 조각 | `DetailPanel` · `DetailMeta` · `DetailText` · `DetailThread` · `DetailAnswer` | web_quvi `detail-panel.css` 그대로(옆 패널이 아니라 항목 상세의 구역들) |
| 로딩 | `Loading({running?, text?, inline?, center?})` · `LoadingRow({colSpan})` · `LoadFailed({detail})` | 300ms 안에 끝나면 그리지 않는다(CSS). 문구는 「Loading…」·「Running…」 둘 |

### 그 외

| 부품 | React | 비고 |
|---|---|---|
| 카드 | `Card({title?, subtitle?, actions?, footer?, bar?, flush?, soft?})` | 설정 줄을 담을 땐 `flush`. 카드 하나가 물건 하나인 화면은 `soft`(더 둥글다). 손잡이 없는 카드가 손잡이 있는 이웃 카드와 머리줄을 맞출 땐 `bar` |
| 값 목록 | `KvList({items, title?, stacked?})` | 좁은 상자에서 긴 값은 `stacked`(이름이 값 위) |
| 코드 표시 | `CodePreview({block?, fill?, resizable?, diff?})` | 모노스페이스 값 — 열쇠·복구 코드·id. 화면 CSS 에 `font-family: mono` 상자를 다시 그리지 않는다 |
| 분류 칩 · 판정 칩 | `Pill({tone, rounded?, uppercase?})` · `StatusBadge({tone})` | 계열은 이 둘뿐. 눌러서 그 갈래로 거르는 칩은 `ChipButton({pressed})` 로 감싼다 |
| 사람 이름 | `Person({userId, name?})` | 이름, 올리면 계정 ID |
| 아바타 | `.avatar`(`data-tone` 1–6, `data-kind="agent"`, `--sm`, `--md`, `--lg`, 여러 사람의 방은 선 아이콘을 담은 `--room`) · `.avatar-stack` | quring-web 에만 있는 부품 |
| 앱 아이콘 | `AppIcon({icon, name, size?})` · `SkillIcon({size?})` | 앱은 아바타가 아니라 이것으로 그린다. 색은 아이콘이 정한다. 아이콘이 없으면 회색 네모에 이름 첫 글자 |
| 구역 목차 | `SectionIndex({items, active, onSelect, fits})` | 재는 것은 화면(`ResizeObserver`) |
| version 바 | `VersionBar({options, value, onChange, top?, badge?, onCopy?, onRebase?, onMerge?, disabled?})` | prompt·컨텍스트 화면. main 을 고르면 손잡이들이 걷힌다 |

### 코드·데이터·안내

| 부품 | React | 비고 |
|---|---|---|
| 코드 에디터 | `CodeEditor({value, onChange?, language?, readOnly?, wrap?, variant?: field·sql, height?})` | Monaco(`loadMonaco`). 못 띄우면 같은 자리에 맨 textarea 가 서고 토스트 한 번. 코드 칸을 `textarea` 로 다시 그리지 않는다 |
| 복사 줄 | `CodeCopy({lang, children, onCopied?})` · `CodeCopyBar({lang?, text?, label?, onCopied?})` | [언어 · 복사] 줄 + 코드 상자. 바는 제 `<pre>` 바로 앞에 선다 |
| div 목록 | `DataGrid({columns?})` · `DataGridHeader` · `DataGridHeaderCell({center?})` · `DataGridRow({even?, selected?, innerClassName?, detail?})` · `DataGridCell({align?})` · `DataGridEmpty` | `<tr>` 로는 안 되는 목록(행 전체가 앵커, 행 안 아코디언). 열 폭은 화면이 정한다 |
| 결과 미리보기 | `ResultPreview({label?, columns, rows, marks?, empty?})` | 쿼리 결과 표. 일부 열만 비교했으면 `marks` 로 `__col--compared`·`--skipped` |
| 인용 | `Citation({kind?, state?, struck?, tooltip?, href?})` · `announceSave(saved, msg)` | `[[…]]` 인용 칩. 저장 응답의 인용 경고는 `announceSave` 가 토스트로 |
| 첫 순서 카드 | `StartGuide({title, sub?, steps, note?})` | 목록이 거르기 없이 비어 아직 시작하지 않았을 때 표 대신 선다 — 「없음」과 만드는 길을 한 카드에서 |
| 연동 안내 | `IntegrationGuide` · `IntegrationGuideSubtitle` · `IntegrationGuideList` · `IntegrationGuideCode` · `IntegrationGuideValue` · `IntegrationGuideState` | 목차·인쇄가 있는 안내 창. 값은 화면이 넘긴다 |
| 높이 손잡이 | `<ResizeHandle target={ref} />` | 글 칸 바로 뒤에 둔다. 칸에 `resize`·`max-height` 를 다시 걸지 않는다. 끌어 둔 높이는 `onResize` |
| 목록 틀 | `FramedList({title, open, onOpenChange, query, onQuery, nav, tabs, …})` · `FramedNav({groups, active, onPick, …})` · `useFramedListOpen(navOpenKey)` | 왼쪽 위 단추로 접고 펴는 목록(찾기 칸·묶음) + 판. 줄의 판정은 `mark`, 분류는 `tags`. 열쇠는 화면마다 따로 |
| 항목 탭 줄 | `ItemTabs({tabs, active, onOpen, onClose})` · `useItemTabs({storageKey, exists, …})` | 고른 것이 하나씩 서는 탭 줄. 저장 안 된 값을 두고 닫을지는 화면이 `onClose` 에서 묻는다 |
| 목록 폴더 | `ListFolderRows` · `ListFolderHead` · `ListFolderNewButton` · `FolderMoveMenu` · `useFolderCollapse(collapseKey)` | 행을 폴더로 묶고 끌어 넣는 표. 묶는 규칙은 `listFolderCore.ts`(spec `list_folder.md`). 만들기·이름·지우기·옮기기 저장은 화면 |
| 탐색기 | `Explorer` · `ExplorerNav` · `ExplorerSearch` · `ExplorerGroup` · `ExplorerBranch` · `ExplorerItem` · `ExplorerDetail` | 왼쪽 나무 + 오른쪽 상세(Semantic Layer 탐색기의 모양) |

### web_quvi 공용 조각 (`shared-css/` + `shared-js/` 의 짝)

서버 호출·저장·전역은 화면이 갖고, 부품은 그리는 것과 그 자리의 키보드만 갖는다 — 받는 것은 콜백이다.

| 부품 | React | 비고 |
|---|---|---|
| 첨부 칩 | `AttachmentChip({name, size?, kind?, thumbUrl?, large?, onThumbError?, uploading?, onRemove?, href?, onOpen?})` · `AttachmentChipList({sent?})` | 올리기·지우기·크기 제한은 화면. 보낸 그림은 `large`(9rem), 누르면 오른쪽 판에서 열린다(`session/document/FileView`) — 대화·방의 그림 파일은 `session/PictureFile` |
| 놓을 자리 표시 | `.attachment-drop > span > b` | 파일을 끄는 동안 자리 전체를 덮는다. 자리와 크기는 화면이 준다 — 대화 화면은 `session/chat/useFileDrop`. 그 안에서 파일을 직접 받는 자리는 `data-takes-files` 를 단다 |
| 묻는 카드 | `AskQuestion({questions, onAnswer, locked?})` | 하나짜리 고름은 고르자마자 보낸다. `onAnswer` 가 `false` 면 다시 연다 |
| 공지 띠 | `AnnouncementBanner({message, level?, expiresAt?, onDismiss?})` | 지난 공지는 그리지 않는다. `onDismiss` 가 없으면 × 없이 선다 — 스스로 걷히는 상태(업데이트 중) |
| 세션 만료 | `SessionTimeout({state, secondsLeft, idleSeconds, onExtend, onSignOut, onDismiss, onSignInAgain})` | 시계·탭 사이 동기화·요청은 화면. 연장 알림은 `showAlert` |

## 2.4 설명을 i 로 접는 기준

화면에 풀어 쓴 설명(`SettingsField` 의 `desc` · `FormGroup` 의 `hint` · `settings-hint` · 화면 머리 안내 등)은 한 질문으로 가른다:
**"이걸 못 읽고 누르면 사용자가 틀리거나 되돌릴 수 없나?"**

| 이럴 때 | 둔다 | 예 |
|---|---|---|
| 지금 상태·값이 바뀌는 짧은 단서(한 줄, 대략 40자 안), 못 누르는 이유, 로딩·빈 목록·오류 | **눈에 남긴다** | 켜짐 · 마지막 수집 2시간 전 |
| 덮어쓰기·삭제·되돌릴 수 없음·권한·필수 형식 | **눈에 남긴다** — 짧게 줄여 `Alert tone="warning"`(또는 그 자리의 인라인 경고) | 같은 Column Hint 는 덮어씁니다 — 빠진 값이 지워집니다 |
| 배경·이유·사용법·형식·예시·예외·"비워 두면 …" | **i 로 접는다** | 입력 예 `BR.BR_CD, ACCT.L_CD`, "비워 두면 내가 맡습니다" |

- **경고와 설명이 한 문장에 섞였으면 쪼갠다** — 경고 한 줄은 남기고 나머지는 i. 정말 알아야 할 한 문장이 다섯 문장 속에 묻히지 않게.
- **i 본문에 링크·button·입력을 넣지 않는다.** hover 말풍선은 포인터가 건너가기 어렵다. 조작이 필요하면 화면 본문에 둔다.
- **라벨 하나에 i 하나.** 컨트롤 옆·표 셀 안에는 두지 않는다(표 머리 th 의 칸 이름 뒤는 된다). 붙일 제목이 없는 설명 덩어리는 i 로 못 접는다 — 제목을 달거나 눈에 남긴다.
- **화면·패널 머리 안내는 제목이 없으므로 자리가 정해져 있다** — 목록 화면은 `AdminFilters` 의 건수 바로 뒤, 건수가 없는 설정 패널은 탭 이름을 `.settings-title` 로 한 번 더 써서 그 뒤, 모달은 제목 뒤. 한 화면 머리에 i 가 하나 넘게 서지 않게 문장을 이어 붙인다.
- **설명·예시에 고객사명·고객사 사례·고객 계정 id 를 쓰지 않는다(UX-I19).** 같은 화면이 모든 고객사에 나간다 — 겪은 사례를 옮기지 말고 일반 예시(`user1`, `BR.BR_CD`)로 쓴다. 번들에 남는 문자열도 같다.
- 글은 그대로 `src/i18n/<언어>.json` 에 둔다(UX-I18) — i 로 옮겨도 key·문장은 같다. 제품 어휘 표기(UX-I17)도 그대로다.
- 접근성은 `InfoTip` 이 보장한다(`<button>` + `aria-label` + `aria-describedby`, Tab 으로 열리고 Esc 로 닫히며, 터치는 탭으로 고정·해제). 손으로 쓰면 이 보장이 빠진다. 여러 줄 설명은 `InfoTip`, 한 줄 이름표는 `data-tooltip` — 둘을 섞지 않는다.

## 2.5 `hidden` 은 언제나 감춘다

`tokens.css` 가 `[hidden] { display: none !important }` 를 한 번 건다 — `display: flex` 를 가진 부품에 `hidden` 을 걸어도 감춰진다.
부품마다 `.x[hidden] { display: none }` 을 다시 쓰지 않는다.

## 2.6 로딩·진행 표시 — 자리마다 꼴 하나

**`Loading` 부품으로만 그린다.** 화면 CSS 에 `@keyframes spin`·`*-spinner`·`*-loading` 을 새로 두지 않는다.

| 자리 | 꼴 | 부르는 것 |
|---|---|---|
| 목록·표·패널을 처음 채울 때 | 그 자리 안에 작은 스피너 + 「Loading…」. 표는 빈 행 하나 | `<Loading />` · `<LoadingRow colSpan>` |
| 버튼을 눌러 일이 진행 중일 때 | 버튼 disabled + 글자 자리에 스피너(글자는 폭만 차지). **글자는 바꾸지 않는다** | `<Button busy>` |
| 그 일의 결과가 뜰 칸이 있을 때 | 그 칸에 작은 스피너 + 「Running…」 | `<Loading running />` |
| 내용이 있는 채로 다시 불러올 때 | 내용을 지우지 않는다. 표시 없음 | — |
| 불러오기가 실패했을 때 | 표시가 있던 그 자리에 오류 한 줄 | `<LoadFailed detail>` |

- **300ms 안에 끝나면 아무것도 그리지 않는다** — CSS 지연이라 화면이 따로 타이머를 두지 않는다. 버튼 disabled 만 곧바로 걸린다.
- **문구는 둘뿐이다** — 「Loading…」(`part.loading`), 「Running…」(`part.running`). 화면마다 `*.loading` key 를 새로 만들지 않는다.
- **예외: 진행 수·기다리는 사정을 싣는 문구는 남긴다** — `<Loading text="Collecting 3/10…" />`. 줄임표는 `…` 한 글자다. `text` 만 바꾸면 노드가 남아 지연이 다시 걸리지 않는다.
- **글줄 안의 숫자 자리**(건수 칩 등)는 `<Loading inline />` — 스피너만 서고 문구는 화면 낭독기에만 간다.
- **화면 전체를 덮는 표시는 쓰지 않는다.** 퍼센트가 있는 진행 막대, 대화 화면의 답 생성 중 표시는 이 규칙 밖이다.

## 2.7 화면 안을 나누는 법 — 페이지·탭·필터

어느 묶음의 화면에 둘지는 `spec/ui_ux.md` 가 정한다. 그 화면 안에서 한 자리를 페이지로 둘지, 탭으로 둘지,
목록의 필터로 둘지는 여기서 정한다 — 위에서부터 처음 맞는 줄.

| # | 이럴 때 | 둔다 |
|---|---|---|
| 1 | 한 목록을 상태로 나눈 것 | **필터** — 탭이 아니다(조건 줄) |
| 2 | 혼자 서는 일이다 — 다른 화면의 일부로만 뜻이 있는 자리(딸린 자리)가 아니다 | 페이지 |
| 3 | 딸린 자리지만 남에게 주소로 가리켜야 한다(알림·초안이 그 자리를 가리킨다 등) | 페이지 |
| 4 | 그 밖 | 탭 |

- **주소가 없으면 그 자리를 남에게 보낼 수 없고, 혼자 서는 일은 주소 없이 다시 찾아올 수 없다.** 그래서 2·3행이 페이지다.
- **상태로 나눈 목록을 탭으로 그리면 같은 목록이 부분마다 다른 화면에 그려진다.** 상태는 조건 줄의 필터 칸 하나다.

## 3. 토큰 — 색·모서리·글꼴은 `src/styles/tokens.css` 이름으로만

- 색 리터럴(`#hex`·`rgb()`·`hsl()`·`white` 같은 이름)은 토큰 시트 밖 어디에도 쓰지 않는다 — `src/styles/tokens.test.ts` 가
  모든 `.css` 와 `.tsx` 의 `style={{…}}` 를 읽어 실패시킨다. 어두운 테마가 밝은 쪽의 색 토큰을 하나라도 빠뜨려도 실패한다.
- 이름은 대상(`fill`·`text`·`border`·`shadow`·`radius`·`font`·`type`)–역할–변형이다. **새 색 토큰은 밝은·어두운 값을 둘 다** 둔다.
  어두운 값은 밝은 값을 뒤집지 않고 따로 고른다 — 둘 다 web_quvi 의 색에서(아래 값 표).
- 글자 크기는 역할 토큰 `--type-display/title/heading/body/label/caption/micro`(web_quvi 와 같은 값), 줄 높이
  `--type-leading-body`·`--type-leading-ui`, 말풍선 속은 `--type-leading-message`.
- 간격·높이·폭·z-index·전환 시간은 토큰이 아니다 — web_quvi 의 수치를 그대로 쓴다(`--spacing-2` = `0.5rem` …).
- 부품은 테마를 이름으로 부르지 않는다(`[data-theme=dark]` 선택자 금지) — 토큰이 테마마다 바뀐다.

### web_quvi 변수 → quring-web 토큰

| web_quvi | quring-web |
|---|---|
| `--editor-bg` `--bg-primary` `--bg-secondary` `--bg-card` (면) | `--fill-surface` (바탕 `--fill-ground`) |
| `--editor-sidebar-bg` `--editor-gutter-bg` `--editor-bg-subtle` `--bg-tertiary` `--bg-gray` `--color-gray-50/100` | `--fill-surface-alt` |
| `--editor-hover-bg` | `--fill-hover` |
| `--editor-selected-bg` | `--fill-selected` |
| `--daquv-blue-10` `--daquv-blue-light` `--color-blue-500-tint*` | `--fill-brand-weak` |
| `--daquv-blue` (`-hover` `-90`) | `--fill-brand` · `--text-brand` · `--border-brand` |
| `--daquv-blue-deep` (흰 글을 얹는 브랜드 면 — 가입 화면 레일의 짙은 끝) | `--fill-brand-deep` |
| `--daquv-blue-20/30/50` (focus 링, 옅은 테두리) | `--border-brand-weak` |
| 브랜드 면 위의 흰 글 | `--text-on-brand` |
| `--editor-text` `--text-primary` | `--text-primary` |
| `--text-secondary` `--color-gray-600/700` | `--text-secondary` |
| `--editor-text-muted` `--text-tertiary` `--text-muted` `--color-gray-400/500` `--placeholder` | `--text-tertiary` |
| `--editor-border` `--border-color` `--color-gray-200` | `--border-line` |
| `--color-gray-400` (alert neutral 테두리·진한 구분선) | `--border-strong` |
| `--color-gray-400` (상태 점의 회색) | `--fill-strong` |
| 꺼진 스위치 길·빈 막대 길 | `--border-line` (web_quvi 도 `--editor-border`) |
| 스위치·range 손잡이 흰색 | `--fill-knob` |
| `--color-success` · `-bg` | `--text-success` · `--fill-success-weak` (점·막대·alert 테두리와 아이콘 원 `--fill-success`) |
| `--color-danger` · `-bg` · `-border` | `--text-danger` · `--fill-danger-weak` · `--border-danger` (면·alert 테두리와 아이콘 원 `--fill-danger`) |
| `--color-warning` · amber·yellow 계열 | `--text-warning` · `--fill-warning-weak` · `--border-warning` (면·alert 테두리와 아이콘 원 `--fill-warning`) |
| info | `--fill-brand-weak` · `--text-brand` · `--border-brand-weak` (alert 테두리와 아이콘 원 `--fill-brand`) |
| pill 의 blue·green·red·amber·purple·indigo | `--fill-category-<색>` + `--text-category-<색>` (neutral = `--fill-surface-alt` + `--text-secondary`) |
| 툴팁 바탕·글 | `--fill-inverse` · `--text-inverse` |
| 모달 뒤 막 | `--fill-scrim` |
| `--shadow-sm` · `--shadow-md/lg` · `--shadow-xl` | `--shadow-raised` · `--shadow-popover` · `--shadow-overlay` |
| `--radius-sm/base` (2–4px) · `--radius-md/lg` (6–8px) · `--radius-xl` · `--radius-2xl` · `--radius-full` | `--radius-chip` · `--radius-control` · `--radius-card` · `--radius-sheet` · `--radius-pill` (원 `--radius-round`) |
| `--font-family` · `--font-mono` | `--font-body` (Pretendard) · `--font-mono` (JetBrains Mono) |
| `--type-*` · `--font-size-2xs/xs/sm/base/lg/xl` | `--type-*` · `micro/caption/body/heading/title/display` |

**값도 web_quvi 의 것이다** — 고객에게 나간 화면의 색이다. 토큰마다 web_quvi 의 어느 변수(변수가 없던 자리는 그 부품)에서 왔는지와
그 값을 `src/styles/web-quvi-colours.ts` 가 갖고, `tokens.test.ts` 가 `tokens.css` 를 그 표에 맞춘다 — 색을 바꾸거나 토큰을 더하면 그
표부터 고친다. web_quvi 에 짝이 없는 자리(여러 참가자의 아바타)도 web_quvi 에 이미 있는 색에서 고르고, 새 색을 만들지 않는다.
web_quvi 가 어두운 테마에서 덮지 않는 변수는 어두운 테마에서도 밝은 값 그대로다(브랜드 파랑·pill·상태 점·그림자).

| 토큰 | 밝은 ← web_quvi | 어두운 ← web_quvi |
|---|---|---|
| `--fill-ground` | `#ffffff` ← --bg-primary | `#1e1e1e` ← --bg-primary |
| `--fill-surface` | `#ffffff` ← --editor-bg | `#1e1e1e` ← --editor-bg |
| `--fill-surface-alt` | `#f3f4f6` ← --bg-tertiary | `#2d2d30` ← --bg-tertiary |
| `--fill-hover` | `#f3f4f6` ← --editor-hover-bg | `#2d2d30` ← --editor-hover-bg |
| `--fill-selected` | `rgba(23, 133, 255, 0.1)` ← --editor-selected-bg | `rgba(23, 133, 255, 0.2)` ← --editor-selected-bg |
| `--fill-brand` | `#1785ff` ← --daquv-blue | 같음 |
| `--fill-brand-weak` | `#e8f3ff` ← --daquv-blue-light | `rgba(23, 133, 255, 0.1)` ← --daquv-blue-10 |
| `--fill-brand-deep` | `#0b3f7a` ← --daquv-blue-deep | 같음 |
| `--fill-danger` | `#dc2626` ← --color-red-600 (.button--danger) | 같음 |
| `--fill-danger-weak` | `#fef2f2` ← --color-danger-bg | `rgba(247, 118, 142, 0.1)` ← --color-danger-bg |
| `--fill-success-weak` | `#f0fdf4` ← --color-success-bg | `rgba(158, 206, 106, 0.15)` ← --color-success-bg |
| `--fill-warning-weak` | `#fffbeb` ← --color-amber-50 | `rgba(245, 158, 11, 0.13)` ← --color-amber-500-tint |
| `--fill-scrim` | `rgba(75, 85, 99, 0.5)` ← .modal background | 같음 |
| `--fill-avatar-1` | `#1785ff` ← --daquv-blue (participants — no web_quvi counterpart) | 같음 |
| `--fill-avatar-2` | `#7c3aed` ← --color-purple-600 (participants — no web_quvi counterpart) | 같음 |
| `--fill-avatar-3` | `#6aaa5f` ← --daquv-green (participants — no web_quvi counterpart) | 같음 |
| `--fill-avatar-4` | `#d97706` ← --color-amber-600 (participants — no web_quvi counterpart) | 같음 |
| `--fill-avatar-5` | `#4f46e5` ← --color-indigo-600 (participants — no web_quvi counterpart) | 같음 |
| `--fill-avatar-6` | `#0b3f7a` ← --daquv-blue-deep (participants — no web_quvi counterpart) | 같음 |
| `--fill-strong` | `#9ca3af` ← --color-gray-400 (.status-badge dot) | 같음 |
| `--fill-knob` | `#ffffff` ← .toggle__thumb | 같음 |
| `--fill-inverse` | `#1f2937` ← --tooltip-bg | `#e5e7eb` ← --tooltip-bg |
| `--fill-success` | `#22c55e` ← --color-green-500 (.status-badge dot) | 같음 |
| `--fill-warning` | `#f59e0b` ← --color-amber-500 (.status-badge dot) | 같음 |
| `--fill-category-blue` | `rgba(23, 133, 255, 0.13)` ← --color-blue-500-tint | 같음 |
| `--fill-category-green` | `rgba(34, 197, 94, 0.13)` ← --color-green-500-tint | 같음 |
| `--fill-category-red` | `rgba(239, 68, 68, 0.13)` ← --color-red-500-tint | 같음 |
| `--fill-category-amber` | `rgba(245, 158, 11, 0.13)` ← --color-amber-500-tint | 같음 |
| `--fill-category-purple` | `rgba(139, 92, 246, 0.13)` ← --color-purple-500-tint | 같음 |
| `--fill-category-indigo` | `rgba(99, 102, 241, 0.13)` ← --color-indigo-500-tint | 같음 |
| `--text-strong` | `#0d1117` ← db.css .db-sql-monaco (reading text — no web_quvi counterpart) | `#e5e7eb` ← --tooltip-bg (reading text — no web_quvi counterpart) |
| `--text-primary` | `#333333` ← --text-primary | `#d4d4d4` ← --text-primary |
| `--text-secondary` | `#666666` ← --text-secondary | `#a0a0a0` ← --text-secondary |
| `--text-tertiary` | `#999999` ← --text-muted | `#858585` ← --text-muted |
| `--text-brand` | `#1785ff` ← --daquv-blue | 같음 |
| `--text-on-brand` | `#ffffff` ← --color-white | 같음 |
| `--text-on-avatar` | `#ffffff` ← --color-white | 같음 |
| `--text-danger` | `#dc2626` ← --color-danger | `#f7768e` ← --color-danger |
| `--text-success` | `#16a34a` ← --color-success | `#9ece6a` ← --color-success |
| `--text-warning` | `#b45309` ← --color-warning | `#e0af68` ← --color-warning |
| `--text-inverse` | `#f9fafb` ← --tooltip-text | `#1f2937` ← --tooltip-text |
| `--text-category-blue` | `#1785ff` ← --color-blue-500 (.pill--blue) | 같음 |
| `--text-category-green` | `#22c55e` ← --color-green-500 (.pill--green) | 같음 |
| `--text-category-red` | `#ef4444` ← --color-red-500 (.pill--red) | 같음 |
| `--text-category-amber` | `#d97706` ← --color-amber-600 (.pill--amber) | 같음 |
| `--text-category-purple` | `#8b5cf6` ← --color-purple-500 (.pill--purple) | 같음 |
| `--text-category-indigo` | `#6366f1` ← --color-indigo-500 (.pill--indigo) | 같음 |
| `--border-line` | `#e5e7eb` ← --border-color | `#3e3e42` ← --border-color |
| `--border-strong` | `#9ca3af` ← --color-gray-400 (.alert--neutral edge) | 같음 |
| `--border-brand` | `#1785ff` ← --daquv-blue | 같음 |
| `--border-brand-weak` | `rgba(23, 133, 255, 0.3)` ← --daquv-blue-30 | 같음 |
| `--border-danger` | `#fecaca` ← --color-danger-border | `rgba(247, 118, 142, 0.3)` ← --color-danger-border |
| `--border-warning` | `#f59e0b` ← --color-amber-500 (.toast--warning edge) | 같음 |
| `--shadow-raised` | `0 1px 2px 0 rgba(0, 0, 0, 0.05)` ← --shadow-sm | 같음 |
| `--shadow-popover` | `0 10px 15px -3px rgba(0, 0, 0, 0.1), 0 4px 6px -2px rgba(0, 0, 0, 0.05)` ← --shadow-lg | 같음 |
| `--shadow-overlay` | `0 20px 25px -5px rgba(0, 0, 0, 0.1), 0 10px 10px -5px rgba(0, 0, 0, 0.04)` ← --shadow-xl | 같음 |
| `--fill-float` | `#ffffff` ← --editor-bg | `#2d2d30` ← --bg-tertiary |
| `--fill-glass` | `rgba(255, 255, 255, 0.74)` ← glass — no web_quvi counterpart | `rgba(59, 61, 66, 0.72)` ← glass — no web_quvi counterpart |
| `--fill-glass-end` | `rgba(243, 245, 248, 0.6)` ← glass — no web_quvi counterpart | `rgba(43, 44, 47, 0.6)` ← glass — no web_quvi counterpart |
| `--border-glass` | `rgba(255, 255, 255, 0.9)` ← glass — no web_quvi counterpart | `rgba(255, 255, 255, 0.1)` ← glass — no web_quvi counterpart |
| `--shadow-float` | `0 10px 30px rgba(15, 23, 42, 0.1), 0 0 0 1px rgba(15, 23, 42, 0.07)` ← glass — no web_quvi counterpart | `0 10px 30px rgba(0, 0, 0, 0.45)` ← glass — no web_quvi counterpart |
| `--shadow-float-low` | `0 2px 8px rgba(15, 23, 42, 0.06), 0 0 0 1px rgba(15, 23, 42, 0.07), inset 0 1px 0 rgba(255, 255, 255, 0.6)` ← glass — no web_quvi counterpart | `0 2px 8px rgba(15, 23, 42, 0.06), 0 0 0 1px rgba(15, 23, 42, 0.07), inset 0 1px 0 rgba(255, 255, 255, 0.6)` ← glass — no web_quvi counterpart |

## 4. 띄워 보기 — PR 전에 바꾼 화면을 눈으로 본다

- 부품: `npm run dev` 뒤 `/parts.html`(`?theme=dark`, `?part=<부품>`, `?lang=en`). 부품을 고치면 견본도 고친다.
  밝은·어두운 캡처는 `quvi-web/e2e` 의 `npm run parts`(파일 머리에 쓰는 법) — 부품 PR 에는 그 캡처를 붙인다.
- 화면: 개발 서버(`npx vite`)를 띄우고 headless Chromium(`quvi-web/e2e` 의 playwright)으로 연다. API 가 없으면 `fetch` 를 흉내 낸다.
  밝은·어두운, 넓은 폭과 좁은 폭(≤899px)을 다 본다. 본 것과 못 본 것을 PR 본문에 적는다. 화면에서 본 데이터는 PR·커밋에 옮기지 않는다.

## 5. 라이브러리 — 쓰는 화면이 처음 부를 때 싣는다

web_quvi 의 라이브러리는 모두 `src/vendor/` 에 그 배치대로 복사해 두었다. 전역 스크립트(UMD)는 ES 모듈로 import 하면 전역이 서지
않으니 `?url` 로 받아 `<script>` 로 싣는다 — 화면은 `src/libs.ts` 의 `loadDiff`·`loadQrcode`·`loadExcel`·`loadFlatpickr`·`loadMonaco`
를, 답 그리기는 `src/session/answer/vendor.ts` 의 `marked`·`sql-formatter`·`highlight`·`chart`·`mermaid` 를 부른다. 새로
`<script>` 를 손으로 꽂지 않는다. Monaco 는 AMD loader 가 `vs/` 아래를 제 이름으로 받으므로 `vite.config.ts` 가 디렉토리째 낸다 —
편집기는 `CodeEditor` 부품으로만 띄운다. `topbar` 는 옮기지 않는다(셸이 대신한다).
