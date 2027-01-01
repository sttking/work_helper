# 0038. SQL 결과 columnar interchange — Arrow를 columnar-native 경계에 채택 — Decision Record

> Date: 2026-07-02
> 영향 도메인: custom_api, federation, nl2sql_runtime
> 후속: [ADR 0039](0039-sql-result-carrier-header-row-array.md) 가 이 자리를 다시 결정했다

## 철회 사유

이 ADR은 "SQL 실행 결과 형태 — 소비처에서 역산"이라는 *열린 질문*을 "Arrow를
columnar-native 경계에 채택"으로 소유·결정했으나, 세 가지 이유로 결정 아티팩트에서
내린다. ADR 소유권 규약([AGENTS.md](AGENTS.md) — *"ADR엔 결정한(소유한) 것만 적는다"*)에
어긋난다:

1. **열린 질문을 소유로 조기 전환.** 아키텍트의 방향은 명시적으로 *"없음 — 열어둠"*이었고
   요청은 *"결정 이전에 소비처가 어떤 형태를 원하는지부터 역산하라"*였다. 열어두라던 것을
   결정으로 닫은 것 자체가 오전환.
2. **측정 없이 닫음.** 닫음의 전제였던 (i) 배포별 federation 채택률, (ii) 행 INSERT
   vs Arrow zero-copy 힙·시간 벤치, (iii) custom 타입손실이 실제 오답을 내는지 — 셋 다
   미측정. 본 ADR §3의 이해득실은 전부 *미측정 가설*이다.
3. **직교하는 두 결정을 뭉갬.** 후속 소비처 census가, "Arrow 채택"이 실은 무게·게이트가
   다른 두 결정임을 드러냈다 — (A) metadata/타입 헤더(정확성·**Arrow불요**·federation무관·
   measurement-free)와 (B) Arrow columnar-path(리소스·federation-gated·의존성비용). 한
   문장에 묶어 닫으면 이 비대칭이 사라진다.

## 살린 것

폐기하되, 철회로 이어진 심화 논의(2026-07-02)의 소득은 남긴다. 아래 셋은
[ADR 0039](0039-sql-result-carrier-header-row-array.md)가 이어받아 결정으로 닫았다:

- **결정 A/B 직교 분해** (위 3).
- **capability 확정** — `duckdb_jdbc` 1.0.0에 `DuckDBConnection.registerArrowStream(name, ArrowArrayStream)`
  실재. 등록 → `CREATE TABLE … AS SELECT * FROM <arrow>` columnar scan 적재(행 INSERT
  아님). 결정 B의 전제였던 "DuckDB Arrow zero-copy 적재"의 buildability 가설성 해소.
- **소스층 보정** — 본문의 "JDBC/BQ는 드라이버 고정 → 못 바꿈"은 *표준 wire* 한정으로만
  참. BQ Storage API(`DataFormat.ARROW`, wire-Arrow)·`arrow-jdbc`(ResultSet→Arrow JVM
  transpose)를 Q2 소스층 옵션으로 추가. 단 이득은 여전히 (c) federation 적재에 한정.

재탐색·닫음은 [ADR 0039](0039-sql-result-carrier-header-row-array.md)가 이어받았다. 번호는
append-only — 이 0038은 재사용하지 않는다.

## Appendix

### Changelog
- **2026-07-02** — 신규 작성(제안). SQL 결과 형태 방향 소유. 채택 범위: Q1=Arrow/positional,
  Q2=federation zero-copy + fstring Arrow 핸드오프, Q3=row 소비처 유지.
- **2026-07-02** — **철회(폐기).** 열린 질문을 측정 없이·두 결정을 뭉쳐 조기에 닫았다는
  판단. 소득(A/B 분해·capability 확정·소스층 보정)은 ADR 0039로 이관.
