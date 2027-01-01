# vn7zr0. 들이지 않을 남의 PR 은 Semantic Layer Maintainer 가 이유를 남기고 닫는다 — Decision Record

> Date: 2026-10-25
> Decision: Semantic Layer Maintainer 가 남의 PR 을 merge 하지 않고 닫는다(CLOSED). 이유는 필수이고 선택 집합·판정과
>   함께 남는다. 제안자는 그 branch 를 다시 열어 고칠 수 있고, 닫기는 변경 요청처럼 남아 닫은 사람이 새 판정을 남길 때까지
>   merge 를 막는다. PR 이 열린 branch 는 지우지 못한다. 제안자는 자기 PR 의 판정을 화면의 "내 PR" 목록에서 읽는다.
> Rejected: 남이 대신 취소(branch 를 제안자에게 되돌림) — 그 열림의 선택·승인을 걷고, 되돌려졌다는 것을 제안자가 알 길이 없다;
>   닫힌 PR 은 다시 열 수 없음 — 고칠 여지가 있는 제안도 새 branch 로 처음부터 옮겨야 한다; 다시 열면 닫기가 걷힘 — 다시 열기만으로
>   Maintainer 의 반대가 사라진다;
>   Approver 에게도 닫기를 줌 — 승인 하나로 들어가는 PR 을 승인자 한 명이 영영 끝낼 수 있게 된다; 메일 등 바깥 알림 — 제품에
>   전달 채널이 없고 에어갭 배포에서 막힌다
> 영향 도메인: sl_version · auth_and_roles · ui_glossary
> 관계: ADR [k3mw7q](k3mw7q-the-maintainer-merges-their-own-pr-and-one-approval-is-enough.md) 의 Maintainer 역할에 일을 하나 더한다.

## 1. 맥락 / Context

PR 을 끝내는 길은 merge 와 제안자의 취소 둘뿐이었다. Maintainer 가 들이지 않기로 한 남의 PR 은 끝낼 수 없었다 —
취소는 제안자만 하고, branch 닫기는 PR 이 열린 branch 를 받지 않는다. 변경 요청은 merge 를 막지만 PR 은 열린 채
남고, 그 요청이 제안자에게 닿는 길도 없었다 — 운영자 화면에는 알림이 없다. 한편 지우기는 PR 이 열린 branch 도 받아,
편집자라면 남의 PR 을 기록째 없앨 수 있었다.

## 2. 결정 / Decision

- **닫기(decline)** 를 더한다. Semantic Layer Maintainer 가, 자기가 제안자가 아닌 열린 PR 에, 이유를 붙여 한다.
  branch 는 CLOSED 가 된다. 닫은 사람·이유는 판정 줄(`DECLINED`)로 남는다 — 새 table·column 없이 기존 검토 기록에
  앉는다.
- **제안자는 닫힌 PR 의 branch 를 다시 열 수 있다.** 취소한 것처럼 편집할 수 있는 branch 로 돌아오고, 고친 뒤 PR 을
  새로 연다. 닫기는 변경 요청과 같이 열림을 넘어 남아, 닫은 사람이 새 판정을 남길 때까지 merge 를 막는다.
- **PR 이 열린 branch 는 지우지 못한다.** 제안자는 취소한 뒤, 남은 Maintainer 가 닫은 뒤 지운다.
- **제안자는 자기 PR 의 답을 화면에서 읽는다.** Version 화면의 Pull Requests 탭에 "내 PR" 보기를 두고, 변경 요청이 남았거나
  닫힌 PR 이 있으면 탭에 칩을 띄운다.

## 3. 왜 / Why

취소를 남에게 열지 않은 것은 취소의 뜻 때문이다 — 취소는 "제안자가 다시 고친다" 로, freeze 를 풀고 선택과 이 열림의
승인을 걷는다. 남이 하면 제안자가 고른 것을 남이 버리고, branch 가 되돌아왔다는 것을 제안자가 알 길이 없다. 닫기는
되돌리지 않고 끝내므로 걷을 것이 없고, 남는 기록(이유)이 곧 제안자에게 가는 답이다. 다시 열기는 제안자가 그 답을
받고 스스로 하는 것이라 취소를 남에게 여는 것과 다르다 — 다만 닫기가 걷히면 다시 열기가 반대를 지우는 길이 되므로,
변경 요청이 열림을 넘어 남는 것과 같은 이유로 닫기도 남긴다. 닫기를 Maintainer 에게만 둔 것은
승인 하나로 PR 이 들어가는 구조에서 승인자 한 명이 PR 을 끝낼 수도 있으면, 끝내는 쪽이 들이는 쪽보다 가벼워지기
때문이다 — 변경 요청은 끝내지 않고 막기만 하므로 Approver 에게 그대로 둔다. 알림을 화면에 둔 것은 제품이 사람에게
닿는 채널을 갖지 않고, 그 채널이 에어갭 배포에서 서지 않기 때문이다.

## 4. 결과 / Consequences

- **`sl_version.md`** — I13 에 닫기·지우기 거절·"내 PR" 을 더하고, §4 에 PR decline 계약을 둔다.
- **`auth_and_roles.md`**·**`ui_glossary.md`** — Maintainer 가 하는 일에 닫기를 더한다.

## Appendix

### Changelog
- **2026-10-25** — 작성.
