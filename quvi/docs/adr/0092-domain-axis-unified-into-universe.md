# 0092. domain 축을 Universe 하나로 통일 — `domainName` · Tenant · UniverseAccess 폐기 — Decision Record

> Date: 2026-08-17
> 영향 도메인: auth_and_roles, column_label_gate, semantic_layer, custom_report, web_quvi, db_connection, conversation

## 1. 맥락 / Context

ADR [0087](0087-tenancy-model-universe-over-sources.md) 이 `db_connection` 의 세 겸직을 4층
(Tenant/Universe/SourceBinding/Source)으로 갈랐고, A-P0~A-P2b 가 랜딩해 **버전 anchor 는 전부
`universe_id` 로 옮겨졌다**(changeset `v2.9.0`~`v2.9.4`). 남은 것은 사용자 축이다.

그런데 P1(`v2.9.3`)이 만든 세 표 중 **둘이 소비자를 못 가졌다.** 그 상태를 파고들자 0087 의 전제
둘이 깨졌다.

### 1.1 `domainName` 은 사용자 축 전용이 아니었다

0087 §1.1 은 격리 축을 이렇게 그었다 — `User.domainName` = *admin 의 User 조회 범위*,
`Setting.dbConnection` = *SL 버전·의미 모델·EK·데이터*. §3.2 가 그 분리를 근거로 Tenant 와 Universe 를
합치지 않기로 했다:

> 오늘도 `domainName`(사용자) / `db_connection`(데이터)으로 이미 갈려 있다 — 합치는 것이 후퇴다.

**그 표는 `quvi_user` 한 행만 보고 그려졌다.** `domain_name` 은 11개 표에 비정규화 사본으로 살고,
그중 넷은 사용자가 아니라 **데이터를 스코프한다**:

```java
// ColumnLabelService:61 — "이 라벨이 어느 데이터에 적용되나"를 사람 속성으로 답한다
public String resolveDomainName(String userId) {
    return userRepository.findById(userId).map(User::getDomainName).orElse(null);
}
```

같은 클래스의 게이트가 두 축을 이미 한 판정에 섞는다 — 어휘의 절반이 SL 버전(=Universe anchored)에서
오고 나머지 절반이 domain 문자열에서 온다:

```java
// ColumnLabelService:383
slMap      = semanticService.findNameLabelMapByVersionId(versionId);   // Universe 축
corpusRows = columnLabelRepository.findByDomainName(domainName);        // domain 축
return LabelInvarianceScorer.buildVocab(slMap, corpusRows, gateVocab);  // 합친다
```

직교하는 두 축이라면 합칠 수 없다. `domain_name` 이 가리키려던 Universe 가 곧 SL 이 사는 Universe 다.

`auth_and_roles.md` I5 가 그 겸직의 흔적이다 — *"이 시점에 domainName으로 다시 격리하면 …
**격리 단위가 이중화된다**"*. I5 는 "두 축이 다르다"는 선언이 아니라 **둘이 같은 것을 두 번
가리켜서** 생기는 이중 적용을 손으로 막아둔 패치이고, §3.2 의 *"이미 갈려 있다"* 와 어긋난다.

### 1.2 소유권 필터로서 `domain_name` 은 정보가 0비트다

산출물 세 표는 **항상 `userId` 와 `domainName` 을 함께** 건다 — 도메인 단위 조회가 하나도 없다
(`SqlBookmarkRepository:13` · `CustomReportRepository:13` · `DashboardConfigRepository:12`).
`userId → domainName` 이 함수적으로 결정되므로 이 칸은 결과를 바꾸지 않는다. 정보가 생기는 것은
한 사람이 도메인을 여럿 걸칠 때뿐이고, 그 형태는 오늘 존재하지 않는다(§1.4).

### 1.3 Tenant 는 소비자를 못 가졌다

`Tenant` · `TenantMembership` 은 백필만 됐고 **읽는 프로덕션 코드가 0건**이다. 격리는 여전히
`User.domainName` 문자열이 진다. 0087 D1 이 예고한 `Universe.tenant_id` 컬럼도 **만들어지지 않았다**
— 4층 그림의 Tenant→Universe 간선이 스키마에 없다.

### 1.4 `UniverseAccess` 는 `Setting` 의 사본이고, guard 는 동어반복을 검사한다

A-P1 이 심은 `UniverseAccess` 는 `Setting` 에서 유도됐다:

```sql
INSERT INTO quvi_universe_access (universe_id, principal_id, ...)
SELECT DISTINCT s.universe_id, s.user_id FROM quvi_setting s WHERE s.universe_id IS NOT NULL
```

