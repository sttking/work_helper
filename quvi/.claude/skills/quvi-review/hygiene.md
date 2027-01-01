# Hygiene checklists (Part 1)

Reviewer sub-agents read this file. Apply only the section of the axis you were given.

## Category Details & Project-Specific Checklists

Below lists focus on things that are **non-obvious or project-specific**. Do not restate generic best practices that any Java developer would know.

> **Note**: `[ArchUnit]` 표시 항목은 각 프로젝트의 `ArchitectureRulesTest`가 빌드 시 자동 검사합니다.
> - **quvi-data**: 12개 룰 (SqlTypes.JSON, Swagger, Controller→Repository, DriverManager, service DriverManager,
>   field @Autowired, @RestController, System.out/err, dbBrowse→SqlExecutor 위임, UTF-8 byte budget,
>   sqlast 무의존, fileextract 무의존)
>
> 해당 프로젝트에 ArchUnit 룰이 있는 항목은 리뷰 시 skip하세요. ArchUnit 미적용 항목만 AI 리뷰 대상입니다.

### 1. Security (`sec`)

**General (non-obvious)**
- Verify authorization checks exist at the correct layer (controller vs service) — missing auth on a new endpoint is a common omission
- Check that error responses don't leak internal details (stack traces, DB schema, internal paths)
- Look for SSRF vectors in user-supplied URLs passed to HTTP clients

**Project-specific**
- **Auth & Roles 의도 ground truth**: `docs/spec/auth_and_roles.md` 참조. 본 review는 그 spec의
  invariant·contract와 코드가 어긋나는지를 검증한다 (3 roles 권한 경계 / API Key REST CRUD 부재 /
  signing key 단일 소유 / customer 격리 단위 / master role immutable / SERVICE key impersonation /
  REST↔TUI 채널 분리).
- **Role enforcement check**: 새/수정 endpoint가 spec §4 endpoint 권한 매핑(I1)을 따르는지. `@PreAuthorize`
  또는 service 분기 중 어느 쪽이든 명시적이어야. master 전용 작업(User CRUD, SERVICE key 발급)이
  admin/customer에 노출되면 위반.
- **agent slash 명령 추가 시**: role 검증이 새 명령에도 적용되는지 확인 (응답은 wire 로 나간다).
  `SignedKeyVerifier` fallback 우회가 새로 추가되지 않았는지.
- **Container path exposure 등 일반 보안**: 아래 항목들은 spec과 별개로 항상 검증.
- **Container path exposure**: Internal paths (`/app/keys/`, container IPs) must never appear in API responses
- **Key files**: `quvi_llm_key.json`, `gemini_service_account.json` — ensure these are never logged, serialized to response, or included in error messages

### 2. Performance (`perf`)

**CRITICAL — Verify before flagging**:
Every performance finding MUST pass these checks before reporting. Failure to verify leads to false positives.
1. **Hot path check**: Is this code on a real-time user request path (NL2SQL query, chat, WebSocket)? Or is it admin-only / batch / rare operation? Admin CRUD on small tables is NOT a performance concern
2. **Cache check**: Before flagging "duplicate DB call" or "redundant load", trace the call chain to check for in-memory caches (`ConcurrentHashMap`, `computeIfAbsent`, service-level cache). A cached call costs nanoseconds, not a DB roundtrip
3. **Data volume check**: `findAll()` on a 50-row config/test table is NOT the same as on a million-row transaction table. Check the entity's actual usage context
4. **Necessity check**: For CLOB/large field fetches, verify whether the data is actually needed downstream. If the method reads and rewrites the CLOB content, a projection wouldn't help

Only flag performance issues that are **actually impactful** — not merely "theoretically suboptimal". Include the verification evidence in your finding (e.g., "This is called per-request on the NL2SQL hot path, with no caching layer above it").

**General (non-obvious)**
- Look for N+1 queries hidden behind `@ManyToOne(fetch=LAZY)` + loop access patterns
- Check for unnecessary `findAll()` or unbounded queries without pagination — but verify the table is large enough to matter and the code is on a hot path
- Identify blocking calls inside reactive/async flows

**Project-specific**
- **LLM call efficiency**: LLM calls are expensive and slow. Check for unnecessary re-invocations, missing caching of prompt results within a single workflow execution
- **WebSocket message handling**: quvi-data uses WebSocket for real-time NL2SQL. Verify message handlers don't perform blocking DB calls on the WebSocket thread
- **Long text fields (quvi-data)**: `quvi_text_store`로 분할된 long text를 **high-frequency** list 쿼리에서 메타데이터만 필요한데 본문까지 fetch하는지 확인. Admin CRUD가 본문을 읽고 다시 쓰는 경우는 정상
- **Caching layers**: quvi-data has multiple caching layers (`CodeMappingLoader.domainMappingCache`, `CodeMappingService.forwardCache/reversedCache`, etc.). Always check these before flagging "redundant" calls

