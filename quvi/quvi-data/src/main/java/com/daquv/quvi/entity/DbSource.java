package com.daquv.quvi.entity;

import com.daquv.quvi.entity.converter.BooleanIntegerConverter;
import com.daquv.quvi.entity.converter.DbSecretConverter;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.sql.JdbcDialectConfig;
import com.daquv.quvi.util.CatalogIdentifiers;
import com.daquv.quvi.util.Strings;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import java.util.Objects;
import lombok.*;
import org.hibernate.annotations.DynamicUpdate;

// 바뀐 칸만 쓴다 — 접속 좌표 수정과 Execute as subject 저장이 같은 행을 따로 고치므로, 행 전체를 쓰면 한쪽이 다른 쪽이 읽은
// 옛 값으로 덮인다(켜 둔 Execute as 가 꺼지면 실행이 연결 계정으로 나간다).
@Entity
@Table(name = "quvi_db_connections")
@DynamicUpdate
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DbSource {

    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "seq_quvi_db_connections")
    @SequenceGenerator(name = "seq_quvi_db_connections", sequenceName = "seq_quvi_db_connections", allocationSize = 1)
    private Long id;

    @Column(name = "db_type")
    @Enumerated(EnumType.STRING)
    private DbType dbType;

    @Column(name = "connection_type")
    @Enumerated(EnumType.STRING)
    private ConnectionType connectionType;

    @Column(name = "host")
    private String host;

    @Column(name = "port")
    private Integer port;

    @Column(name = "database_name")
    private String databaseName;

    @Column(name = "db_user_id")
    private String dbUserId;

    /** at-rest 암호화(SecretCipher). 소비처는 평문을 받는다. */
    @Convert(converter = DbSecretConverter.class)
    @Column(name = "db_user_pw")
    private String dbUserPw;

    /** 열 수 없는 값은 던진다 — 비밀번호를 쓰는 자리는 이 getter 를 쓴다. */
    public String getDbUserPw() {
        return DbSecretConverter.requireOpen(dbUserPw);
    }

    /** 열 수 없는 값도 던지지 않고 저장된 그대로 준다 — 있는지·바뀌었는지만 보는 자리(목록, 수정 병합)용이다. */
    public String dbUserPwAsStored() {
        return dbUserPw;
    }

    @Column(name = "schema_name")
    private String schemaName;

    /**
     * Oracle 전용(옵셔널) SID. non-blank 이면 Oracle JDBC URL 이 SID 형태
     * {@code jdbc:oracle:thin:@host:port:sid} 로, null/blank 이면 Service Name 형태
     * {@code jdbc:oracle:thin:@host:port/databaseName} 로 조립된다.
     * <p>SID 와 databaseName(Service Name)은 접속 서술자의 <b>같은 슬롯</b>을 채우는 상호 배타적
     * 인코딩이므로, Oracle DbSource 에 SID 가 지정되면 {@code DbSourceService} 가 databaseName 을
     * 비워 "무시되는 stale 값" 으로 인한 데이터 상 애매함을 없앤다.
     */
    @Column(name = "sid")
    private String sid;

    public static final String STATUS_ACTIVE = "ACTIVE";
    public static final String STATUS_DEACTIVE = "DEACTIVE";

    /** 판정은 {@link #isActive()} 하나로만 한다 — 이 값을 직접 비교하지 말 것. */
    @Column(name = "status")
    private String status;

    // Execute as subject — 읽고 쓰는 길은 ExecuteAsSettingService 하나다. 등록·수정 요청 본문이 이 entity 로 바로 묶이므로
    // JSON 으로는 받지도 내지도 않는다: 받으면 켤 수 없는 조합·서식 검사를 건너뛴 채 켜진다.
    @JsonIgnore
    @Setter(AccessLevel.NONE)
    @Builder.Default
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "execute_as_enabled", nullable = false)
    private Boolean executeAsEnabled = Boolean.FALSE;

    @JsonIgnore
    @Setter(AccessLevel.NONE)
    @Column(name = "execute_as_role_template", length = 500)
    private String executeAsRoleTemplate;

    @JsonIgnore
    @Setter(AccessLevel.NONE)
    @Builder.Default
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "execute_as_lowercase", nullable = false)
    private Boolean executeAsLowercase = Boolean.FALSE;

    public void applyExecuteAs(boolean enabled, String roleTemplate, boolean lowercase) {
        this.executeAsEnabled = enabled;
        this.executeAsRoleTemplate = roleTemplate;
        this.executeAsLowercase = lowercase;
    }

    // 쓰기 — 읽고 쓰는 길은 WriteSettingService 하나다. Execute as subject 와 같은 까닭으로 JSON 으로 받지도 내지도 않는다.
    @JsonIgnore
    @Setter(AccessLevel.NONE)
    @Builder.Default
    @Convert(converter = BooleanIntegerConverter.class)
    @Column(name = "writes_enabled", nullable = false)
    private Boolean writesEnabled = Boolean.FALSE;

    public void applyWrites(boolean enabled) {
        this.writesEnabled = enabled;
    }

    // statement rule — 켜 둔 규칙 키의 집합(쉼표로 이은 문자열, 없으면 null). 읽고 쓰는 길은 StatementRuleService 하나다.
    @JsonIgnore
    @Setter(AccessLevel.NONE)
    @Column(name = "statement_rules", length = 255)
    private String statementRules;

    public void applyStatementRules(String stored) {
        this.statementRules = stored;
    }

    // 결과 행 상한 — 사람·에이전트가 쓴 문장의 결과가 이 행 수를 넘으면 결과 전체를 거절한다. null 이 무제한(기본)이다.
    // 읽고 쓰는 길은 ResultRowCapService 하나다.
    @JsonIgnore
    @Setter(AccessLevel.NONE)
    @Column(name = "result_row_cap")
    private Long resultRowCap;

    public void applyResultRowCap(Long cap) {
        this.resultRowCap = cap;
    }

    /**
     * SQL 분석에 쓸 dialect.
     */
    public String resolveDialect() {
        return dbType.toDialect();
    }

    /**
     * connection의 실효 transport — ConnectionType(JDBC/PROXY)과 DbType(dialect, BigQuery 포함)의
     * 두 직교 축을 "어디로 SQL을 보낼지" 하나의 라우팅 결정으로 collapse한 단일 진실원.
     * 모든 transport 분기(실행/검증/introspection/pool 생성)는 이 분류자(또는 파생 술어)를 통해야 한다.
     * 우선순위: PROXY &gt; dialect 가 선언한 직결 transport({@link DbType#directTransport}) &gt; JDBC.
     */
    public DbTransport transport() {
        if (connectionType == ConnectionType.PROXY) {
            return DbTransport.PROXY;
        }
        // 직결은 dialect 가 선언한 붙는 방법을 따른다(SDK dialect 는 그 SDK). 직결 경로가 없는 dialect 는 JDBC 로 두고
        // 도달 판정({@link #isReachable})이 거절한다.
        DbTransport direct = dbType == null ? null : dbType.directTransport();
        return direct != null ? direct : DbTransport.JDBC;
    }

    /**
     * 저장된 비밀번호를 그대로 실어도 되는 같은 접속 대상인가 — 비밀번호가 <b>실제로 가는 곳</b>이 같다. 다르면 편집분이
     * 비밀번호를 다시 실어야 한다: 안 그러면 좌표만 바꾼 요청이 저장된 비밀번호를 그 좌표로 보낸다.
     * 가는 곳은 transport 가 정한다. JDBC·PROXY 는 DB 종류·host·port·database(Oracle 은 SID 를 지정했으면 SID)다.
     * 직결 Salesforce 는 host 하나다 — database 칸은 JWT bearer 의 사용자 이름이라 어디로도 비밀번호를 옮기지 않는다.
     * 직결 BigQuery 는 비밀번호 칸이 키 파일 이름이라 가는 곳이 없다.
     */
    public boolean sameTarget(DbSource other) {
        if (other == null || dbType != other.dbType || transport() != other.transport()) {
            return false;
        }
        boolean sameHost = Objects.equals(Strings.stripToNull(host), Strings.stripToNull(other.host));
        return switch (transport()) {
            case BIGQUERY -> true;
            case SALESFORCE -> sameHost;
            case JDBC, PROXY -> sameHost && Objects.equals(port, other.port)
                    && Objects.equals(databaseTarget(), other.databaseTarget());
        };
    }

    private String databaseTarget() {
        String s = Strings.stripToNull(sid);
        return dbType == DbType.ORACLE && s != null ? s : Strings.stripToNull(databaseName);
    }

    public boolean isProxy() {
        return transport() == DbTransport.PROXY;
    }

    public boolean isBigQuery() {
        return transport() == DbTransport.BIGQUERY;
    }

    /**
     * 이 DbSource 가 실제로 <b>도달 가능</b>한지 — dialect 를 고를 수 있다는 것과 그 dialect 로 붙을 수
     * 있다는 것은 다른 얘기다. 판정은 transport 값 하나가 아니라 "이 dialect 를 이 transport 로
     * 실행할 수 있는가"로 물어야 한다: gateway 위임은 실행 수단이 HTTP 라 dialect 를 안 가리고,
     * BigQuery 는 JDBC 값이면서 SDK 로 붙으며, 직결만이 드라이버를 요구한다 — 배포물에 든 것이든
     * 배포처가 클래스패스에 공급한 것이든({@link DbType.DirectDriver}).
     *
     * <p>도달 불가 조합은 등록 시점에 거부된다 — 저장은 됐는데 첫 질의에서 터지는 상태를 만들지
     * 않기 위해서다. 이 술어가 그 거부의 근거이자, 실행 경로 fail-fast 의 근거이기도 하다.
     */
    public boolean isReachable() {
        // dialect 가 없으면 transport 가 무엇이든 도달 불가 — 위임도 행 상한·SQL 분석이 dialect 를 요구해 첫 질의에서 실패한다.
        if (dbType == null) {
            return false;
        }
        return switch (transport()) {
            case PROXY -> true;
            case BIGQUERY, SALESFORCE, JDBC -> directlyReachable(dbType);
        };
    }

    /**
     * 위임 없이(직결) 붙을 수 있는 dialect 인가 — SDK 로 붙든 JDBC 드라이버로 붙든 같다. "드라이버가 있는가" 로
     * 물으면 SDK dialect 가 직결 목록에서 빠진다.
     */
    public static boolean directlyReachable(DbType dbType) {
        return dbType != null
                && (dbType.directDriver() == DbType.DirectDriver.SDK || JdbcDialectConfig.hasDirectDriver(dbType));
    }

    /**
     * 운영자가 이 DbSource 를 계속 쓰라고 두었는지. <b>빈 값(null/blank)은 활성으로 읽는다</b> — 값의
     * 부재는 운영자의 결정이 아니고, 비활성이 지키려는 것은 "이 DB Source 를 더는 쓰지 말라"는
     * 결정 그 자체이기 때문이다. 없는 결정을 존중하면 값이 비어버린 옛 행이 질의 중단을 맞는다.
     *
     * <p>⚠️ 이 술어가 status 축의 <b>유일한</b> 판정이어야 한다. 목록 필터를 repository 쿼리로
     * 따로 짜면 두 규칙이 갈리고, 갈리는 순간 "화면에서 사라졌는데 질의는 계속 나가는 DbSource"이
     * 다시 생긴다 — 그게 이 술어가 생긴 이유다.
     */
    public boolean isActive() {
        return status == null || status.isBlank() || STATUS_ACTIVE.equalsIgnoreCase(status.trim());
    }

    /**
     * 접속 좌표가 파일 경로인 DbSource 인지 — 직결일 때만 의미가 있다. gateway 위임은 파일을 quvi-data 가
     * 열지 않으므로 database 이름 슬롯이 다시 catalog 이름을 뜻한다.
     */
    public boolean usesFilePathCoordinate() {
        return transport() == DbTransport.JDBC && dbType != null && dbType.usesFilePathCoordinate();
    }

    /**
     * PROXY transport + catalog(3-part) 한정이 필요한 dialect(BigQuery / Snowflake / Databricks)인지.
     * 이 조합의 gateway는 project/catalog 완전 한정을 기대할 수 있는데 quvi-data가 catalog를 안 붙이면
     * under-qualified 2-part 참조가 조용히(silent) 실패한다. 이 조합에 한해
     * {@link #getDatabaseName()}(유효 식별자일 때)을 catalog 한정자로 자동 유도한다.
     * <p>family 판별(어떤 dbType이 3-part catalog를 필요로 하나)은 {@link
     * DbType#requiresCatalogQualification()}에 중앙화돼 있다 — 값이 상수 선언의 생성자 인자라
     * 새 db_type 을 추가하면 컴파일러가 이 열을 강제한다(gate가 조용히 낡지 않는다).
     * 판별을 dialect 문자열이 아니라 dbType 으로 하는 이유: 여러 db_type 이 한 방언 토큰을
     * 공유하는데(REDSHIFT 가 POSTGRESQL 과, TIBERO 가 ORACLE 과 같은 토큰) 이 열의 값은 서로 다를 수 있다.
     */
    public boolean usesProxyCatalogQualifier() {
        return isProxy() && dbType != null && dbType.requiresCatalogQualification();
    }

    /**
     * 이 DbSource 가 catalog(database) 한정자로 방출/prefill 할 값. {@link #usesProxyCatalogQualifier()}
     * 조합(PROXY + 3-part dialect)이고 {@code databaseName} 이 유효 catalog 식별자일 때만 그 값을,
     * 아니면 null(= catalog 미한정, 2-part 안전 기본)을 반환한다.
     * <p>serializer 의 DbSource fallback({@code SlVersionSerializer.resolveDefaultCatalog}) 과 import
     * 다이얼로그의 Database 칸 prefill({@code InformationSchemaService.getDefaultCatalog}) 이 이 단일
     * 규칙을 공유해, 방출 시점과 prefill 시점이 어긋나지 않게 한다. schema 기본값과 달리
     * catalog 는 아무 값이나 채우면 PostgreSQL 등에서 실행이 깨지므로, 안전한 조합에만 값을 준다.
     */
    public String resolveCatalogQualifier() {
        return usesProxyCatalogQualifier() && CatalogIdentifiers.isValid(databaseName)
                ? databaseName : null;
    }

    /**
     * 이 연결을 직접 읽을 때(table·column 목록) 보는 catalog. 파일 경로 좌표(SQLite·DuckDB)의 databaseName 은 catalog
     * 이름이 아니라 null 이다.
     * <p>"이 catalog 를 읽었나" 에 {@link #resolveCatalogQualifier()} 를 쓰면 안 된다 — 그것은 "방출할 한정자" 라 직결
     * JDBC 에선 항상 null 이어서, catalog 를 적은 Semantic Table 이 전부 "안 읽힘" 이 된다.
     */
    public String readCatalog() {
        return usesFilePathCoordinate() ? null : Strings.stripToNull(databaseName);
    }

    /**
     * {@link #readCatalog()} 가 {@code readCatalog} 인 연결을 읽은 결과로 catalog 가 {@code catalog} 인 Semantic Table 을 판정할 수
     * 있는가. 비운 catalog 는 연결의 것이다.
     */
    public static boolean catalogCovered(String catalog, String readCatalog) {
        String wanted = Strings.stripToNull(catalog);
        return wanted == null || wanted.equalsIgnoreCase(Strings.stripToNull(readCatalog));
    }

    /** 이 연결의 transport 가 그 연산을 할 수 있는가 — 판정은 {@link DbTransport#support} 한 곳이다. */
    public boolean supports(DbTransport.Operation op) {
        return transport().supports(op);
    }

    /**
     * 행 상한을 <b>SQL 안에</b> 넣어야 하는 connection인지 — PROXY 전용.
     *
     * <p>JDBC는 결과를 <b>읽다 멈출 수 있고</b>(드라이버 {@code setMaxRows} 는 그 위의 최적화지 근거가
     * 아니다 — 지키지 않는 드라이버가 있다), BIGQUERY는 결과 iterate를 멈춰 SDK가 끊으므로 SQL이
     * 깨끗하다. PROXY는 gateway가 결과를 <b>통째로 materialize해서</b> 돌려주므로 SQL에 상한이 없으면
     * 큰 테이블 한 번이 quvi 힙을 넘긴다 — 상한을 거는 다른 지점이 없다.
     *
     * <p>⚠️ 이 상한은 <b>SQL을 조립하는 쪽</b>이 넣어야 한다. transport가 뒤늦게 서브쿼리로 감싸면
     * 정렬이 한 겹 내려가 "상위 N"이 아닌 임의의 N이 잘리고, MSSQL은 {@code TOP}이 SELECT 목록
     * 자리라 덧붙이기 자체가 불가능하다.
     */
    public boolean requiresRowCapInSql() {
        return transport() == DbTransport.PROXY;
    }

    /**
     * 비교 값을 bind 대신 SQL 안에 literal 로 적어야 하는지 — PROXY 는 wire 가 SQL string 하나라 bind 를
     * 실을 field 가 없어 {@code ?} 를 남기면 값이 사라진다. Salesforce 의 REST 질의도 bind 가 없다. JDBC·BIGQUERY 는
     * 방언별 escape 를 재구현하지 않으려고 bind 를 쓴다.
     */
    public boolean requiresInlineLiterals() {
        return transport() == DbTransport.PROXY || transport() == DbTransport.SALESFORCE;
    }
}