그리고 **행을 만드는 코드가 0건**이다. 읽는 곳은 `UniverseAccessGuard.assertHasAccess` 셋뿐인데,
**세 지점이 검사하는 universe 가 전부 그 사용자 자신의 `Setting` 에서 유도된 값**이다
(`DBConnectionService:80` · `FederationQueryExecutor:148` · `EkQueryRouter:87`).

즉 *"네 Setting 이 가리키는 Universe 에 닿을 수 있나"* 를 묻는데 그 표가 애초에 Setting 에서
만들어졌다 — **침입을 막는 것이 아니라 두 사본의 드리프트를 본다.** 사용자가 남의 Universe 를
지목할 경로 자체가 없다: 요청에 universe 를 실어 보내는 표면이 없고, 매핑을 바꾸는 유일한
엔드포인트조차 **admin 이 자기 자신에게** 거는 것이다:

```java
// DBConnectionController:78-82 — "사용자 X 를 연결 Y 에" 가 아니다
AuthContext.requireAdminOrMaster();
String userId = AuthContext.getCurrentUserId();          // 호출자 자신
return dbConnectionService.toggleUserDbMapping(userId, id);
```

**그리고 C2 가 와도 이 구도는 안 바뀐다.** 0087 D9 가 *"질의는 언제나 Universe 를 지목하고, 그
Universe 의 SourceBinding 집합이 소스를 정한다"* 로 닫았으므로, C2 는 **Universe 하나가 소스를
여럿 갖는 것**이지 사용자가 Universe 를 여럿 갖는 것이 아니다. `quvi_setting` 은 `UNIQUE(user_id)`
라 사용자당 Universe 는 하나다 — `UniverseAccess` 의 N:M 은 쓰이지 않는 것이 아니라 **설계상
쓰일 자리가 없다.**

---

## 2. 결정 / Decision

### D1. domain 축은 **Universe 하나**다 — `domain_name` 을 전 표에서 없앤다

`domainName` 이 겸직하던 둘 중 **데이터 스코프는 Universe 가 갖고, 사용자 축은 별도 실체를 두지
않는다.** 사용자의 소속·범위는 그가 쓰는 Universe(`Setting.universeId`)로 표현한다.

### D2. Tenant · TenantMembership · UniverseAccess 를 폐기한다 — 0087 의 4층은 3층이 된다

```
Universe            버전 anchor · 이름공간 루트 · 의미 모델 소유 · 격리 경계
  └ SourceBinding   alias 를 payload 로 갖는 관계 (D10: 이 집합이 Universe 의 정체)
      └ Source        자격증명 + 엔드포인트. kind = db | file

User ──[Setting.universeId]── Universe          1:1 (quvi_setting UNIQUE(user_id))
```

`quvi_tenant` · `quvi_tenant_membership` · `quvi_universe_access` 를 drop 한다. **셋 다 실물
소비자를 갖기 전에** 폐기되므로 이행 비용이 changeset 하나다(§3.3).

`UniverseAccessGuard` 와 그 호출 3곳도 함께 걷는다 — §1.4 대로 오늘 막는 것이 없고, 막을 것이
생기는 시점은 **요청이 universe 를 지목하는 표면이 생길 때**다. 그 표면은 아직 없다(§5).

### D3. 사용자 가시성 = 같은 Universe 를 쓰는 사용자

```
master  →  전체 (배포 전역 능력)
그 외   →  자기 Setting 의 Universe 를 쓰는 사용자들
```

`UserService.listUsers()` 의 `findByDomainName(currentUser.getDomainName())` 이
`quvi_setting.universe_id` 경유 조회로 바뀐다. **구조는 그대로다** — master/그 외 이진이라는
오늘의 규율이 유지되고, 범위를 재는 축만 바뀐다.

### D4. 표별 사상

| Universe 로 (`universe_id`) | 왜 |
|---|---|
| `ColumnLabel` · `ColumnLabelCandidate` · `ColumnLabelEvidence` | 라벨의 정의역이 SL 이 사는 의미 공간이다 (§1.1) |
| `SqlBookmark` | text_store 에 `sqlTemplate`·`originalSql` 을 든다 — 그 Universe 밖에서 재실행 불가 |
| `CustomReport` | `sqlQuery`·`datasetsJson`·`templateSource`. 데이터셋 여럿이라 결속이 더 강하다 |
| `DashboardConfig` | 아래 D5 |
| `Session`(quvi·web_quvi) · `Voc` · `UtteranceRecommend` | 사용자 축이 없어졌으므로 도달 축으로 간다 |

