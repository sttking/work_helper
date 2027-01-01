# 0087. tenancy 모델 — db_connection 이 겸하던 세 역할을 Tenant/Universe/SourceBinding/Source 로 가른다 — Decision Record

> Date: 2026-08-14
> 영향 도메인: sl_version(§2·I3·I7·I8·§5·§6), auth_and_roles(§2·I1 범위 명확화), knowledge_storage(I29·세대 축),
>   knowledge, semantic_layer, federation, rls, conversation, db_connection, gold_digging,
>   test_infrastructure, deployment
> 관계: federation 구축의 연결·소속 축(D3-1·D3-1.1)을 소유해 가져간다. ADR [0086](0086-ek-membership-as-a-modeled-relation.md) 이 EK 에서
>   내린 *"관계를 관계로 다룬다"* 판정을 연결 축에 적용. ADR [0005](0005-federation-execution-model.md) 가 세운
>   federation 실행 모델의 **선행 층**.

## 1. 맥락 / Context

`DbConnection` 은 한 행으로 **세 가지 다른 일**을 해 왔다:

```
DbConnection ─┬─ host/port/user/pw/dialect            물리 접속
              ├─ LayerVersion·EK checkpoint 의 anchor  의미·버전
              └─ 사실상의 격리 단위                     소유·범위
```

이 겸직은 **연결이 주체당 하나였기 때문에 공짜였다.** 셋이 항상 1:1:1 이면 구분할 필요가 없다.

그리고 그 겸직은 문서에도 코드에도 자국을 남겼다. `sl_version.md` 는 어휘 정의부터
*"DbConnection: … SL Version 의 격리 단위"* 라고 적었고, `WorkspaceInitializer` 의 javadoc 은
*"per-tenant 코드 매핑"* 이라 쓴 뒤 실제로는 per-dbConnection 으로 동작한다 — **코드가 이미
db_connection 을 tenant 라고 부르고 있었다.**

### 1.1 격리 축이 둘인데 서로 만나지 않는다

| 축 | 실체 | 무엇을 격리 |
|---|---|---|
| `User.domainName` | **plain `String` 컬럼** — Domain entity 없음, 멤버십 테이블 없음 | admin 의 User 조회 범위 |
| `Setting.dbConnection` | **단일 `@ManyToOne`** | SL 버전·의미 모델·EK·데이터 |

`sl_version.md` §5 가 이 분열을 그대로 서술한다 — *"SL 관리 대상은 dbConnection, 그 외는 domain"*.
`User.role` 도 글로벌 String 하나라 **범위별 역할이라는 개념이 없다.**

### 1.2 1:1 이 깨졌다

2026-08-14 에 **C2(메인 DB ⋈ 메인 DB)를 만들기로 확정**했다. 한 주체가 연결을 둘 이상 갖는다는 뜻이고,
그 순간 위 겸직이 공짜가 아니게 된다. 구동 use case 는 한 계정이 운영 DB(Cloud SQL/PostgreSQL)와
분석 DB(BigQuery)를 **상보적으로** 동시에 보유하는 형태다.

**이것이 이 결정의 방아쇠이지, SaaS 전환이 아니다.** `others/msp-channel-thesis.md` 는 오퍼 타입(SaaS /
Managed App / BYOC)이 **미정**이라고 명시하고 데모가 그 결정을 미리 좁히지 말라고 적어 두었다.
tenancy 모델의 근거를 SaaS 에 두면 오퍼 타입이 다르게 정해질 때 근거가 증발한다 — 근거는 C2 하나로 충분하다.
온프레미스 단일 고객이어도 계정 하나가 운영 DB + 분석 DB 를 동시에 보면 같은 문제가 그대로 난다.

### 1.3 같은 anchor 에 버전 모델이 셋 걸려 있다

| | 단위 | 의미론 |
|---|---|---|
| `LayerVersion` | `UNIQUE(db_connection_id, branch_name, version)` | branch · PR · 부분 merge · conflict |
| EK 세대 `seq` | db_connection 단위 단조 카운터 | 노드 freshness 대조 |
| EK commit checkpoint (`knowledge_storage.md` I29) | db_connection | commit · diff · forward revert (branch 없음) |

SL 과 EK 는 **서로 다른 버전 모델 둘**인데, 오늘 우연히 같은 좌표를 공유한다.

### 1.4 두 번, 경계에서 밀려났는데 두 번 다 국소 예외로 때웠다

- **blob 은 이미 db_connection 을 탈출했다.** content-addressed store 의 GC 판정이
  *"db_connection 을 가로질러 전역"* 이다 — 주소가 내용이라 같은 내용은 어느 도메인에서 올라와도 한
  객체이고, 도메인 단위 회수는 살아있는 정본을 지운다. `knowledge_storage.md` 가 이것을 **EK 의 유일한 예외**로
  명시한다.
- **자격증명만 든 연결이 이미 하나 있다.** `EkFileSource` — 외부 파일 소스(s3/fs) 접속 정보로,
  *"자격증명은 origin 마다 복제되지 않고 연결에 한 번 산다"*. 버전 anchor 를 안 짊어진 순수 연결이다.
  ADR [0036](0036-ek-storage-destination-per-dbconn-config.md) 의 custody destination config 가
  [0037](0037-ek-custody-textstore-floor-and-source-connections.md) 에서 폐기되며 fetch source 로 용도
  전환된 결과 — **우연히 만들어진 올바른 모양**이다.