### 3. Reliability (`rel`)

**General (non-obvious)**
- Check `@Transactional` boundaries — are they on the service method that actually needs atomicity, not on a read-only method? Note: quvi-data 의 Query Guard 서비스 등 독립 커밋이 필요한 곳에서는 `propagation = REQUIRES_NEW`가 의도된 패턴임 — 오탐 주의.
  - **`private` 메서드에 `@Transactional` 금지**: Spring 프록시는 내부 호출을 가로채지 못하므로 `private` 메서드의 `@Transactional`은 동작하지 않음. 이를 위반으로 보고하지 말 것
- Look for exception swallowing (`catch (Exception e) {}` or catch that only logs without re-throwing when the caller needs to know)
- Verify resource cleanup for streams, connections, HTTP clients

**Project-specific**
- **LLM failure handling**: LLM calls (Claude/GPT/Gemini/VLLM) can timeout, return malformed responses, or hit rate limits. Check for proper fallback/retry logic in agent nodes
- **WebSocket lifecycle**: Verify proper cleanup on disconnect — partial NL2SQL workflows should not leave orphaned state
- **Catch-log-rethrow with GlobalExceptionHandler (quvi-data)**: 서비스 메서드에서 `catch (Exception e) { log.error(...); throw new BusinessException(...); }` 패턴은 이중 로깅 유발 — catch 블록에서 한 번, `GlobalExceptionHandler`에서 한 번. 예외를 전파시키고 `GlobalExceptionHandler`에 위임할 것. **예외**: Agent executor 클래스(agent 대화 실행기, `AbstractToolCallingNode`, `AbstractLlmWorkflowNode`, WebSocket 핸들러)는 `GlobalExceptionHandler` 적용 범위 밖이므로 해당 컨텍스트의 예외 분류·로깅은 정상
- **무의미한 `catch (BusinessException e) { throw e; }` (quvi-data)**: `BusinessException`을 그대로 re-throw만 하는 catch 블록은 제거. `NodeService`, `WorkflowService`, `GenerationService`에서 체계적으로 발견됨
- **단순 서비스 메서드의 `catch (Exception e)` 남용**: JPA repository만 호출하는 메서드(`DataAccessException`)나 Jackson 직렬화(`JsonProcessingException`)에서는 구체적 예외 타입을 catch할 것. `catch (Exception e)`가 허용되는 경우: (a) async `CompletableFuture` 체인, (b) 다수 외부 시스템을 호출하는 메서드, (c) graceful degradation이 필요한 view controller
- **agent background execution**: 실행 중 executor 를 쥔 in-memory 맵(ConcurrentHashMap)에서 완료/에러/취소 시 executor가 반드시 제거되는지 확인. 서버 재시작 시 인메모리 상태 유실 + DB에 `running` 상태로 남는 워크플로우 처리 여부
- **DbProgressCallback transaction**: 비동기 스레드에서 `TransactionTemplate`으로 독립 커밋. DB 실패 시 이벤트 유실 가능성, 콜백 내 예외가 메인 워크플로우를 중단시키지 않는지 확인

### 4. Maintainability (`maint`)

**General (non-obvious)**
- Check method length — but **structure matters more than line count**:
  - Linear orchestration (sequential steps, no deep nesting) is acceptable even when long
  - Flag: deep nesting (3+ levels), multiple concerns mixed together, duplicated logic patterns
  - Declarative sequences (repeated similar calls like builder/registration chains) are fine regardless of length
- Look for boolean parameters that should be enums or separate methods
- Verify consistent error handling patterns within the same module

**Project-specific**
- **DB vendor independence (CRITICAL)**: This is the #1 maintainability concern
  - Native SQL queries must use ANSI SQL only (no vendor-specific syntax like Oracle `ROWNUM`, PostgreSQL `ILIKE`, `::` casts)
  - Watch for PostgreSQL-specific functions in JPQL (`string_agg`, `jsonb_*`, `::` casts)