`quvi_user.domain_name` 은 **후계 컬럼 없이 drop** 한다 — 사용자의 범위는 `Setting` 이 답한다.

**백필은 도메인을 경유하지 않는다.** 산출물 4표(`SqlBookmark`·`CustomReport`·`DashboardConfig`·
`Session`)는 `user_id` 를 들므로 `user_id → quvi_setting.universe_id` 로 **정확히** 사상된다.
`ColumnLabel` 계열만 `user_id` 가 없어 도메인 경유가 불가피하고, 거기서만 아래 예외가 생긴다.

### D5. `DashboardConfig` 의 이전은 곧 정책 선택이다 — Universe 당 하나

이 표는 SQL 을 안 들고 `userId · domainName · reportId` 뿐인 pin 테이블이며, `DashboardService:32-45`
가 저장 전 기존 행을 지우고 `getDashboard` 가 `Optional` 을 반환한다 — **(사용자, 도메인) 당 정확히
하나**다. 즉 `domain_name` 이 스코프가 아니라 **유일성 키의 일부**라, 축을 옮기는 것이 곧
*"대시보드가 몇 개인가"* 를 정하는 일이다.

**Universe 당 하나로 간다.** 오늘 의미의 직역이고(1:1 이라 무손실), 다른 Universe 면 대시보드도
다른 것이 자연스럽다. `report_id` 에서 유도하는 정규화 안은 유일성 술어가 join 을 타야 하고 이 결정을
지금 강제로 열게 되므로 채택하지 않는다.

### D6. `null` = 전역은 살린다

`ColumnLabel` 계열은 `domain_name IS NULL` 을 **전역 기본 라벨**의 의미로 쓴다
(`findByColumnNameAndDomainNameIsNull` 외 5개). `universe_id` 도 nullable 을 유지하고, 백필은 null 을
그대로 두며, 조회는 전역 → Universe 순으로 덮는다(오늘 `findCachedLabels` 의 우선순위 그대로).

다른 표의 `universe_id` 는 NOT NULL 이다. **이 한 계열만 다른 규칙을 따른다** (§5).

### D7. 한 도메인이 Universe 를 여럿 걸친 라벨은 **복제**한다

`ColumnLabel` 계열의 백필에서 한 `domain_name` 이 Universe 여럿에 대응하면(같은 회사 사용자들이
서로 다른 연결에 매핑된 배포), **행을 Universe 마다 복제**한다. 임의로 하나를 고르거나 전역(`null`)
으로 올리지 않는다.

근거: 오늘 그 사용자들이 **실제로 보던 것이 그 라벨**이다. 복제는 관측을 보존하고, 하나를 고르면
절반의 사용자가 라벨을 잃으며, 전역으로 올리면 무관한 Universe 에 라벨이 샌다. 그 상태 자체가
§1.1 이 진단한 겸직의 실물이므로, 이행은 그것을 **드러내되 데이터를 잃지 않는 쪽**을 택한다.

### 버린 것

- **Tenant 를 유지하고 `domainName` 만 `tenant_id` 로 옮기기** — §3.1
- **`UniverseAccess` 를 유지하고 writer 를 신설하기** — §1.4. 쓰일 자리가 설계상 없다
- **`DashboardConfig` 의 축을 없애고 report 에서 유도** — D5

---

## 3. 근거 / Why

### 3.1 판별 질문 하나로 환원된다 — "한 사용자가 Universe 를 여럿 갖는가"

Tenant 도 `UniverseAccess` 도, 존재 이유가 **사용자와 Universe 가 N:M 이 되는 경우**에 걸려 있다.
Tenant 는 *"Universe 여럿을 한 회사로 묶는"* 층이고, `UniverseAccess` 는 *"그중 어디에 닿나"* 다.

**그 경우가 오지 않는다.** 0087 D9 가 *"질의는 언제나 Universe 를 지목하고, 그 Universe 의
SourceBinding 집합이 소스를 정한다"* 로 닫았고, D10 이 *"소스 집합이 곧 Universe 의 정체"* 라
했다. 그래서 **C2(소스 여럿)는 Universe 안에서 일어나지, Universe 를 늘려서 일어나지 않는다.**
0087 §1.2 의 구동 use case(운영 DB + 분석 DB 상보 보유)조차 Universe 하나 안이다. 그리고
`quvi_setting` 의 `UNIQUE(user_id)` 가 사용자당 Universe 하나를 스키마로 못박고 있다.

