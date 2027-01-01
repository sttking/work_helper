package com.daquv.quvi.entity;

/**
 * connection의 dialect(db_type) — transport(`ConnectionType`)와 직교한 축.
 *
 * <p><b>상수별 속성은 생성자 인자로 선언한다 — switch/default 로 되돌리지 말 것.</b> 네 속성 모두
 * "상수 → 값" 순수 매핑이고, 이 형태라야 <b>새 db_type 을 추가할 때 컴파일러가 네 값 전부를 강제</b>한다.
 * switch + {@code default} 였을 때는 새 상수가 조용히 fallback(dialect=postgres, catalog 한정=false)으로
 * 떨어졌고, 그건 {@link #requiresCatalogQualification()} 이 막으려던 바로 그 실패였다.
 *
 * <p><b>db_type 추가 시 채워야 할 4열:</b> sqlast dialect 토큰 / LLM 프롬프트 표시명 / catalog 3-part
 * 한정 필요 여부 / 직결 드라이버 공급처(아래 각 getter javadoc 참조).
 */
public enum DbType {

    //          sqlast        프롬프트 표시명                catalog 3-part 한정  직결 드라이버
    POSTGRESQL("postgres",   "PostgreSQL",              false,               DirectDriver.BUNDLED),
    MSSQL     ("tsql",       "Microsoft SQL Server",    false,               DirectDriver.BUNDLED),
    ORACLE    ("oracle",     "Oracle",                  false,               DirectDriver.BUNDLED),
    MYSQL     ("mysql",      "MySQL",                   false,               DirectDriver.BUNDLED),
    BIGQUERY  ("bigquery",   "Google BigQuery",         true,                DirectDriver.SDK),
    /**
     * 방언은 LUW 실측 기준이다 — z/OS·IBM i 는 같은 토큰으로 붙되 검증된 적이 없다. 직결 드라이버(jcc)는
     * Maven Central 에 있지만 IBM IPLA 라이선스라 배포물에 싣지 않고 <b>배포처가 공급한다</b>(SYBASE 와 같은
     * 규칙). jcc 는 dialect-it 용으로 test scope 에 들어 있어 <b>테스트 클래스패스에서는 늘 로드된다</b> —
     * 드라이버 부재를 전제하는 단언을 이 상수에 쓰면 안 된다.
     */
    DB2       ("db2",        "IBM Db2",                 false,               DirectDriver.RUNTIME),
    MARIA     ("mysql",      "MariaDB",                 false,               DirectDriver.BUNDLED),
    /**
     * 드라이버는 Apache-2.0 이라 번들도 가능하지만 pom 에 올리지 않고 배포처가 공급한다(SYBASE 와 같은 규칙) —
     * 직결 URL·드라이버 클래스명은 jar 없이 채운 값이라 <b>첫 실접속 전</b>이다.
     */
    REDSHIFT  ("postgres",   "Amazon Redshift",         false,               DirectDriver.RUNTIME),
    SNOWFLAKE ("snowflake",  "Snowflake",               true,                DirectDriver.BUNDLED),
    DATABRICKS("databricks", "Databricks Spark SQL",    true,                DirectDriver.NONE),
    /**
     * 직결 드라이버는 <b>배포처가 공급한다</b> — SAP jConnect({@code jconn42.jar}) 는 Maven Central 에 없고
     * SAP 상용 라이선스라 배포물에 싣지 않는다. 그 jar 가 클래스패스에 있는 인스턴스에서만 직결이 열린다.
     * 오픈소스 jTDS 는 ASE 15 까지만 명시 지원이라 고르지 않았다.
     */
    SYBASE    ("sybase",     "Sybase ASE (SAP Adaptive Server Enterprise)", false, DirectDriver.RUNTIME),
    /**
     * SYBASE(ASE)와 <b>다른 db_type 이다</b> — 드라이버(jConnect)는 같지만 IQ 는 SQL Anywhere 계열이라
     * {@code "…"} 를 식별자로 읽는 등 방언이 갈린다({@link com.daquv.quvi.sqlast.dialect.SapIq}).
     * 드라이버 공급은 SYBASE 와 같은 규칙이다.
     */
    SAP_IQ    ("sap_iq",     "SAP IQ (SQL Anywhere dialect)", false,         DirectDriver.RUNTIME),
    /**
     * 전용 방언이 없다 — {@code oracle} 로 실측 6/6 통과. 드라이버는 Maven Central 에 없어 배포처가
     * 넣는다(SYBASE 와 같은 규칙). 직결 URL·드라이버 클래스명은 jar 없이 채워 둔 값이라 <b>첫 실접속
     * 전</b>이고, socket read timeout 속성은 실측 전이라 비어 있다.
     */
    TIBERO    ("oracle",     "Tibero",                  false,               DirectDriver.RUNTIME),
    /**
     * 전용 방언이다 — 근사를 두지 않는다. postgres·mysql·duckdb 로 실측했을 때 {@code FROM t FINAL}
     * 이 별칭으로, {@code ASOF JOIN} 의 {@code ASOF} 가 별칭으로, duckdb 에서는 {@code ARRAY JOIN}
     * 이 <b>크로스 조인</b>으로 조용히 읽혔다.
     */
    CLICKHOUSE("clickhouse", "ClickHouse",              false,               DirectDriver.BUNDLED),
    /**
     * 파일 기반 — 접속 좌표가 주소:포트가 아니라 <b>파일 경로 하나</b>이고, 그 경로는 database 이름
     * 슬롯({@code DbSource.databaseName})에 실린다(Oracle 이 SID/Service Name 으로 같은 슬롯을
     * 나눠 쓰는 것과 같은 규칙). 주소·포트·자격증명 슬롯은 비운다.
     */
    DUCKDB    ("duckdb",     "DuckDB",                  true,                DirectDriver.BUNDLED),
    /**
     * 전용 방언이다 — MySQL 문법과 Oracle 표면이 한 서버에 같이 있어 어느 쪽에 붙여도 절반을
     * 버린다({@link com.daquv.quvi.sqlast.dialect.Cubrid} 클래스doc). catalog 축이 없다: 완전한정이
     * {@code schema.table} 2-part 이고 database 는 접속이 이미 하나로 잡는다.
     */
    CUBRID    ("cubrid",     "CUBRID",                  false,               DirectDriver.BUNDLED),
    /**
     * 파일 기반 — 접속 좌표는 DUCKDB 와 같은 규칙이다(파일 경로 하나를 database 이름 슬롯에). 파일 하나가
     * DB 하나라 catalog 축이 없다.
     */
    SQLITE    ("sqlite",     "SQLite",                  false,               DirectDriver.BUNDLED),
    /**
     * CRM 객체를 SOQL 로 읽는다 — JDBC 가 아니라 REST API 로 직결한다. 상용 JDBC 는 SQL-92 를 SOQL 로 번역해 돌아서 쓰지
     * 않는다(방언 사이 번역을 하지 않는다). 접속 좌표는 host 칸에 org 의 instance 주소, 사용자 칸에 External Client
     * App 의 client id, 비밀번호 칸에 client secret 이다. Data 360 은 다른 대상·문법이라 이 상수가 아니다.
     */
    SALESFORCE("soql",       "Salesforce SOQL",         false,               DirectDriver.SDK);