### 1.5 spec 이 이미 분리를 주장하고 있다

`sl_version.md` §5:

> DbConnection 은 SL Version 격리 단위지만 **자체적으로는 versioned 가 아니다** — 물리 DB 연결
> 정보(host/port/credential)는 비즈니스 의도에 종속되는 SL 정의와 **다른 lifecycle**.

**물리와 의미가 다른 것이라는 주장은 이미 문서에 있다.** 오늘 1:1 이라 표현할 필요가 없었을 뿐이다.
이 결정은 새 개념 도입이 아니라 **이미 선언된 분리를 표현으로 승격**시키는 것이다.

## 2. 결정 / Decision

### D1. 자원 축을 4층으로 가른다

```
Tenant                  격리 경계 — 사용자 디렉터리 · admin 조회 범위
  └ Universe            ★ 버전 anchor · 이름공간 루트 · 의미 모델 소유
      └ SourceBinding   ★ alias 를 payload 로 갖는 관계. 이 행들의 집합이 Universe 의 정체다 (D10)
          └ Source        자격증명 + 엔드포인트뿐. kind = db | file
```

각 층이 흡수하는 것:

| 층 | 오늘 이걸 하던 것 | 얻는 것 |
|---|---|---|
| **Tenant** | `User.domainName` | 사용자 격리가 실체를 갖는다. 한 사람이 N Tenant 가능 |
| **Universe** | `db_connection` 의 **의미** 역할 | SL·EK 버전이 여기 매달린다 |
| **SourceBinding** | 없음 | Universe 의 정체 + alias + 접근 검사 지점 |
| **Source** | `DbConnection` 의 접속 절반 · `EkFileSource` 전체 | **물리만** 남는다 |

**`kind` 은 방향이 다르다 — 담긴 것이 같다고 같은 종류가 아니다.** 둘 다 자격증명+엔드포인트라
한 층으로 묶이지만, 시스템과의 관계는 반대다:

```
kind=db     시스템 ──SQL──▶ 소스     질의를 보내는 대상
kind=file   시스템 ◀──파일── 소스     자료를 끌어오는 원천
```

**파일 소스에는 질의를 보내지 않는다.** 그 자료가 질의되는 것은 Universe 의 DuckDB 로 변환된
뒤이고, 그 DuckDB 는 Source 도 binding 도 아니다(`attachment_table.md` I20 — DbConnection 으로
등록하지 않는다). 그래서 alias 를 참조하는 것은 `kind=db` 쪽뿐이고, D10 의 불변도 거기에만 걸린다.

### D2. 신원 축은 직교로 둔다 — `auth_and_roles.md` I1 을 건드리지 않는다

```
Principal ──[UniverseAccess]── Universe
```

**두 종류의 권한을 구분한다:**

| | quvi 대응 | 처리 |
|---|---|---|
| **시스템 능력** — 무슨 종류의 조작을 할 수 있나 | `master` / `admin` / `customer` (User CRUD·API key·NL2SQL) | **I1 그대로 유지** |
| **자원 범위** — 어느 데이터에 닿나 | `UniverseAccess` | 신설 |

`UniverseAccess` 는 **초판에서 이진(닿는다 / 안 닿는다)** 이다. 접근마다 role 을 두지 않는다 — 두는 순간
I1 이 피하려던 grant 행렬이 뒷문으로 들어온다.

**이 관계를 `Membership` 이라 부르지 않는다.** 사람이 조직에 *속한다*는 어휘는 (i) 소속에 딸린 role
계층을 함의해 바로 위 문단이 막으려는 것을 이름이 도로 부르고, (ii) 이 repo 에서 "membership" 은
이미 EK 의 origin↔digest·digest↔KU **구성** 관계를 가리킨다(ADR 0086 · `quvi_ek_digest_origin` 계열).
Universe 는 소속처가 아니라 **소스 집합**이고 여기서 정하는 것은 닿느냐 아니냐뿐이므로 이름도 그렇게
둔다. Tenant 축(사람↔고객사)은 반대로 소속이 맞는 말이라 그쪽은 membership 어휘를 써도 된다.

**질의 실행 전 접근 검사 지점을 신설한다 (현재 0개).** 이건 옵션이 아니라 D1 의 필수 동반물이다.

### D3. 가운데 층의 이름은 `Universe` 다

`Workspace` 를 쓰지 않는다. 근거는 §3.4.

### D4. SourceBinding 은 payload 를 가진 단일 폴리모픽 관계다

```
quvi_universe_source(universe_id, source_kind, source_id, alias, ...)
  UNIQUE(universe_id, alias)
```

- **`alias` 는 (universe, source) *쌍*의 속성**이라 어느 한쪽에 둘 수 없다. 같은 물리 소스가 두
  Universe 에 다른 이름으로 들어간다.
- **종류별로 테이블을 나누지 않는다.** alias 유일성이 종류를 가로질러 Universe 단위여야 하는데
  (`erp` 가 db 소스이면서 file 소스일 수 없다), 테이블이 갈리면 강제할 자리가 없다.
- 소스 참조는 `(source_kind, source_id)` 폴리모픽이다. 통합 `Source` 테이블을 만들지 **않는다** — §5 참조.
- **행의 존재는 불변, `alias` 는 가변** — D10.

