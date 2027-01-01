# 0108. KU 가 commit 축에 들어온다 — 되돌리기는 근거까지 되돌린다 — Decision Record

> ⚠️ **Superseded by ADR
> [`hm7e04`](hm7e04-documents-are-found-through-a-document-index-notes-clips-and-the-alchemist-retire.md)** (2026-11-01)
> — Clips and Notes on the commit axis are retired; there is no knowledge commit checkpoint and a Document Query has no
> history or revert.

> Date: 2026-08-19
> 영향 도메인: knowledge_storage (I29 개정), knowledge (I5 보충)
> 관계: [0042](0042-ek-digest-history-and-commit-versioning.md)(commit 모델)·[0064](0064-ek-content-addressed-blob-and-derived-duckdb.md)(저장 형태)가
>   세운 축에 [0086](0086-ek-membership-as-a-modeled-relation.md)·[0091](0091-ek-knowledge-unit-is-a-document-not-a-boundary.md) 의 KU 층을 편입한다.

## 1. 맥락 / Context

origin↔digest 사이에 KU 층이 들어섰는데(0086·0091) **commit 축은 그 층을 모른 채였다.**
checkpoint 항목은 여전히 `DIGEST`·`TABLE` 둘뿐이라 KU 본문도, digest 가 그때 무엇을 딛고 있었는지도
담기지 않았다. 그 공백이 세 군데서 드러났다.

- **되돌리기가 반쪽이었다.** revert 는 digest 본문만 옛 해시로 되돌리고 KU 와 링크는 지금 값 그대로
  뒀다. checkpoint 이후 근거를 갈아 끼웠다면 revert 후에 **옛 프로즈가 새 근거 위에 서 있다.**
- **KU 본문은 아예 못 되돌렸다.** `EditUnit` 이 `body_hash` 를 덮어쓰는 순간 옛 blob 은 무참조가 되고,
  GC roots 가 "현재 KU + commit entry" 라 checkpoint 가 안 잡으면 회수된다. body 는 부분 치환 없이
  언제나 전문이라(0091 이 세운 계약) 잘못된 전문 하나로 옛 사본이 통째로 사라졌다.
- **대조 기준이 어긋난 채 남았다.** 무인 정비의 종합 drift 판정은 `KU 현재 해시 ≠ collation_checksum`
  하나인데, revert 가 이 값을 안 건드려 되돌린 본문이 "대조 완료" 로 보였다.

문서 어디에도 "KU 는 버전 축 밖" 이라고 적힌 적이 없다. 결정이 아니라 **KU 를 세울 때 같이 안 본
자리**였다.

## 2. 결정 / Decision

### D1. checkpoint 가 KU 와 링크를 담는다

commit entry 에 두 kind 를 더한다.

| kind | 담는 것 |
|---|---|
| `UNIT` | KU 한 개 — 본문 해시 · scope · 뽑아낼 때의 origin 대조 기준 · 딛는 origin **이름** |
| `UNIT_LINK` | 그 시점 digest 가 딛던 KU 한 줄 — digest **이름** · KU 이름 · 종합할 때의 대조 기준 |

**부모를 id 가 아니라 이름으로 든다.** 복원이 지워진 행을 새로 만들면 id 가 달라져 옛 id 로는 다시
이을 수 없다. 이름은 Universe 안에서 유일하고 복원을 건너 살아남는다.

**대조 기준을 `content_hash` 와 한 칸에 두지 않는다.** 그 칸은 GC 가 도달성 root 로 읽는다 — blob
주소가 아닌 값을 넣으면 살아있는 객체로 오인한다. 반대로 `UNIT` 의 본문 해시는 그 칸에 들어가므로,
**옛 KU 본문이 checkpoint 에 붙잡혀 회수를 면하는 것이 이 결정의 부수 효과가 아니라 요점이다.**

### D2. revert 는 완전 복원이다 — 되살리고, 지운다

지워진 digest·KU·링크는 **되살리고**, checkpoint 이후 생긴 것은 **지운다.** 한쪽만으로는 "그 시점
상태" 가 거짓이 된다.