- **Long text/binary 필드 매핑 (CRITICAL — quvi-data)**: 엔티티에 CLOB/TEXT/BLOB/JSON 컬럼 직접 매핑 금지. dialect별 null binding/projection 동작 차이로 호환성 위험.
  - `@JdbcTypeCode(SqlTypes.JSON)` 사용 금지 `[ArchUnit: noSqlTypesJsonUsage]` — PostgreSQL jsonb 전용
  - `@JdbcTypeCode(SqlTypes.LONG32VARCHAR)` 사용 금지 — ArchUnit 미적용, AI 리뷰 대상
  - 신규 long text/binary 필드는 **`quvi_text_store` 테이블 + `TextStoreService.write/read/deleteByEntity`로 분할 저장** (VARCHAR(4000) × seq). 바이너리는 base64 인코딩 후 동일 패턴
  - 엔티티에 long text 필드 자체를 두지 않음 — service 호출로 on-demand read
- **Entity conventions**: `@Getter @NoArgsConstructor(access=PROTECTED)`, builder on constructor. No `@Setter` on immutable entities
- **No Swagger annotations**: `@Tag`, `@Operation`, `@ApiResponse` etc. are forbidden `[ArchUnit: noSwaggerAnnotations]`
- **No field `@Autowired`**: Must use constructor injection via `@RequiredArgsConstructor` `[ArchUnit: noFieldInjectionWithAutowired]`
- **No inline FQCN**: Always declare imports at the top
- **한글 식별자 금지**: 메서드 이름·변수·상수 등 코드 식별자는 영문으로만. 한국어 의도는 `@DisplayName` 또는 주석으로 표현. **예외**: 실제 한국어 데이터 자체를 식별자에 인용하는 기존 패턴(예: `Matches증권`)은 별개로 허용
- **Response wrapper**: All API responses must use `SuccessResponse.success()` / `ErrorResponse.error()`
- **Exception pattern**: Use `BusinessException(ExceptionMessage.XXX)`, not raw `RuntimeException` or `ResponseStatusException`
- **Air-gap CDN check**: Any new frontend resource (JS/CSS) must be vendored locally, never CDN-referenced
  - quvi-web: `frontend/src/vendor/`
- **Schema changes via Liquibase**:
  - DDL 스냅샷(baseline)은 repo 에 커밋하지 않는다 — 설치 요청 때 `dump_ddl.py` 로 만든다
  - 스키마 변경은 Liquibase XML changeset으로만 작성 — 직접 SQL 실행 금지
  - 배포된 changeset 수정 금지 (checksum 검증으로 실패)
  - **`failOnError="false"` 금지** — 실패를 숨기면 환경별 schema drift 발생. 대신 `<preConditions onFail="MARK_RAN">` + 표준 exists 검사(`<sequenceExists>`, `<tableExists>`, `<columnExists>`, `<primaryKeyExists>`, `<foreignKeyConstraintExists>`, `<indexExists>`)로 멱등성 보장. v1.0.x 기존 코드에 남아있어도 신규 changeset에 사용 금지
  - **버전 디렉토리**: changeset은 `v{major}.{minor}.{patch}/`에 배치. 신규 작성 시 사용자에게 버전 어떻게 올릴지 확인 (예: `v1.0.0` → `v1.0.1`) — 기존 버전 디렉토리에 임의 추가 금지
  - **메타테이블 차이로 단일 ANSI SQL이 안 되는 경우**(예: check constraint): 해당 changeset 자체를 빼고 application 로직(예: enum 검증)으로 처리

### 5. Testability (`test`)

**Purpose tag enforcement (CLAUDE.md `Testing > Test purpose` 참조)**
- **신규 테스트 클래스에 `Purpose: <category> — <reason>` javadoc 필수** (categories: `boundary` / `invariant` / `incident` / `property` / `refactor-safety`)
- `Purpose: invariant` 인 경우 `docs/spec/*.md` 경로+섹션 quote 의무. **경로 실재 확인** (없는 spec 인용은 reject)
- `Purpose: refactor-safety` 인 경우 `verify(mock).*` 사용 금지 (implementation 결합). 또한 1-line delegation 같이 의미 없는 코드 경로에 작성됐다면 reject
- **수정된 테스트**: assertion 변경이 stated purpose와 일치하는지 확인 — 불일치 시 (a) purpose 같이 수정 (b) 정당성이 PR description에 명시되어 있는지 확인. 둘 다 아니면 reject

**Anti-patterns 감지 (자동 reject)**
- `verify(mock).method(...)` 만 있고 assertion 없는 테스트 (위임 호출 확인만)
- Tautological mock round-trip: `when(svc.foo()).thenReturn(x)` 후 `assertThat(ctrl.foo()).isEqualTo(x)` 패턴
- Spring framework 동작 자체 검증 (`PasswordEncoder.matches` 동작, `@ExceptionHandler` → HTTP status 매핑 자체 등)
- Lombok getter/setter/builder 결과만 검증