### D5. 버전 anchor 를 Universe 로 옮긴다

`LayerVersion.db_connection_id` → `universe_id`. EK commit checkpoint·세대 `seq` 도 같다.

**이 ADR 이 결정하지 않는 것**: SL 버전 모델과 EK 버전 모델이 새 anchor 위에서 **수렴하는지 따로 사는지**.
둘은 의미론이 다르고(SL 은 branch·PR, EK 는 branch 없는 commit·forward revert), 오늘 같은 좌표를 쓰는 건
우연이다. 이 축은 ADR [0088](0088-version-models-three-timelines-two.md) 이 닫는다.

### D6. N=1 로 무의식적으로 축약된다 — air-gap 필수 조건

부트스트랩이 Tenant 1 + Universe 1 + Binding 1 을 자동 생성한다. **온프레미스 운영자는 이 층들을 볼 일이
없다.** 기존 `DbConnection` 하나당 Universe 하나로 사상하면 **버전 anchor 가 오늘과 같은 좌표에 앉아
마이그레이션 직후 동작이 동일하다.**

### D7. 4단계로 짓는다 — 불가역 지점은 하나뿐

| | 무엇 | 성격 |
|---|---|---|
| **P0** | Universe · SourceBinding 테이블 + 1:1 백필 | **동작 변화 0.** 순수 추가 — 되돌릴 수 있다 |
| **P1** | Tenant · `UniverseAccess` + `domainName`→`tenant_id` + **접근 검사 지점 신설** | 추가 |
| **P2** | **버전 anchor 이전** — LayerVersion · EK checkpoint · EK `seq` → `universe_id` | ⚠️ **불가역.** P0 덕에 순수 ID 재사상 |
| **P3** | 소스 N 개짜리 Universe **생성** 허용 = **C2 켜짐**. alias 이름공간 · RLS fail-closed 합성 · 계획 층 | 기능 |

**P0 이 먼저인 이유가 P2 다** — 1:1 사상을 먼저 만들어 두면 불가역 단계가 기계적 ID 재사상으로 줄어든다.

### D8. 안 가져오는 것

- **객체 단위 GRANT 행렬** (Snowflake·UC) — I1 의 "단일 권한 경계" 보증을 내준다
- **role 위계 DDL · `USE ROLE` 명시 활성화** (Snowflake) — NL2SQL agent 가 어느 role 로 실행할지 추론할 수 없다
- **테넌트 경계 = 조인 경계** (Snowflake account) — quvi 제품 전체가 소스를 가로지르는 조인이다
- **별도 catalog 객체** (UC) — binding 의 alias 가 그 역할을 겸한다
- **중첩** (GitHub nested team · Notion 중첩 페이지 상속·오버라이드) — 권한 트리는 결국 grant 행렬이다.
  컨테이너 트리는 평평하다 (Tenant → Universe, 중첩 없음)
- **personal space** (GitHub·Notion) — `auth_and_roles.md` I3 이 self-signup 없는 master-관리 계정만
  다룬다고 못 박아서 노는 층이 된다. N=1 축약은 D6 이 담당한다

### D9. C2 로 가는 경로는 하나다 — 요청 단위 우회로를 만들지 않는다

**질의는 언제나 Universe 를 지목하고, 그 Universe 의 SourceBinding 집합이 소스를 정한다.**
요청마다 소스 목록을 실어 보내는 일회성 경로를 두지 않는다.

우회로가 매력적으로 보이는 이유는 P0~P2 없이 C2 를 먼저 보여줄 수 있다는 것인데, 세 가지가 걸린다.

1. **D10 과 정면으로 충돌한다.** D10 은 *소스 집합이 곧 Universe 의 정체*라고 정했다. 요청마다
   집합이 달라지는 경로는 그 집합이 anchor 가 아닌 축을 하나 더 만든다. 두 축이 공존하면
   의미 모델·버전·RLS 가 **어디 매달리는지가 경로마다 다르다** — 이 ADR 이 없애려던 겸직이
   경로 축으로 되살아난다.
2. **같은 기능의 구현이 둘이 된다.** 우회로는 지워질 때까지 유지비를 내고, 두 경로가 갈라지면
   *어느 쪽에서 났는지*가 모든 버그의 첫 질문이 된다.
3. **"묻히지 않게 명시한다"는 유인을 못 없앤다.** 우회로가 통과하면 P0~P2 를 미룰 이유가 실제로
   생긴다. 문서에 적어 두는 것은 그 유인에 대응하는 수단이 아니다.

**대가는 명확하다 — C2 를 보이려면 P0~P3 이 먼저 랜딩해야 한다.** 이 ADR 은 그 대가를 받는다.

### D10. SourceBinding 집합은 버전의 *기준*이지 버전의 *대상*이 아니다

Universe 의 정체는 그 안의 SourceBinding **행들의 집합**이다. 따라서:

- **행의 존재는 불변** — 생성 후 INSERT/DELETE 금지. 소스 구성을 바꾼다는 것은 **다른 Universe** 를
  만드는 것이지 이 Universe 에 commit 을 쌓는 것이 아니다.
- **행의 `alias` 는 가변이고 버전 대상** — 모든 모델 참조가 alias 에 걸리므로 rename 은 commit 이고
  diff 에 보여야 한다. 이름은 정체가 아니라 내용이다.

