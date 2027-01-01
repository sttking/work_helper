# 9vkhmg. IdP 로 로그인한 사람이 무엇이 되나는 Users 의 IdP 탭 한 자리에서 정한다 — Decision Record

> Date: 2026-10-24
> 영향 도메인: ui_ux · auth_and_roles · universe · ui_glossary

## 1. 맥락 / Context

IdP 가 보낸 값으로 사람이 무엇이 되는지를 정하는 일이 세 화면에 흩어져 있었다.

| 하는 일 | 자리 |
|---|---|
| IdP 가 보내는 이름을 규칙에 쓰는 이름으로 맞춘다 | Settings 의 Request Attributes 탭 |
| 그 값이면 어떤 역할이 붙나 | Users › 역할 탭 안의 IdP 값 → 역할 |
| 그 값이면 어느 Universe 에 배정되나 | Resources › Universe 화면의 Assignment Condition 열과 행 메뉴 |

셋 다 같은 Request Attribute 이름을 쓰고, IdP 를 붙이거나 "이 사람이 로그인하면 무엇이 되나" 를 볼 때 함께 필요하다.
한 일을 끝내려고 세 화면을 오가게 되어 `ui_ux.md` I12 와 어긋났다.

## 2. 결정 / Decision

- **Users 에 IdP 탭을 둔다.** page 가 아니라 탭이다 — 결과(역할·배정)가 Users 에 보이는 사람의 상태라 그 화면에 딸린
  자리이고(I14), Users 탭은 이미 주소로 가리킬 수 있다(`#idp`). Signup Code 가 같은 일을 가입으로 하는 탭이라 그 옆이다.
- **세 자리를 옮기고 원래 자리에서는 뺀다.** Settings 의 Request Attributes 탭, 역할 탭의 IdP 값 → 역할 부분, Universe 행
  메뉴의 조건 편집이 빠진다. 쓰기 창구는 하나다(I1). Universe 화면의 조건 **열**은 읽기로 남긴다 — 두 범위의 조건이
  겹치는 것은 범위 목록 옆에서도 보여야 한다.
- **칸마다 그 칸을 고치는 역할에게만 보인다.** 권한은 바뀌지 않는다 — 각 API 가 자기 게이트를 갖는다.
- 옛 주소 `#roles?part=idp` 는 IdP 탭으로 간다.

**버린 접근**: (a) 별도 page — 딸린 자리라 page 일 이유가 없다. (b) 세 화면에 서로를 가리키는 링크만 다는 것 — 오가는
일이 그대로 남는다.

## 3. 근거 / Why

I12 는 함께 쓰는 것이 갈리면 일 하나를 끝내려고 두 자리를 오가게 된다고 말한다. 셋의 공통은 화면의 소유 역할이 아니라
**같은 Request Attribute** 이고, 운영자가 머릿속에 두는 질문도 하나다 — "IdP 가 이 값을 보내면 이 사람은 무엇이 되나".
고치는 역할이 칸마다 달라도 등급은 접근만 정하므로(I13) 한 탭에 둘 수 있다.

## 4. 함의 / Consequences

- **`ui_glossary.md`** — `IdP` 를 더한다(탭 이름).
- 데이터를 누가 보나(Access Rule·Masking)는 옮기지 않는다 — 데이터를 아는 사람이 쓰는 Semantic Layer 묶음이다.

## Appendix

### Changelog
- **2026-10-24** — 신규 작성.
