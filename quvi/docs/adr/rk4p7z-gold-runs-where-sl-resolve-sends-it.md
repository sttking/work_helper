# rk4p7z. gold 도 SL resolve 가 정한 DB Source 에서 돈다

⚠️ **Partially superseded by ADR [tqdjra](tqdjra-a-gold-that-reads-no-semantic-table-and-names-no-source-is-refused-on-several-sources.md)** (2026-11-16) — a Gold that reads no semantic table and names no source is refused when the Universe holds several DB Sources: the second half of D2 ("소스가 여럿인 것은 gold 를 거부할 이유가 아니다") loses effect for that Gold, and D2's "기본 좌표" now holds only when the Universe holds one DB Source. D1 and the rest of D2 (Gold Source is a starting point; refusal when the Universe holds no DB Source) stay valid.

> Date: 2026-10-12
> 영향 도메인: test_infrastructure, universe
> 관계: ADR [0094](0094-saved-artifact-execution-coordinate.md) D3(gold 에 대한 부분)·D6·§3 "왜 gold 만 좌표를
>   갖고 pred 는 안 갖나"·§5 "gold 는 실행 좌표를 갖고 pred 는 안 갖는다" 를 대체한다

## 1. 맥락 / Context

ADR 0094 는 gold 에 turn 마다 실행 좌표(Gold Source)를 두고, 좌표가 비면 Universe 에 DB Source 가 하나일 때만
유도하고 여럿이면 실행을 거부했다. SL resolve 로 소스를 고르는 길(D6)은 기각했다.

그 결과 DB Source 를 여럿 묶은 Universe 에서는 Gold Source 를 케이스마다 지정하지 않으면 Agent Test 가
돌지 않았다. 지정할 수 있는 곳은 케이스 추가·편집 화면뿐이라 — Bulk Upload(엑셀·JSON)와 QuviBot tool 에는
그 칸이 없다 — 대량으로 올린 케이스는 실행할 길이 없었다. 같은 Universe 에서 pred 는 SL resolve 로 소스를 찾아
돌고 있었다.

## 2. 결정 / Decision

**D1. gold 가 어느 DB Source 에서 도는가는 pred 와 같이 SL resolve 가 정한다.** gold 가 짚은 model 의 소스로
나가고, 짚은 model 이 소스 둘 이상에 걸치면 그 gold 는 실행되지 않는다.

**D2. Gold Source 는 출발점이다.** model 을 하나도 짚지 않은 gold 가 갈 곳이고, 비어 있으면 Universe 의 기본
좌표(첫 DB Source)다. 소스가 여럿인 것은 gold 를 거부할 이유가 아니다 — 거부는 Universe 가 DB Source 를 하나도
안 든 경우뿐이다.

**버린 것 — 0094 의 규칙 유지(gold 는 선언된 소스에서만, 여럿이면 지목 필수).** Bulk Upload·QuviBot tool 에 지목
칸을 더해 살리는 길도 있었지만, 그러면 DB Source 를 여럿 묶은 Universe 의 모든 gold 에 사람이 소스를 적어야 하고
그 값이 SL 이 아는 것(model 이 어느 소스에 있나)과 따로 논다.

## 3. 근거 / Why

Universe 에 DB Source 를 여럿 묶어도 되는 것은 어느 소스에서 실행할지를 SL resolve 가 정해 주기 때문이다.
gold 만 다른 규칙을 타면 그 전제가 gold 에서만 깨져, 같은 Universe 에서 pred 는 돌고 gold 는 못 돌거나 같은
질문의 pred 와 gold 가 다른 DB 에서 나온다.

## 4. 함의 / Consequences

- **`test_infrastructure.md`** — I56 을 이 결정으로 고친다. "source 가 여럿일 때 누가 고르나" 미결 항목은
  전제가 사라져 지운다.
- **`universe.md`** — gold 의 좌표는 행에 남지만 실행 행선지가 아니라 출발점이라는 것을 「의도된 비대칭」에 둔다.

## Appendix

### Changelog
- **2026-10-12** — 신규 작성.