선행 검토는 선택지를 둘로 폈다 — 소속을 (a) 버전 데이터로 넣거나 (b) 버전 밖 설정으로 두거나.
**둘 다 기각한다.** 양쪽 다 *소속이 내용이다* 를 전제하는데, 소속은 anchor 다.

**왜 이쪽인가**

1. **dangling 을 추적하는 대신 소멸시킨다.** (a) 의 유일한 근거가 *"소스를 빼면 그것을 참조하던 모델·
   조인·RLS 가 전부 dangling 이 되는데 (b) 면 그 사건이 이력에 없다"* 였다. 뺄 수 없으면 그 사건 자체가
   없다. 이력에 남기는 것보다 강한 처리다.
2. **`sl_version.md` §6 과 싸우지 않는다.** (b) 의 유일한 장점을 대가 없이 가진다.
3. **셋 중 가장 싸다.** (a) 는 `quvi_universe_source` 를 SL 의 fork·diff·merge 기계에 편입시켜
   `SlVersionDataCopyService` · `SlVersionDiffService` · `SlVersionDiffApplyService` ·
   `SlVersionDeletionService` · `SlExportImportService` 다섯이 이 테이블을 알아야 한다. D10 은
   **쓰기 경로 불변식 하나**이고 D4 의 테이블 모양이 그대로 산다.
4. **`sl_version.md` I7 이 오히려 단순해진다.** 소스가 나중에 *합류*하는 경우가 없으므로 *"생성 =
   active main 생성, 단일 트랜잭션"* 은 주어만 Universe 로 갈면 되고 소스 개수와 무관하다. D10 이
   아니었다면 "합류하는 두 번째 Source 는 main 을 만들면 안 된다"는 분기를 쓰기 경로에 새로 넣어야 했다.