이 판별자가 뒤집히면(사용자가 Universe 를 갈아타며 여럿에 걸치는 표면이 생기면) 이 결정도
뒤집힌다. 되돌리는 비용은 §4 에 적는다.

### 3.2 0087 §3.2 의 근거는 성립하지 않는다

*"오늘도 domainName(사용자)/db_connection(데이터)으로 이미 갈려 있다"* 는 §1.1~§1.2 가 반증한다.
안 갈려 있었고, `auth_and_roles.md` I5 는 그 겸직이 만든 이중 적용을 막는 패치였다. 전제가
사라지면 *"합치는 것이 후퇴"* 라는 결론도 근거를 잃는다.

**남는 차이는 검증 가능성 하나다.** 회사 객체가 없으면 같은 회사 admin 들의 관할이 어긋나도
시스템이 못 잡는다. 아키텍처적 필연이 아니라 **운영 리스크**이고, §4 에서 받아들인다.

### 3.3 지금이 되돌리기 가장 싼 시점이다

세 표 모두 백필만 돼 있고 소비자가 없거나(Tenant) 동어반복이다(`UniverseAccess`). 지금 지우면
changeset 하나다. 읽기를 옮긴 뒤에 같은 판단에 도달하면 11개 표의 이전을 되돌려야 한다.

데이터 쪽도 같다 — 오늘은 사용자당 Universe 가 하나라 `domain_name` → `universe_id` 사상이 거의
전단사다. 사용자가 Universe 를 갈아타기 시작하면 사상이 모호해진다.

### 3.4 "admin 은 자기 범위, master 는 전체" 는 이미 코드의 모양이다

`UserService.listUsers():39-43` 이 이미 master/그 외 이진이다. 이 결정이 바꾸는 것은 **범위를 재는
축 한 칸**이고 권한 구조가 아니다. 0087 D2 의 *시스템 능력 ↔ 자원 범위* 직교도 유지된다 — 능력은
`User.role`, 범위는 `Setting.universeId`. 바뀐 것은 범위 축의 **거처**뿐이다.

---

## 4. 함의 / Consequences

- **`auth_and_roles.md`** — **I5 폐기.** 그 invariant 가 막던 *격리 단위 이중화*는 축이 하나가 되면
  대상이 사라진다. §5 의 *"customer: domainName 은 표시 라벨, 격리는 userId"* 비대칭 조항도 함께
  걷힌다. 0087 이 예고한 *"§2 에 Tenant·`UniverseAccess` 어휘 추가"* 는 **취소** — 자원 범위 축은
  `Setting.universeId` 하나이고 I1(단일 권한 경계)은 계속 유지된다. §4 의 *"L1 게이트는
  dbConnection 도메인 단위"* 는 주어가 Universe 로 간다.
- **`column_label_gate.md`** — 라벨·후보의 스코프 축이 Universe. gold 조인 키
  `(columnName, domainName, labelHash)` → `(columnName, universeId, labelHash)`. `null` = 전역 유지(D6).
- **`semantic_layer.md`** — column label 의 스코프가 SL 버전이 사는 Universe 와 같음을 정착.
- **`custom_report.md`** — 북마크·리포트·대시보드의 스코프 축. 대시보드 유일성이 Universe 당 하나(D5).
- **`web_quvi.md`** — 로그인 응답·`user-manage.js`·`AuthController` 의 `domainName` 표면이 사라진다.
  **quvi 가 web_quvi 의 identity provider 라 seam 이 함께 움직인다** — 한 릴리스 병기가 필수다.
- **`db_connection.md`** — `DbConnection` 에서 도메인 역할이 빠진다(0087 이 이미 예고한 것의 완결).
  `Setting.universeId` 가 범위 축의 정본임을 정착.
- **`conversation.md`** — `Session` 의 도메인 축.
- **ADR [0087](0087-tenancy-model-universe-over-sources.md) 부분 개정** — D1 의 4층이 3층이 되고,
  D2 의 `UniverseAccess` 와 접근 검사 지점이 폐기되며, §1.1 의 축 표와 §3.2 의 분리 근거가 정정된다.
  **0087 의 나머지는 그대로 산다** — Universe / SourceBinding / Source 세 층, D9(요청 단위 우회로
  없음), D10(binding 집합이 Universe 의 정체), §3.3(binding 을 FK 로 눕히지 않음), §3.4(이름).

### 받아들인 trade-off