    private final String dialect;
    private final String promptLabel;
    private final boolean requiresCatalogQualification;
    private final DirectDriver directDriver;

    DbType(String dialect, String promptLabel, boolean requiresCatalogQualification,
            DirectDriver directDriver) {
        this.dialect = dialect;
        this.promptLabel = promptLabel;
        this.requiresCatalogQualification = requiresCatalogQualification;
        this.directDriver = directDriver;
    }

    /**
     * 직결이 JDBC 드라이버를 거치는가, 거친다면 그 드라이버가 어디서 오는가.
     *
     * <ul>
     *   <li>{@link #BUNDLED} — 배포물(pom)에 들어 있다. 어느 배포에서나 붙는다.</li>
     *   <li>{@link #RUNTIME} — 배포물에 없고 <b>배포처가 클래스패스에 공급한다</b>(라이선스·저장소 사정).
     *       붙는지는 그 인스턴스의 클래스패스가 정한다 — 판정은
     *       {@code JdbcDialectConfig.hasDirectDriver} 한 곳이다.</li>
     *   <li>{@link #SDK} — 직결하지만 JDBC 가 아니라 그 DB 의 API(SDK·REST)로 붙는다. URL 조립 경로가 없고, 메타데이터도
     *       그 API 로 읽는다.</li>
     *   <li>{@link #NONE} — 직결 경로가 없다. gateway 위임(PROXY)으로만 붙는다.</li>
     * </ul>
     */
    public enum DirectDriver { BUNDLED, RUNTIME, SDK, NONE }

    /**
     * {@link com.daquv.quvi.sqlast.dialect.Dialect#of(String)} 이 받는 토큰. 여기 없는 토큰은 조용히
     * 근사되지 않고 그 자리에서 거절된다.
     * <p>전용 dialect 가 없는 db_type 은 가까운 방언을 쓴다(REDSHIFT→{@code postgres}, TIBERO→{@code oracle},
     * MARIA→{@code mysql}) — 미처리 fallback이 아니라 상수 선언에 명시된 값이다.
     */
    public String toDialect() {
        return dialect;
    }

    /**
     * 이 dialect가 PROXY transport로 갈 때 quvi-data가 catalog(3-part) 한정자를 공급해야 하는지
     * (레퍼런스 "Family 1" — 완전한정이 3-part이고 session 이 current catalog를 안 잡을 수 있는 dialect).
     * <p>이런 dialect는 gateway session 이 current catalog를 안 걸면 under-qualified 2-part 참조가
     * 조용히(silent) 실패하므로, quvi-data가 {@code DbSource.databaseName}(유효 catalog 식별자일 때)을
     * catalog로 유도해 3-part를 방출한다.
     * <p>3-part여도 연결이 항상 한 DB를 session 에 바인딩하는 dialect(MSSQL/Redshift RA3/CockroachDB/
     * SAP HANA/SAP ASE — "Family 2")는 gateway가 catalog를 걸어주므로 {@code false}다.
     * <p><b>db_type 추가 시:</b> 멀티카탈로그 dialect(Trino/Presto·Athena·Hive/Spark 등)를 enum 에
     * 더하면 반드시 {@code true} 로 선언해야 한다(Family 1).
     */
    public boolean requiresCatalogQualification() {
        return requiresCatalogQualification;
    }