**General (non-obvious)**
- Verify tests don't depend on execution order or external state
- Look for tests that assert too little (only happy path, no edge cases)
- 새 public method가 위 anti-patterns에 해당하면 *테스트 누락이 아니라 테스트 불필요*로 평가 (hygiene 영역으로 보고하지 말 것)

**Project-specific**
- **quvi-data**: JUnit 5 + Mockito + AssertJ, Given/When/Then structure
- **Integration tests**: Extend `BaseIntegrationTest` — verify new integration tests follow this pattern
- **LLM mocking**: Agent node tests must mock LLM calls — never make real LLM calls in tests
- **DB compatibility in tests**: Test SQL/JPQL must also be vendor-neutral
- **기존 anti-pattern 테스트는 backfill 의무 없음** — 리뷰는 신규/수정된 테스트에만 위 게이트 적용

### 6. Observability (`obs`)

**General (non-obvious)**
- Check log levels: `ERROR` for unexpected failures, `WARN` for recoverable issues, `INFO` for business events, `DEBUG` for diagnostics
- Look for catch blocks that log at wrong levels (e.g., expected business exceptions logged as ERROR)

**Project-specific**
- **Sensitive data masking**: API keys, LLM keys, user credentials, `quvi_llm_key.json` contents must never appear in logs
- **LLM call logging (volume rule)**: 어셈블된 프롬프트(시스템 프롬프트 + few-shot + 스키마 + 컨텍스트가 합쳐진 LLM 입력 페이로드)와 LLM 원응답은 길어서 INFO 로그를 압도하므로 **DEBUG-level only**. 짧은 사용자 입력 자체(예: `userQuestion`, NL 질문 한 줄)는 이 규칙 대상이 아니며 INFO 허용 — trace/지원 디버깅에 유용하고 어차피 DB(message/generation 테이블)에 그대로 저장됨. 사용자 입력에 대한 진짜 민감정보 노출 우려는 별도 "Sensitive data masking" 규칙으로 다룬다.
- **Parameterized logging**: Use `log.info("msg {}", var)` not `log.info("msg " + var)` (Lombok `@Slf4j` convention). `System.out`/`System.err` 사용 금지 `[ArchUnit: noSystemOutOrErr]`
- **Container internal IPs**: Don't log container network IPs (`172.x.x.x`) at INFO level — it's noise in production
- **단순 메서드의 entry/exit INFO 로깅 (quvi-data)**: `log.info("methodName start - ...")` / `log.info("methodName end - ...")` 패턴이 1~5줄짜리 단순 메서드에 붙어 있으면 로그 노이즈. `NodeService`, `WorkflowService`, `GenerationService`에서 22+쌍 발견. INFO 레벨 entry/exit 로깅은 LLM 호출, 배치 작업, 외부 API 호출 등 장시간 작업에만 정당화됨. 단순 CRUD는 에러 로깅 + 스택트레이스로 충분

### 7. State Coherence (`state`)

**Methodology (다른 축과 다름 — 반드시 따를 것)**:
이 축은 모듈별 파일 순회를 하지 않는다. 대신:
1. **상태 클래스 식별**: `dto/`, `state/` 패키지에서 3개 이상 mutable 필드를 가진 클래스 탐색
2. **필드 추적**: 각 필드에 대해 Grep으로 `setFieldName`, `getFieldName`, `.fieldName(` 호출을 프로젝트 전체에서 검색
3. **교차 분석**: 필드가 항상 함께 사용되는지, 독립적으로 읽히는지, 모든 코드 경로에서 설정되는지 판별
4. **다계층 분석**: 같은 개념적 상태가 여러 형태(인메모리 맵, DB 엔티티, 레지스트리)로 존재하는 곳을 찾아 동기화 지점 확인