- **접근 검사 지점이 다시 0개가 된다.** 0087 D2 는 이것을 *"D1 의 필수 동반물"* 이라 불렀다. 오늘
  그 검사가 막는 것이 없다는 실측(§1.4)에 근거해 걷지만, **요청이 universe 를 지목하는 표면이
  생기는 순간 다시 세워야 한다** — 그때는 사용자가 남의 Universe 를 부를 수 있게 되므로 동어반복이
  아니게 된다. 그 표면을 만드는 작업이 이 검사를 함께 짓는다.
- **회사 단위 무결성을 검증할 수 없다** (§3.2). 오늘 배포 형태(0087 D6 — 운영자가 층을 볼 일 없는
  N=1 축약)에서는 드러나지 않고, 고객사가 Universe 를 여럿 갖기 시작하면 저울에 다시 오른다.
- **되돌리는 비용**: 사용자 축을 되살려야 한다면 `quvi_user` 에서 도메인 문자열이 이미 사라진 뒤라
  distinct 백필의 원천이 없다. 복원 원천은 `quvi_setting.universe_id` 가 되고, 그것이 회사와
  일치하지 않는 배포에서는 사람이 손으로 채워야 한다.

---

## 5. 의도된 비대칭 / 예외

- **`ColumnLabel` 계열만 `universe_id` 가 nullable 이다.** 다른 모든 표는 NOT NULL 인데 여기만 null 을
  허용한다. **이유: 이 표에서 null 은 "아직 안 정해짐"이 아니라 "전역"이라는 값이다**(D6). NOT NULL 로
  조이면 전역 기본 라벨이 사라진다. 조회가 전역 → Universe 순으로 덮는 2단 구조도 그 때문에 남는다.
- **자원 범위 검사가 없다.** 시스템 능력(`User.role`)은 진입점마다 검사하는데 자원 범위는 아무도
  검사하지 않는다. **이유: 검사할 자유도가 없다** — 질의가 쓰는 Universe 는 요청이 지목하는 값이
  아니라 그 사용자의 `Setting` 에서 시스템이 유도하는 값이라, 사용자가 부를 수 없는 것을 막는
  검사가 된다(§1.4). 자유도가 생기면(요청이 universe 를 지목) 그때 검사가 의미를 갖는다.
- **`commonSettingId` 모드에서는 가시성이 배포 전역이 된다.** `SettingService.loadSetting:75-78` 이
  common setting 을 먼저 반환하므로 그 모드에서는 모든 사용자가 Setting 하나 = Universe 하나를
  공유하고, D3 하에서 전원이 서로를 본다. **이유: 그 모드의 정의가 "모두가 같은 설정을 쓴다" 라서**
  범위 격리를 요구하는 것이 모드의 취지와 모순이다. per-user 모드에서만 격리가 관측된다.

## Appendix

### Changelog
- **2026-08-17** — 신규 작성. A-P2b 랜딩 뒤 `domainName` 의 잔존을 조사하다 0087 §1.1·§3.2 의 전제가
  깨진 것을 확인하고(`ColumnLabelService:61`·`:383`, `auth_and_roles.md` I5 의 이유절, 산출물 3표의
  조회 형태), domain 축을 Universe 로 통일하고 Tenant 층을 폐기하기로 결정.
- **2026-08-17** — **`UniverseAccess` 도 폐기 대상에 넣었다** (아키텍트: *"setting.universe_id 랑
  역할이 겹치네"*). 초판은 그 표를 남긴 채 가시성을 거기 얹고 admin 에게 행을 부여하려 했는데,
  실측하니 (i) 행을 만드는 코드가 0건이고 (ii) guard 세 지점이 검사하는 universe 가 전부 그 사용자
  자신의 `Setting` 에서 유도된 값이라 동어반복이며 (iii) 매핑 엔드포인트조차 admin 이 자기 자신에게
  거는 것이라 남의 Universe 를 부를 경로가 없다. 결정적으로 **0087 D9/D10 하에서 C2 는 Universe
  하나가 소스를 여럿 갖는 것**이라 사용자↔Universe 가 N:M 이 되는 경우가 오지 않는다 —
  `UniverseAccess` 의 N:M 은 쓰일 자리가 설계상 없다. Tenant 를 폐기한 것과 같은 기준을 적용했다.
  딸린 정정: D2·D3 재작성 · 초판 D4(admin 행 부여)·D8(grant writer) 삭제 · §5 에 "검사 없음" 비대칭
  신설 · 백필을 `user_id` 경유로(D4) · D7(라벨 복제) 신설.