    /**
     * 모델에게 보이는 dialect 표시 명칭의 단일 진실원. Semantic Layer manifest 가 semantic table 마다 이 값을
     * 실어 나르고(`SlVersionSerializer`), agent 는 {@code GetTableSchema} 응답의 table 별
     * {@code dialect} 로 본다 — 프롬프트 단수 변수는 없다(한 질의가 dialect 여럿을 걸친다).
     * 파싱 토큰(toDialect)과 채널을 분리한다: 모델이 방언을 명확히 인식하고 올바른 함수·문법
     * prior를 환기하도록 공식 명칭 + SQL 변종을 함께 준다(특히 BigQuery Legacy SQL 회피).
     * <p>NL 프롬프트 전용 — SQL 파싱 경로엔 절대 쓰지 말 것(거긴 {@link #toDialect()}).
     */
    public String toPromptLabel() {
        return promptLabel;
    }

    /**
     * 이 dialect 로 <b>직결(JDBC)</b>할 드라이버가 배포물에 들어 있는지. 도달 판정 자체는 배포처가 공급하는
     * 드라이버({@link DirectDriver#RUNTIME})까지 보는 {@code JdbcDialectConfig.hasDirectDriver} 가 한다 —
     * 이 값은 "어느 배포에서나 붙는가"만 답한다.
     *
     * <p>{@code false} 인 dialect 도 enum 에는 남는다 — gateway 위임(PROXY) 으로는 정상 동작하고,
     * 프롬프트 표시명·타입 어휘표·catalog 한정 규칙이 모두 그 값에 매달려 있기 때문이다. 빠져 있는
     * 것은 드라이버뿐이다.
     *
     * <p>⚠️ 이 값을 URL 조립 switch 나 드라이버 해석 switch 의 {@code default} 로 대체하지 말 것.
     * 그러면 판정이 두 곳으로 갈라지고, 도달 불가 조합이 <b>등록에는 성공한 뒤 첫 질의에서</b>
     * 터진다 — 비용을 무는 사람이 설정한 운영자가 아니라 질의한 사용자가 된다.
     */
    public boolean hasBundledDirectDriver() {
        return directDriver == DirectDriver.BUNDLED;
    }

    /**
     * 직결 드라이버 공급처. {@link DirectDriver#RUNTIME} 은 "붙을 수도 있다"일 뿐이다 — 실제로 붙는지는
     * 클래스패스를 봐야 하므로 도달 판정은 이 값이 아니라 {@code JdbcDialectConfig.hasDirectDriver} 로 한다.
     */
    public DirectDriver directDriver() {
        return directDriver;
    }

    /**
     * 직결할 때 붙는 transport — JDBC 드라이버로 붙으면 {@link DbTransport#JDBC}, SDK 로 붙으면 그 SDK 의 transport.
     * 직결 경로가 없으면({@link DirectDriver#NONE}) null 이다.
     *
     * <p>SDK dialect 를 더하면 여기 한 칸과 {@link DbTransport} 값 하나를 더한다 — 빠뜨리면 이 dialect 를 직결로 붙이는
     * 순간 터지고, {@code DbTypeDirectTransportTest} 가 모든 상수를 돌며 그 전에 짚는다.
     */
    public DbTransport directTransport() {
        return switch (directDriver) {
            case BUNDLED, RUNTIME -> DbTransport.JDBC;
            case NONE -> null;
            case SDK -> switch (this) {
                case BIGQUERY -> DbTransport.BIGQUERY;
                case SALESFORCE -> DbTransport.SALESFORCE;
                default -> throw new IllegalStateException(name() + " 는 SDK 로 붙는다고 선언했는데 그 SDK 의 transport 가 없다");
            };
        };
    }

    /**
     * 접속 좌표가 주소:포트가 아니라 <b>파일 경로 하나</b>인 dialect 인지. 경로는 database 이름
     * 슬롯에 실리고 주소·포트·자격증명 슬롯은 비는다.
     *
     * <p>{@code default} 를 두지 않는다 — 새 상수가 조용히 "서버형"으로 떨어지면 등록 검증이
     * 있지도 않은 주소·포트를 요구한다. 파일형 dialect(SQLite 등)를 추가하면 여기서 컴파일이 깨져야 한다.
     */
    public boolean usesFilePathCoordinate() {
        return switch (this) {
            case DUCKDB, SQLITE -> true;
            case POSTGRESQL, MSSQL, ORACLE, MYSQL, BIGQUERY, DB2, MARIA, REDSHIFT, SNOWFLAKE,
                 DATABRICKS, SYBASE, SAP_IQ, TIBERO, CLICKHOUSE, CUBRID, SALESFORCE -> false;
        };
    }
}