**General (non-obvious)**
- **Dead fields**: 선언되었지만 어디서도 값이 할당되지 않는 필드. setter 호출이 0건이면 dead 또는 잠재 버그
- **Redundant fields**: 다른 필드의 상태로 항상 유도 가능한 값 (예: `executed == (resultData != null)`). 중복 상태는 하나만 업데이트하고 다른 하나를 놓칠 때 정합성 버그 유발
- **Co-varying field groups**: 3개 이상 필드가 모든 코드 경로에서 항상 함께 set/clear됨. 값 객체로 추출하여 원자성 보장 필요
- **Inconsistent population**: 특정 코드 경로(성공)에서는 설정되지만 다른 경로(에러, 대체 진입점)에서는 누락되어 예상치 못한 null 발생
- **Multi-layer state desync**: 같은 논리적 상태가 여러 저장소(인메모리 캐시, DB, 레지스트리)에 존재하면서 단일 진실 원천이나 명확한 무효화 프로토콜이 없음
- **Implicit resolution**: 값이 여러 소스의 fallback 체인(요청 파라미터 → 사용자 설정 → 시스템 기본값)으로 결정되면서 우선순위가 문서화되지 않음

**quvi-specific**
- **Agent state field liveness**: `AgentState`의 모든 필드에 대해 set* 호출처를 추적. 0건이면 dead field
- **Error field group**: `WorkflowState`의 `sqlError`, `failedSqlQuery`, `failedQueryIndex` — 항상 세트로 set/clear되는지 확인. 부분 에러 상태가 파이프라인 단계 간 누수될 수 있음
- **Cache layer coherence**: `CodeMappingService`(DB-level forward/reversed) vs `CodeMappingLoader`(domain-level) vs `retrieverCache`. 하나의 캐시가 무효화될 때 모든 계층이 함께 무효화되는지 evict/clear/invalidate 호출 추적
- **NL2SQL execution dual state**: `ExecutionService`의 인메모리 맵(activeWorkflows/activeAgentWorkflows, passive TTL) vs `WorkflowService` DB 영속화. 워크플로우 완료/취소 시 양쪽 모두 업데이트되는지, 서버 재시작 시 인메모리 상태 유실 처리 확인
- **Target DB implicit resolution**: 쿼리 대상 DB가 `request.targetDbId`, `user.dbConnection`, `dbContext` 3곳에서 올 수 있음. 우선순위가 명시적인지, 충돌 시 무성 오실행 가능한지 확인
- **Agent mode**: DAG vs linear 모드가 edge 존재 여부로 암묵 결정. 명시적 플래그 없이 선형성을 가정하는 코드가 있는지 확인

## Output Format

### Structure Rules

- **서문/설명 금지**: "I've now read all..." 같은 자유 텍스트 없이 바로 `## {Category Name}` 헤딩으로 시작
- **finding 간 구분**: 각 finding 끝에 반드시 `---` (horizontal rule)
- **Summary 뒤 추가 코멘트 금지**: Summary 테이블이 마지막 출력
- **finding이 없으면**: `## {Category Name}` 아래 `No issues found.`만 출력하고 Summary로 넘어감

### Finding Format

Each finding MUST follow this exact structure:

```
<!-- FINDING:001 -->
### [Category] Severity: Title
- **ID**: `{project}_{axis}_{seq}`
- **File**: `path/to/file.java:lineNumber`
- **Evidence**:
  ```java
  (actual offending code, copy-paste from the file, 1-5 lines)
  ```
- **Issue**: Description of the problem
- **Suggestion**: How to fix it (with code snippet if helpful)
- **Verdict**: `pending`
---
```

Field rules:
- **`<!-- FINDING:NNN -->`**: HTML comment marker before each finding. Sequential 3-digit number (001, 002, ...)
- **ID**: `{project}_{axis}_{seq}` format (e.g., `quvi_sec_001`, `quvi_rel_003`). The project and axis values come from your task assignment
- **Evidence**: MANDATORY. Must be actual code copied from the file inside a fenced code block. If you cannot quote the exact offending code, DO NOT report the finding — it means you haven't actually read the file. Findings without evidence are hallucinations and waste the developer's time
- **Verdict**: Always `pending` in Phase 1. A separate validation agent will update this to `confirmed` or `false-positive`

### Summary Table

Group findings by category. At the end, provide a summary count:

```
## Summary
| Category | Critical | Warning | Info |
|----------|----------|---------|------|
| Security | 0 | 1 | 0 |
| ... | ... | ... | ... |
```

## Important

- **Do NOT report generic style issues** (e.g., "add javadoc", "rename variable") unless they violate a project-specific convention listed above
- **Read the actual code** before reporting — do not speculate based on file names or patterns. Every finding must be backed by quoted evidence from the file. Fabricated findings destroy trust and waste developer time
- **Verify line numbers**: After reading the file, confirm the line number matches the issue. Stale or wrong line numbers indicate the code was not actually read
- **Prioritize Critical findings** — report them first within each category
- If no issues are found in a category, state it explicitly: "No issues found in [Category]"

---