**대가는 하나다 — "Universe 를 키운다" 가 표현 불가능하다.** 소스를 늘리려면 fork(SL 본체 복사)이고,
이후 두 갈래는 자동으로 합쳐지지 않는다. 단 **이 비용은 D10 이 새로 만드는 것이 아니다**: `sl_version.md`
§5 가 이미 anchor 를 넘는 공유를 export/import 하나로 정해 두었고 그것도 의도적이다(*"자동 공유는 변경
영향 추적 불가"*). D10 은 없던 결핍을 만드는 것이 아니라 이미 내린 결정을 하중받게 한다.

**조합 폭발은 일어나지 않는다.** 질의가 건드리는 소스 집합이 Universe 의 소스 집합과 일치할 필요가
없다 — 소스 4개짜리 Universe 가 그중 2개만 쓰는 질의를 그대로 서비스한다. 여러 부분집합을 각각
Universe 로 만들 이유는 부분집합마다 *다른 의미 모델*을 원할 때뿐이고, 그건 실제로 다른 Universe 다.

**소스 집합에 UNIQUE 를 걸지 않는다.** 불변이지 *유일*이 아니다 — 같은 두 소스 위에 서로 다른 모델링이
따로 앉을 수 있어야 한다(팀별 · 모델링 세대별 fork). 같은 파일을 담은 repository 둘이 정상인 것과 같다.

## 3. 근거 / Why

### 3.1 조합은 **판단**이지 물리적 사실이 아니다 — 그래서 유비 대상이 갈린다

| | 단위가 어디서 오나 |
|---|---|
| **Snowflake / Databricks** | 물리에서 유도. foreign catalog 는 원격 DB 하나를 비추고, 플랫폼이 스키마 정의를 소스와 **동기화해 유지**한다. 사람은 등록만 하고 구조는 따라온다 |
| **GitHub / Notion** | 사람이 정한다. repo 도 team 도 teamspace 도 물리적 사실이 아니다 |

**quvi 의 Universe 는 두 번째다.** 어느 소스들이 한 의미 모델을 공유해야 하는지는 소스를 아무리
introspect 해도 안 나온다 — 상보적 연결(운영+분석)은 합쳐져야 하고 복제 연결(prod/staging)은 갈라져야
하는데, 그 구분은 사람만 안다. 통합하면 `SELECT * FROM orders` 가 모호해지는 쪽과 통합해야 답이 나오는
쪽이 물리적으로 구별되지 않는다.

따름:

1. **binding 은 명시적 사람의 행위**여야 한다 → 1급 관계여야 할 근거가 alias 보관 말고 하나 더.
2. **소스에서 스키마를 동기화하는 것이 모델이 아니다.** UC 는 동기화가 기능인데, quvi 는 원시 스키마와
   **갈라지는 것**이 제품 가치다 (`msp-channel-thesis.md` §3.2 — 핵심 가치가 운영자가 쓰는 description).
3. **alias 는 물리 이름의 거울이 아니라 명명 선택이다.**

그래서 **조합·권한 축은 GitHub/Notion 형, 이름공간 기계만 Databricks 형**이다. Snowflake 는 사실상
안 쓴다(D8).

### 3.2 왜 Tenant 와 Universe 를 합치지 않나

합치면 *"부서별로 의미 모델을 나눴더니 사용자 목록도 갈렸다"* 가 된다. 사용자 격리와 의미 단위는 다른
경계고, **오늘도 `domainName`(사용자) / `db_connection`(데이터)으로 이미 갈려 있다** — 합치는 것이 후퇴다.

### 3.3 왜 binding 을 Source 의 FK 로 눕히지 않나

세 가지가 동시에 깨진다:

1. **같은 소스가 두 Universe 에 못 들어간다.** FK 는 1:N 인데 필요한 건 N:M 이다 (§3.1 의 복제 vs 상보).
2. **alias 가 살 곳이 없다** (D4).
3. **ADR [0086](0086-ek-membership-as-a-modeled-relation.md) 이 오늘 같은 판정을 내렸다** — *"엣지가 1급
   객체가 아니면 다르게 쓰는 것 자체가 표현 불가능"*. EK membership 에서 내린 판정을 연결 축에서 뒤집을
   근거가 없다. **같은 실수의 두 번째 사례다.**

0086 이 일반형까지 적어 두었다 — 관계는 *한 번 주장하고 아무도 다시 주장하지 않아서* 낡고(stale),
*몇 개 타입으로 접히면 접은 만큼 잃는다*(lossy). `Setting.dbConnection` 단일 FK 는 그 둘을 다 앓는다.

### 3.4 왜 `Workspace` 가 아니라 `Universe` 인가

`Workspace` 는 업계 표준어라 설명이 필요 없다는 장점이 있으나 두 하자가 있다:

- **Databricks 에서 workspace 는 UI·컴퓨트 환경**이고 거버넌스 이름공간은 metastore 다. quvi 의 이 층은
  metastore 쪽이라 **오독을 부른다.** "작업 공간" 냄새가 나는 것이 우연이 아니다 — 그건 사람이 앉는
  자리 이름이지 자산 이름이 아니다.
- **싸 보인다.** Slack·Notion workspace 는 수시로 만드는 물건인데, 이 층은 큐레이션된 의미 모델을 소유한
  무거운 자산이다 (§3.5).

`Universe` 는 SAP BusinessObjects 에서 *여러 데이터 소스 위에 얹은 큐레이션된 의미 계층*을 가리키던
말이고, 그 안에 dimension·measure 객체가 산다 — quvi 의 `SemanticModel`·`SemanticElement` 와 같은 자리다.
**이름만 빌리는 게 아니라 구조가 같고**, `Source` 와도 짝이 맞는다(universe 는 source 들 위에 세워진다).
현대 도구와 충돌 없음(Looker=model/explore, Cube=data model, dbt=project), 코드 충돌 0.

버린 후보: `Catalog`(DB 사람에게 catalog=database 라 "카탈로그가 소스 셋을 담는다"가 거꾸로 읽힌다) ·
`Project`(BigQuery 에 실물 project 가 있어 한 화면에 두 뜻이 뜬다) · `Domain`(오늘 tenant 를
뜻해서 마이그레이션 중 의미가 뒤집힌다) · `Scope`(`ExportScope` 등 7파일 충돌).

비용은 **처음 보는 사람에게 설명이 한 번 필요하다**는 것인데, 그 설명이 *"작업 공간이 아니라 의미
계층"* 이라 **어차피 해야 했던 설명**이다. `Workspace` 였으면 오해를 안 고쳐준 채로 지나갔다.

### 3.5 Universe 는 모양이 GitHub 인데 비용은 Databricks 다

repo·page 는 수시로 만드는 물건이지만 Universe 는 큐레이션된 의미 모델을 소유한다 —
`msp-channel-thesis.md` 가 *"순수 SaaS 관점에서는 전부 온보딩 마찰"* 이라 부른 그 무게다.

**설계 함의: 싼 연산이 없다.** D10 이 binding 추가를 없애므로 **조합 연산은 Universe 생성 하나**이고
그것은 무거운 쪽이다. 따라서 **소스 집합은 의미 모델 투자를 시작하기 전에 정해져야 한다** — 나중에
늘리면 fork 라서 이력이 갈라진다. 이것이 D10 이 지불하는 값의 실물 형태이고, 온보딩 UX 가 여기서
받아야 한다. "Universe 를 자유롭게 판다" 전제로 UX 를 만들면 안 된다.

### 3.6 왜 P0 을 순수 추가로 설계했나

`dbConnectionId` 는 169개 java 파일에 걸려 있고, 연결 단위로 매달린 entity 가 15개다(코드매핑 · EK 계열
10개 · SqlTest · SqlNovelty · Setting · TestRun). 이 폭에서 **불가역 단계를 하나로 줄이는 것**이 유일하게
통제 가능한 형태다. P0 의 1:1 백필이 P2 를 "설계 변경"에서 "ID 재사상"으로 낮춘다.

이는 `CLAUDE.md` 의 *"실험적/접근 미결 기능은 revertable 하게 도입"* 원칙의 이 규모에서의 적용이다 —
스키마 변경이라 완전 revertable 은 불가능하지만, **불가역 표면을 최소 절단면으로 모으는 것**은 가능하다.

## 4. 함의 / Consequences

- **`sl_version.md`** — 가장 크게 바뀐다. §2 어휘의 *"DbConnection: SL Version 의 격리 단위"* → Universe.
  **I3**("DbConnection 당 활성 main 정확히 하나") · **I7**(DbConnection 생성 = active main 생성, 단일
  트랜잭션) · **I8**(카운터가 `(dbConnectionId, branchName)` 단위라는 근거 서술) · §5 격리 단위 조항 ·
  §5 공유 모델("같은 dbConnection 을 연결 + export/import") · §6 out-of-scope 가 전부 재서술 대상.
  **I7 은 주어만 갈면 된다** — D10 이 소스의 후발 합류를 없애서, *"Universe 생성 = active main 생성,
  단일 트랜잭션"* 이 소스 개수와 무관하게 성립한다. **§6 의 out-of-scope 는 넓어진다** — Source 뿐
  아니라 **SourceBinding 집합도 versioned 가 아니다**(D10). 단 `alias` 는 예외로 버전 대상이라 그
  단서를 §6 에 명시해야 한다.
- **`auth_and_roles.md`** — §2 에 Tenant·`UniverseAccess` 어휘 추가. **I1 은 유지**하되 *시스템 능력*의
  축임을 명확히 하고, 자원 범위 축이 `UniverseAccess` 임을 신설. I3 의 *"온프레미스 B2B … self-signup 없음"* 비대칭은
  그대로 유효하다(D8 의 personal space 배제 근거).
- **`knowledge_storage.md`** — **I29** 의 "db_connection 단위 commit checkpoint" → Universe 단위. 세대 `seq` 도
  같다. **content-addressed GC 의 전역성은 그대로 둔다** (§5).
- **`db_connection.md`** — `DbConnection` 이 Source(kind=db) 임을 정착. 버전·의미 역할이 빠진다.
- **`knowledge.md`** — `EkFileSource` 가 Source(kind=file) 임을 정착. **시스템은 이 소스에
  질의를 보내지 않는다 — 파일을 끌어올 뿐이다**(D1 의 방향 비대칭). 질의되는 것은 그 파일이 변환된
  Universe 의 DuckDB 이고, 그것은 Source 도 binding 도 아니다(`attachment_table.md` I20).
- **`federation.md`** — ~~alias 이름공간이 소스 간 이름 충돌의 답임을 정착.~~
  **정정 (2026-08-16, ADR [0089](0089-federated-query-agent-authored-per-source-extraction.md) D3)**:
  federation 적재명은 alias 가 아니라 **의미 모델 이름**에서 유도되고, 충돌은 모델명의 version 내
  유일성이 막는다. `alias` 는 binding 의 이름(운영자·admin 표면)으로 남는다 — D4 의
  `UNIQUE(universe_id, alias)` 는 그대로다. 나머지 federation 축(dialect 소유권·계획 층·정확도
  기대치)은 이 ADR 밖이다.
- **`access_shaping.md`** — Universe 가 소스 여럿을 품으면 RLS 합성이 **fail-closed** 여야 한다. 현행은 단일 연결
  컨텍스트라 연결 횡단 시 fail-open(조용한 누출)이다. 합성 방식 자체는 `federation.md` I16(추출마다 적용·fail-closed)이 가져갔다.
- **`conversation.md`** — 질의가 어느 Universe 로 가는지의 결정·귀속. `Session`/`Workflow` 가 연결이
  아니라 Universe 를 기록한다. 결정 방식은 `Setting` 이 Universe 하나를 들고 trace 는 user 단위라는 데서 유도된다 — `Session`/`Workflow` 에 컬럼을 늘리지 않는다.
- **`semantic_layer.md`** — `DbConnection.deployedVersionId` 및 §5 의 격리 단위 서술이 Universe 로.
- **`gold_digger.md` · `test_infrastructure.md`** — `SqlTest` 의 유일성 키가 `(연결, 질문)` 에서 Universe
  기반으로 재-anchor 된다. **한 Universe 에 이종 dialect 가 묶이면 같은 질문이 dialect 마다 다른 정답을
  가져 "한 질문 = N 정답" 이 되므로, 단순 재-key 가 아니라 술어 완화가 필요하다.** 그 완화의 형태는
  단순 re-anchor 로 끝난다 — D10 이 소스 합류를 금지해 "한 질문 = N 정답" 이 성립하지 않으므로 술어 완화는 불필요하다.
- **`deployment.md`** — 부트스트랩의 Tenant/Universe 자동 생성(D6). 연결 풀 수명은 현행 유지(`deployment.md` 산정 한 줄).
- **Liquibase** — P0~P2 각각 별도 changeset. 식별자 규약(`{접두}_{테이블}_{컬럼}`, 63자) 통과 확인:
  `uq_quvi_universe_source_universe_id_alias`(41) · `uq_quvi_layer_version_universe_id_branch_name_version`(53) ·
  `idx_quvi_universe_source_source_kind_source_id`(46). 신규 FK 는 `onDelete` 없음 + `context="with-fk"`,
  부모 삭제 시 자식 정리는 app 이 명시 구현.
- **연결·소속 축** — D3-1 은 D1~D9 가, **D3-1.1 은 D10 이** 가져간다(D10 은 그 칸의 선택지 둘을
  다 기각하고 전제를 뒤집어 닫는다). SL·EK 버전 모델 수렴은 ADR 0088 이 가져갔다.
- **코드 정리** — `WorkspaceInitializer` 는 실제로 코드매핑 eager-load 이고 javadoc 이 *"per-tenant"* 라
  적혀 있다. 이름과 하는 일이 어긋나 있으므로 개명(`CodeMappingWarmup` 류). `attachment_table.md:232` 의
  *"별도 DbConnection/workspace 로 등록"* 산문도 새 정의에 맞춘다.

## 5. 의도된 비대칭 / 예외

- **통합 `Source` 테이블을 만들지 않는다.** 개념적으로는 Source 가 한 종류인데, 실제로는 `DbConnection` ·
  `EkFileSource` 두 테이블이 남고 binding 이 `(source_kind, source_id)` 로 가리킨다. 코드만 보면
  "왜 안 합쳤나"로 보인다. **이유: 합치면 P0 이 169개 파일을 건드리는 작업이 되어 순수 추가라는 성질을
  잃는다** — 그것이 P2 를 기계적 재사상으로 낮추는 유일한 장치다(§3.6). 참조무결성이 app 소유라
  (`CLAUDE.md`) 폴리모픽 참조 자체는 규약 위반이 아니다. 통합은 P0~P2 가 정착한 뒤의 별개 결정이다.
- **content-addressed blob 의 GC 판정은 Universe 로 안 옮긴다 — 전역 그대로다.** 주소가 내용이라 같은
  내용은 어느 Universe 에서 올라와도 한 객체이고, Universe 단위 회수는 살아있는 정본을 지운다. EK 의 다른
  모든 축이 Universe 격리인데 회수만 전역인 비대칭은 `knowledge_storage.md` 가 이미 명시한 것을 승계하는 것이다.
- **`UniverseAccess` 에 role 이 없다.** GitHub 은 repo 마다 role 을 주는데 여기서는 이진이다. **이유: I1 의
  단일 권한 경계 보증을 지키기 위해서다**(D2). 범위별 role 요구가 실물로 확인되면 그때 별개 결정으로 연다.
- **Source 도, 어느 Source 들이 한 Universe 를 이루는가도 versioned 가 아니다.** SL 데이터는 전부
  versionId 에 속하는데(`sl_version.md` I1) 이 둘은 아니다. Source 쪽은 오늘 `DbConnection` 이 versioned
  가 아닌 것(§5)의 승계이고, 집합 쪽은 그것이 **버전의 기준이기 때문**이다(D10). **`alias` 만 예외로
  버전 대상**이라 같은 테이블의 한 컬럼이 나머지와 다른 규칙을 따른다 — 정체(행의 존재)와 내용(행의
  필드)이 한 행에 같이 살아서 생기는 비대칭이다.
- **C2 를 미리 보여줄 수단이 없다**(D9). 소스 목록을 요청에 실으면 P0~P2 없이도 조인이 도는데,
  그 경로를 안 만든다. 우회로가 없다는 것은 기능을 늦게 보인다는 뜻이고, 그 비용을 anchor 가
  하나라는 성질과 맞바꾼다.

## Appendix

### Changelog
- **2026-08-14** — 신규 작성. 연결·소속 축(D3-1·D3-1.1)을 소유해 가져오고, 4층 모델(Tenant/Universe/
  SourceBinding/Source) + 직교 신원 축 + 5단계 구축 순서를 결정. 용어는 `Workspace` 를 검토 후 `Universe`
  채택(§3.4).
- **2026-08-14** — **D10 추가** (아키텍트: *"버전관리의 대상이 아니라 버전의 기준"*). 초판은 소스 소속의
  버전 취급을 D3-1.1 칸에 열어둔 채였는데, 그 칸의 선택지 둘이 *소속은 내용이다* 를 공통
  전제로 깔고 있었다. 전제를 기각하고 SourceBinding 집합을 anchor 로 확정. 딸린 정정: D7 P3 문안(*"다중
  binding 허용"* → *"소스 N 개짜리 Universe 생성 허용"*) · §3.5 설계 함의(*"싼 연산은 binding 추가"* 는
  D10 하에서 거짓이라 뒤집음) · §4 의 I7 서술(합류 분기가 사라져 오히려 단순해진다) · §5 마지막 항목 ·
  소스 축에서 "멤버십" 어휘 제거(사람 축 `Membership` 과 충돌해서 — D1 트리·D1 표).
- **2026-08-15** — **D9 반전.** 초판의 D9 는 임박한 시연을 *요청 단위 소스 목록*이라는 일회성 경로로
  빼서 P0~P2 없이 C2 를 보이게 했고, 그 대가(같은 기능에 경로 둘)를 §5 에서 의도된 비대칭으로 받았다.
  뒤집는다 — **경로는 하나다.** 결정적이었던 것은 일정이 아니라 D10 이다: 소스 집합이 Universe 의
  정체라고 정해 놓고 요청마다 집합이 달라지는 경로를 함께 두면, 의미 모델·버전·RLS 가 무엇에 매달리는지가
  경로마다 갈려 이 ADR 이 없애려던 겸직이 경로 축으로 되살아난다. 딸린 정정: §5 마지막 항목(비대칭의
  내용이 *"경로가 둘"* 에서 *"미리 보여줄 수단이 없다"* 로 바뀜) · §3.4 `Project` 기각 근거에서 시연
  좌표 제거. **일정 근거는 이 ADR 에 남기지 않는다** — 특정 고객·시점은 결정이 서 있는 지반이 아니다.
- **2026-08-16** — **§4 가 "뒤에 남는다" 로 미뤄둔 포인터가 만료됐다.** 남겨 보낸 칸들이 각자
  좌표를 얻었다: **D3-5**→`federation.md` I16(추출마다 적용·fail-closed) · **D3-3·D3-4**→`Setting` 이
  Universe 하나를 들고 trace 는 user 단위라 유도(따라서 §4 가 예고한 *"`Session`/`Workflow` 가
  Universe 를 기록한다"* 는 **불필요해졌다** — 컬럼을 늘리지 않는다) · **D3-7**→현행 유지
  (`deployment.md` 산정 한 줄) · **D3-8**→**단순 re-anchor**(이 ADR 의 **D10** 이 소스 합류를 금지해
  §4 가 걱정한 *"한 질문 = N 정답"* 이 성립하지 않는다 — 술어 완화 불필요) · **D3-2.1**→키에 사용자
  바인딩이 없으므로 대행 사용자 상속. **결정 내용은 안 바뀐다** — D1~D10 은 그대로다.
- **2026-08-15** — **사람↔Universe 관계의 이름을 `Membership` → `UniverseAccess` 로 정정.** 초판의
  `Membership` 은 결정된 어휘가 아니라 GitHub·Slack 류 org 테넌시의 기본값이 흘러든 것이었고(§5 의
  *"GitHub 은 repo 마다 role 을 주는데"* 가 그 자국), 소속 어휘라서 D2 가 명시적으로 안 두기로 한 role
  계층을 이름이 도로 함의했다. 게다가 이 repo 의 "membership" 은 이미 EK 의 구성 관계를 가리켜(ADR 0086)
  같은 단어가 두 뜻을 진다 — 08-14 에 소스 축에서 "멤버십" 을 뺀 것도 같은 충돌이었는데, 그때는 사람 축을
  남기는 쪽으로 봉합했다. 이번엔 사람 축을 고친다. 딸린 정정: D2(기각 근거 문단 추가) · D7 P1 · §4
  `auth_and_roles.md` 개정 예고 · §5. **결정 내용은 안 바뀐다** — 이진이고 role 없음 그대로다.
- **2026-08-17** — **D1 의 Tenant 층과 D2 의 `UniverseAccess`·접근 검사 지점이 ADR
  [0092](0092-domain-axis-unified-into-universe.md) 로 폐기됐다.** 둘의 근거가 같은 전제에 걸려
  있었다: **사용자와 Universe 가 N:M 이 되는 경우.** 그 경우가 오지 않는다 — **D9/D10 하에서 C2 는
  Universe 하나가 소스를 여럿 갖는 것**이고, `quvi_setting` 의 `UNIQUE(user_id)` 가 사용자당 Universe
  하나를 이미 못박고 있다. 그래서 `UniverseAccess` 는 `Setting` 의 사본이 되고(백필이 실제로 거기서
  유도했다) guard 세 지점은 사용자 자신의 Setting 에서 유도한 값을 검사하는 동어반복이었다.
  덧붙여 §1.1 의 축 표가 `quvi_user` 한 행만 보고 그려진 것이라(실제로는 `domain_name` 을 든 11개
  표 중 넷이 데이터를 스코프한다) §3.2 의 *"이미 갈려 있다"* 도 거짓이다.
  **4층은 3층(Universe/SourceBinding/Source), 범위 축은 `Setting.universeId` 하나.**
  나머지는 그대로 유효하다 — D6 부트스트랩 · D8 안 가져오는 것 · D9 · D10 · §3.3 · §3.4.
- **2026-08-18** — **D6 의 "운영자는 이 층들을 볼 일이 없다" 를 뒤집는다. Universe 는 조립대에서만
  태어난다.** 부트스트랩이 연결 생성에 Universe 를 얹는 방식은 N=1 인 동안만 성립한다 — 명시적
  조립(소스를 골라 Universe 를 만든다)을 여는 순간 둘이 공존할 수 없기 때문이다. DbConnection 을 만들 때 Universe 가
  자동으로 서면, 그 DbConnection 을 포함해 조립한 두 번째 Universe 가 생기는 순간 **첫 번째는 아무도 안 쓰는데
  D10 때문에 키울 수도 없는 죽은 Universe**로 남는다. 그래서 `/universe` (조립 + 선택)를 세우고
  `/db`·`/origin-conn` 은 DbConnection·EkFileSource 카탈로그로 좁힌다. **D7 의 P3 는 이 화면의 소스 picker 를
  단일선택 → 다중선택으로 넓히는 일이 된다** — 화면을 그때 새로 짓지 않는다.
  딸린 정정: **D10 의 불변은 `kind=db` binding 에만 걸린다.** 근거가 dangling 인데 — 모델·조인·RLS 가
  alias 를 참조한다 — `FILE` binding 의 alias 를 참조하는 것은 없다. 그 행은 Universe 의 정체가 아니라
  **수집 정책**이고(어느 Universe 가 이 원천을 빨아들이나), 빼도 이미 수집된 origin 은 그 Universe 에
  남는다. 이 완화가 없으면 **이미 서 있는 Universe 는 EK 파일 원천을 영영 못 갖는다**(붙이려면 fork
  인데, fork 는 SL 본체를 복사할 뿐 원천을 안 옮긴다).
  `sl_version.md` I7 의 주어도 DbConnection 생성 → Universe 생성으로 바뀐다(D10 §4 가 예고한 그대로다).