지우는 쪽이 파괴적이므로 **되돌리기 전에 지금 상태를 checkpoint 로 먼저 찍는다**("revert 직전 자동
스냅샷"). 커밋은 RDB insert 몇 줄이라 값싸고, 그 한 줄 덕분에 되돌리기로 사라진 것도 곧바로
되돌아갈 자리를 갖는다 — 커밋 안 찍고 만든 것까지 포함해서.

대조 기준은 **그때 값으로 되돌린다.** 지금 값으로 다시 찍으면 되돌린 본문이 지금 근거를 반영한
것처럼 보여 정비가 그 어긋남을 영영 못 잡는다.

### D3. 되돌리기는 origin 축을 건드리지 않는다

origin 은 checkpoint 에 없다 — 되살릴 재료가 없다. 그래서 revert 의 digest 삭제는 **origin 회수를
하지 않는다**(`DeleteDigest` 는 그대로 회수한다). 회수하면 그 origin 의 미아 KU(어느 페이지도 안 딛는
정상 단위)까지 함께 사라져, 복원이 되레 데이터를 지운다. origin 이 이미 없어진 KU 는 못 되살리고
로그만 남긴다.

### D4. 구조화 표는 지금처럼 "있는 것의 parquet 만" 되돌린다

표 행을 재생성하려면 origin·시트·컬럼 정의가 필요한데 checkpoint 에 없다. 표 삭제는 대개 origin
삭제를 따라가므로 origin 이 없으면 어차피 못 살린다 — **의도된 비대칭이고 §5 에 남긴다.**

### D5. KU 축이 없는 옛 checkpoint 는 근거를 안 건드린다

그 커밋들은 단위를 **안 담은** 것이지 "그때 단위가 없었다" 가 아니다. 없는 것을 근거로 지우면 옛
checkpoint 로 되돌릴 때마다 근거가 통째로 날아간다. 단위 항목이 하나도 없는 checkpoint 로 되돌릴
때는 프로즈·표만 되돌리고 KU 축은 그대로 둔다.

### D6. diff 는 근거를 digest 항목 안에 접는다

딛는 단위 집합의 변화는 `units` 한 줄로, 공통 단위의 본문 변화는 `units[<이름>]` 의 줄 단위 diff 로
그 digest 항목 안에 붙는다. 운영자가 보는 단위는 페이지이고, "무엇이 이 페이지를 바꿨나" 는
프로즈와 근거를 나란히 놓아야 읽힌다.

## 3. 버린 선택지 / Alternatives

- **KU 를 버전 축 밖에 명시적으로 두고 국소 보정만 한다(revert 후 collation 재스탬프 등).** 대조
  기준은 맞출 수 있어도 KU 본문 소실은 못 막는다 — GC 가 회수한 사본은 어느 축에서도 안 돌아온다.
- **`content_hash` 한 칸에 대조 기준까지 싣는다.** 스키마는 안 늘지만 GC 가 그 값을 살아있는 blob
  주소로 읽어, 본문 없는 옛 KU 의 기준값(= origin 해시)이 checkpoint 마다 origin 원본을 영구히
  붙잡는다.
- **부모를 id 로 든다.** 복원이 행을 새로 만드는 순간 못 잇는다 — 되살리기를 포기해야 성립하는 안이다.
- **되살리되 그 뒤 생긴 것은 남긴다(합집합).** 파괴적이지 않지만 "그 시점" 이 아니다. 자동 스냅샷이
  손실 위험을 없애므로 안전을 이유로 정확성을 포기할 근거가 사라졌다.

## 4. 함의 / Consequences

- **`knowledge_storage.md` I29** — 한 버전이 담는 것에 KU·링크가 들어가고, revert 의 정의가 "있는 것만
  되돌린다" 에서 "그 시점 상태로 맞춘다(되살리기 + 지우기, 직전 자동 스냅샷 포함)" 로 바뀐다.
  표의 예외와 옛 checkpoint 규칙을 함께 명시.
- **`knowledge.md` I5** — EK 가 자기 축의 이력을 갖는다는 진술의 범위에 KU 가 포함된다.
- **Liquibase** — `v2.9.8`: `quvi_ek_commit_entry.name` 200→255(KU 이름), `parent_name`·
  `collation_hash` 추가.
- **GC** — roots 는 그대로 `commit_entry.content_hash` 를 읽는다. KU 본문 해시가 그 칸에 들어오면서
  **코드 변경 없이** 옛 근거가 도달 가능해진다.
- **커밋 크기** — entry 수가 digest+표에서 digest+표+KU+링크로 는다. 행마다 해시와 짧은 문자열뿐이고
  본문 복사는 여전히 없다.

## 5. 의도된 비대칭 / 예외

- **프로즈·근거는 되살리고 표는 안 되살린다.** 재료의 차이지 원칙의 차이가 아니다(D4). 표를 되살리려면
  checkpoint 가 origin·시트·컬럼 정의까지 들어야 하고, 그때도 origin 이 살아 있어야 한다.
- **`DeleteDigest` 는 origin 을 회수하고 revert 의 삭제는 안 한다.** 같은 삭제인데 다르다 — 앞은 사람이
  "이 페이지를 없앤다" 고 말한 것이고, 뒤는 시점을 맞추는 기계적 조작이다(D3).
- **되돌리기가 `EditUnit`·`DeleteUnit` 의 거부를 안 탄다.** 그 거부들은 사람이 순서를 건너뛰는 것을
  막는 장치인데, 복원은 링크를 먼저 그 시점 집합으로 맞춘 뒤에 오므로 순서가 이미 지켜져 있다.

## Appendix

### Changelog
- **2026-08-19** — 신규 작성(채택). KU·링크를 checkpoint 에 편입, revert 를 완전 복원(+ 직전 자동
  스냅샷)으로, 대조 기준을 그 시점 값으로 복원, diff 에 근거 축 추가. 표 재생성과 origin 회수는 제외.
- **2026-08-23** — **번호 변경 0093 → 0108.** 같은 번호를 쓰는 ADR 이 둘이었다
  (`0093-yaja-wlknn-runtime-evidence-verdict`, 2026-08-18). 번호는 인용 핸들이라 충돌하면 파일명 없이
  적힌 *"ADR 0093"* 이 어느 결정을 가리키는지 갈린다 — 실제로 yaja 쪽 인용 4곳(spec 2 · javadoc 2)이
  번호만으로 적혀 있었다. 늦게 난 이쪽에 새 번호를 준다. **결정·근거·함의는 하나도 바뀌지 않았다.**
  갱신한 인용: `knowledge_storage.md` I29 이유절, 인덱스 행, KU 축 changeset 의 머리 주석(changeSet 밖
  주석이라 checksum 무관).
