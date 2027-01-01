package com.daquv.quvi.sqlast.dialect;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Generator;
import com.daquv.quvi.sqlast.Parser;
import com.daquv.quvi.sqlast.Token;
import com.daquv.quvi.sqlast.Tokenizer;
import com.daquv.quvi.sqlast.TokenizerConfig;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.DataType;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Table;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 하나의 SQL 방언.
 *
 * <p>상류는 메타클래스가 하위 클래스를 자동 등록하고 {@code type()} 으로 Tokenizer/Parser/Generator
 * 를 런타임 조립하지만, 여기서는 <b>명시 선언</b>이다. 방언을 우리가 소유하기로 한 이상
 * "어떤 방언이 있는지" 가 실행해 봐야 아는 값이면 안 된다 — {@link #REGISTRY} 가 전부다.
 *
 * <p>⛔ <b>cross-dialect 생성 경로는 두지 않는다</b>. 두 dialect 를 받는 시그니처를
 * 애초에 만들지 않는 것으로 강제한다 — 읽은 방언으로만 재생성한다.
 */
public abstract class Dialect {

    /** {@code DbType.toDialect()} 가 주는 토큰과 같은 문자열. */
    public abstract String token();

    public abstract TokenizerConfig tokenizerConfig();

    public Tokenizer tokenizer(String sql) {
        return new Tokenizer(tokenizerConfig(), sql);
    }

    public Parser parser(List<Token> tokens) {
        return new Parser(this, tokens);
    }

    public Generator generator() {
        return new Generator(this);
    }

    /**
     * 인용하지 않은 식별자를 이 방언이 어떻게 접는가. 재생성이 대소문자를 바꾸지 않으려면
     * 필요하고, 스코프 해소가 한정자를 맞춰 보려면 필요하다.
     */
    public enum Folding { LOWER, UPPER, NONE }

    public Folding unquotedFolding() {
        return Folding.LOWER;
    }

    // ── 방언이 갈리는 자리 ────────────────────────────────────────────
    //
    // 파서 쪽 방언 차이는 전부 여기 훅으로 받는다 — 같은 문법이 방언마다 다른 것을 뜻하는 자리도,
    // 한 방언에만 더 있는 문법(ClickHouse 의 PREWHERE·ARRAY JOIN 등)도. 파서 하위 클래스로 받지
    // 않는 이유: 더 있는 문법이 공용 문법 규칙의 한가운데(FROM 과 WHERE 사이, 테이블 이름과 별칭
    // 사이)에 끼어, 하위 클래스가 받으려면 그 규칙을 통째로 복사해 덮어써야 하고 복사본은
    // 기반과 조용히 갈라진다. 생성기는 node 종류로 갈리므로 반대로 하위 클래스가 제 node 만 받는다
    // (OracleGenerator).
    // ⚠️ 훅의 기본값은 그 문법이 없는(또는 대다수 방언이 읽는) 쪽이고, 다르게 읽는 방언만 덮어쓴다.
    // 방언을 늘릴 때 기본값을 바꾸거나 남의 훅을 같이 켜면 이미 있는 방언의 읽기가 다시 위험해진다 —
    // 새 문법은 새 훅을 꺼진 채로 두고 제 방언에서만 켠다.

    /** {@code ||} 가 연결인가. 아니면 논리합이다 — MySQL 기본값이 그렇다. */
    public boolean pipesAsConcat() {
        return true;
    }

    /** {@code &&} 가 논리곱인가. postgres 에서는 배열·범위의 겹침이라 논리곱으로 읽으면 다른 질의가 된다. */
    public boolean doubleAmpIsAnd() {
        return false;
    }

    /**
     * 글자가 아니라 낱말로 쓰는 이항 연산자(대문자) — {@code DIV}·{@code MOD}·{@code XOR}·{@code RLIKE}·{@code REGEXP}
     * 중에서. 별칭으로도 쓰이는 낱말이라 파서는 뒤에 값이 이어질 때만 연산자로 읽는다.
     */
    public Set<String> wordOperators() {
        return Set.of();
    }

    /**
     * 테이블 별칭 앞에 {@code AS} 를 쓰는가.
     *
     * <p>⚠️ Oracle 은 <b>쓰면 문법 에러</b>다({@code FROM t AS a} 거부). 컬럼 별칭은 허용하므로
     * 둘을 같은 규칙으로 묶으면 안 된다.
     */
    public boolean supportsAsForTableAlias() {
        return true;
    }

    /**
     * 컬럼 별칭 앞에 {@code AS} 를 쓰는가. SOQL 은 {@code AS} 를 받지 않는다({@code MAX(Amount) top}).
     */
    public boolean supportsAsForColumnAlias() {
        return true;
    }

    /**
     * 집계가 아닌 컬럼에 별칭을 달 수 있는가. SOQL 은 집계 질의 밖에서 별칭을 받지 않는다 — 이름을 바꿔 다는 재작성은
     * 이 방언에서 헤더를 원래 이름으로 둔다.
     */
    public boolean aliasesPlainColumns() {
        return true;
    }

    /**
     * {@code a.b} 의 한정자가 FROM 이 세운 이름이 아닐 때 그것이 테이블이 아니라 <b>관계 경로</b>인가(SOQL
     * {@code Contact} 에서 {@code Account.Name}). 그렇다면 한정자를 테이블 이름으로 고쳐 쓰지 않는다 — 관계 이름은 객체
     * 이름과 다를 수 있어({@code Parent_Account__r}) 고치면 없는 경로가 된다.
     */
    public boolean relationshipPaths() {
        return false;
    }

    /**
     * FROM 자리에 질의를 둘 수 있는가. 없으면 셰이핑이 테이블을 규칙이 걸린 inline view 로 감쌀 수 없다 — 그 방언에서는 행 권한을
     * 그 테이블을 읽는 SELECT 의 WHERE 에 잇는다(FROM 이 객체 하나뿐이라 결과 의미가 같다).
     */
    public boolean derivedTables() {
        return true;
    }

    /** 이름 모양이지만 값인 날짜 낱말(SOQL {@code TODAY}). 대문자. 인용하지 않은 맨 이름일 때만이다. */
    public Set<String> dateLiterals() {
        return Set.of();
    }

    /** 뒤에 {@code :n} 이 붙는 날짜 낱말(SOQL {@code LAST_N_DAYS:30}). 대문자. */
    public Set<String> parametricDateLiterals() {
        return Set.of();
    }

    /** 인자가 컬럼이 아니라 낱말인 함수(SOQL {@code FIELDS(ALL)}). 대문자. */
    public Set<String> wordArgumentFunctions() {
        return Set.of();
    }

    /**
     * 날짜 단위가 <b>앞이 아닌 자리</b>에 오는 함수와 그 인자 위치(0 부터). 대문자. 그 자리는 컬럼이 아니라 단위 낱말이다
     * (BigQuery {@code DATE_TRUNC(d, MONTH)}) — 여기 없는 함수는 파서의 첫 인자 단위 목록을 따른다.
     */
    public Map<String, Integer> dateUnitArguments() {
        return Map.of();
    }

    /** WHERE 뒤 {@code WITH x} 로 오는 질의 수식어(SOQL {@code WITH SECURITY_ENFORCED}). 대문자. */
    public Set<String> selectWithFilters() {
        return Set.of();
    }

    /** {@code RECURSIVE} 를 적지 않아도 CTE 가 자기를 읽으면 재귀인가. 아니면 그 이름은 같은 이름의 테이블이다. */
    public boolean recursiveCteWithoutKeyword() {
        return false;
    }

    /**
     * 글자의 대소문자만 다른 두 이름이 다른 이름일 수 있는가 — 인용하지 않은 이름은 {@link #unquotedFolding()} 으로 접고, 인용한
     * 이름은 쓴 그대로 견준다. 서버 설정이 정하는 방언(MySQL·SQL Server·Sybase)은 아니라고 답한다.
     */
    public boolean namesDifferByCase() {
        return false;
    }

    /** 질의에 JOIN 이 있는가. SOQL 은 객체 하나를 읽고 부모는 관계 경로로 닿는다. */
    public boolean supportsJoins() {
        return true;
    }

    /** 값에 사칙연산을 쓸 수 있는가. SOQL 에는 없다. */
    public boolean arithmetic() {
        return true;
    }

    /**
     * 이 방언이 아는 함수 이름(대문자) — 비어 있으면 가리지 않는다. 함수가 몇 개뿐인 방언(SOQL)에서 저장하는 조각이 그 밖의
     * 함수를 부르면 실행에서야 거절된다.
     */
    public Set<String> knownFunctions() {
        return Set.of();
    }

    /** {@code x INCLUDES (…)} · {@code x EXCLUDES (…)} — SOQL 다중 선택 picklist 대조를 받는가. */
    public boolean picklistComparisons() {
        return false;
    }

    /**
     * {@code ~} 가 정규식 대조인가. 아니면 비트 반전이다 — MySQL 이 그렇다. 같은 글자가 방언마다
     * 다른 것을 뜻하는 자리라 파서가 혼자 정할 수 없다.
     */
    public boolean tildeIsRegexpMatch() {
        return false;
    }

    /**
     * {@code ->} 가 JSON 에서 꺼내기인가. Spark 계열에서는 람다의 화살표라 같은 글자가 전혀
     * 다른 것을 뜻한다 — 무조건 JSON 으로 읽으면 그 방언의 람다가 조용히 다른 트리가 된다.
     */
    public boolean arrowIsJsonExtract() {
        return false;
    }

    /**
     * 정규 타입 이름을 이 방언이 실제로 받는 철자로. 파서는 상류와 같은 정규 이름으로 접는데
     * ({@code STRING} → {@code TEXT}) 그 이름이 없는 방언이 있다 — 그대로 내면 파싱은 맞고
     * <b>재생성본이 그 DB 에서 안 도는</b> SQL 이 된다.
     */
    public String typeName(String canonical) {
        return canonical;
    }

    /** 변환에 실패하면 NULL 을 내는 캐스트의 이름. bigquery 에 {@code TRY_CAST} 는 없다. */
    public String tryCastName() {
        return "TRY_CAST";
    }

    /**
     * 문자열 리터럴. 파서가 이 방언에서 읽어 낸 {@link Literal} 값을 그대로 되돌린다 — 기본 방언들의 값은 따옴표
     * 겹침만 벗긴 원문이라 역슬래시를 건드리지 않는다.
     *
     * @param prefix {@code r}·{@code b}·{@code E} 처럼 이스케이프 규칙을 정하는 접두. 없으면 {@code null}
     */
    public String stringLiteral(String prefix, String value) {
        boolean pairs = tokenizerConfig().backslashEscapesIn(prefix);
        StringBuilder out = new StringBuilder(value.length() + 3).append(prefix == null ? "" : prefix).append('\'');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            out.append(c);
            // ⚠️ 역슬래시가 이스케이프인 문자열에서는 짝을 통째로 옮긴다. 짝 안의 ' 까지 겹치면 \' 뒤의 ' 가
            // 리터럴을 닫아 나머지가 SQL 이 되고, 짝 없는 마지막 \ 를 그대로 두면 닫는 따옴표를 묶는다.
            if (pairs && c == '\\') {
                out.append(i + 1 < value.length() ? value.charAt(++i) : '\\');
            } else if (c == '\'') {
                out.append('\'');
            }
        }
        return out.append('\'').toString();
    }

    public final String stringLiteral(String value) {
        return stringLiteral(null, value);
    }

    /**
     * 밖에서 온 값(권한 속성·다른 DB Source 의 조회 결과·필터 값)을 리터럴로. 리터럴 밖으로 새어 나갈 수 있으면
     * {@code null} 이다 — 호출자는 채우지 않거나 거부한다(fail-closed).
     *
     * <p>기본은 역슬래시·제어문자가 든 값을 받지 않는다. MySQL 은 역슬래시를 배포 설정({@code NO_BACKSLASH_ESCAPES})에
     * 따라 이스케이프로도 글자로도 읽어, 따옴표를 겹쳐 적어도 {@code \'} 로 닫힘이 풀릴 수 있다.
     */
    public String untrustedStringLiteral(String value) {
        if (value == null || hasControl(value) || value.indexOf('\\') >= 0) {
            return null;
        }
        return stringLiteral(value);
    }

    // C1(U+0080–U+009F)까지 — 식별자 검사(IdentifierGuard)와 같은 "제어문자"다.
    protected static boolean hasControl(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }

    /**
     * {@code :} 가 반쯤 구조화된 값의 필드 접근인가. 아니면 바인드 자리다({@code :name}) —
     * 토크나이저는 그 자리를 모르므로 여기서 갈라 준다.
     */
    public boolean colonIsFieldAccess() {
        return false;
    }

    /**
     * 인용 식별자 안의 점이 한정자인가. bigquery 는 {@code `proj.ds.tbl`} 을 <b>경로</b>로 읽는다 —
     * 이름 하나로 두면 그 프로젝트에 점이 든 테이블이 실재하는 것으로 참조 추출에 오른다.
     */
    public boolean quotedIdentifierIsPath() {
        return false;
    }

    /**
     * {@code INFORMATION_SCHEMA} 가 스키마 아래에 달리는가 — bigquery 의
     * {@code proj.ds.INFORMATION_SCHEMA.view} 는 네 칸이라 {@code ds.INFORMATION_SCHEMA} 를 db 한 칸으로
     * 접어 읽는다. 켜려면 {@link #quotedIdentifierIsPath} 도 켜져 있어야 한다 — 접은 이름은 점이 들어
     * 인용되어 나가고, 그걸 경로로 다시 가르지 못하는 방언에선 없는 스키마 이름이 된다.
     */
    public boolean informationSchemaUnderDataset() {
        return false;
    }

    /** 함수 인자에 {@code x -> x + 1} 람다가 오는가. */
    public boolean supportsLambda() {
        return false;
    }

    /** 쉼표 조인이 뜻하는 것. {@code null} 이면 이름 없는 조인 그대로다. */
    public String commaJoinKind() {
        return null;
    }

    /**
     * {@code DATE '…'} 같은 타입 접두 리터럴. 기본은 캐스트다.
     *
     * @param type  대문자 타입 이름
     * @param value 따옴표를 벗긴 문자열 리터럴
     */
    public Expression typedLiteral(String type, Literal value) {
        Cast cast = new Cast();
        cast.set("this", value);
        DataType dataType = new DataType();
        dataType.set("this", type);
        cast.set("to", dataType);
        return cast;
    }

    /**
     * {@code a *= b} · {@code a =* b} 가 외부조인 비교인가. 아니면 {@code *} 는 곱셈이고 {@code =}
     * 는 비교라 {@code a *= b} 는 문법 오류다 — Sybase ASE 와 옛 SQL Server 만 이 철자를 받는다.
     */
    public boolean legacyOuterJoinOperators() {
        return false;
    }

    /**
     * 테이블 이름(또는 별칭) 바로 뒤의 괄호가 인덱스 힌트인가({@code FROM t (INDEX idx)}). 아니면
     * 테이블 함수 호출({@code FROM generate_series(1, 10)})이거나 별칭의 컬럼 목록이다 — 같은 괄호가
     * 방언마다 다른 것을 뜻하므로 파서가 혼자 정할 수 없다.
     */
    public boolean parenAfterTableIsIndexHint() {
        return false;
    }

    /**
     * 테이블 이름(또는 별칭) 바로 뒤의 괄호에 {@code WITH} 없이 적어도 테이블 힌트인 낱말들(대문자) —
     * {@code FROM t (UPDLOCK)}. 비어 있으면 그 괄호는 언제나 테이블 함수 호출이거나 별칭의 컬럼 목록이다.
     */
    public Set<String> tableHintsWithoutWith() {
        return Set.of();
    }

    /**
     * projection 의 {@code alias = expr} 이 별칭 지정인가({@code SELECT nm = emp_name}). 아니면
     * 비교식이다. T-SQL 계열은 불리언 값이 없어 이 자리의 {@code =} 가 비교일 수 없다 — 비교로 읽으면
     * 에러 없이 별칭이 사라지고 그 자리에 술어가 선다.
     */
    public boolean assignmentAliasInProjection() {
        return false;
    }

    /**
     * {@code CURRENT DATE} · {@code CURRENT TIMESTAMP} · {@code CURRENT SCHEMA} 처럼 <b>띄어 쓴</b>
     * special register 를 받는가. 아니면 {@code CURRENT} 라는 컬럼에 {@code DATE} 라는 별칭이다 —
     * 문법은 맞고 뜻만 달라지는 자리라 파서가 혼자 정할 수 없다.
     */
    public boolean spacedSpecialRegisters() {
        return false;
    }

    /**
     * {@code dt + 1 DAY} · {@code - 3 MONTHS} 처럼 단위를 뒤에 붙인 기간(labeled duration)을 받는가.
     * 아니면 {@code 1} 에 {@code DAY} 라는 별칭이다 — 위와 같은 이유로 훅이다.
     */
    public boolean labeledDurations() {
        return false;
    }


    /**
     * 테이블 뒤의 {@code FINAL} 이 병합 완료본을 읽으라는 지시인가. 아니면 <b>별칭</b>이다 —
     * {@code FROM events FINAL} 이 {@code FROM events AS FINAL} 로 조용히 읽히고, 중복 행이
     * 섞인 결과가 에러 없이 나온다.
     */
    public boolean finalTableModifier() {
        return false;
    }

    /**
     * {@code PREWHERE} 절을 받는가. 안 읽으면 그 자리에서 문장이 끝난 것으로 보인다 —
     * 뜻은 {@code WHERE} 와 같되 읽는 컬럼 수를 줄이는 최적화라 버리면 계획이 달라진다.
     */
    public boolean preWhereClause() {
        return false;
    }

    /** {@code [LEFT] ARRAY JOIN arr AS x} — 배열을 행으로 편다. 조인이 아니라 전개다. */
    public boolean arrayJoinClause() {
        return false;
    }

    /**
     * {@code LIMIT n BY expr} — 그룹마다 n 행씩 남긴다. 질의 전체의 {@code LIMIT n} 과 <b>다른
     * 절</b>이고, {@code LIMIT n, m BY expr} 은 offset 까지 붙는다.
     */
    public boolean limitByClause() {
        return false;
    }

    /**
     * 질의 꼬리의 {@code SETTINGS k = v} · {@code FORMAT name} 을 받는가. 실행 파라미터와 출력
     * 형식이라 버리면 재생성본이 다른 설정으로 돈다.
     */
    public boolean queryTailDirectives() {
        return false;
    }

    /** {@code GROUP BY x WITH TOTALS} — 합계 행을 하나 더 낸다. 버리면 행 수가 달라진다. */
    public boolean groupByTotals() {
        return false;
    }

    /**
     * {@code quantile(0.5)(x)} 처럼 <b>괄호 두 벌</b>을 받는 집계가 있는가. 앞 벌은 파라미터,
     * 뒤 벌은 인자다. 없으면 뒤 괄호가 어디에도 안 붙어 그 자리에서 파싱이 멎는다.
     */
    public boolean parametricAggregates() {
        return false;
    }

    /**
     * {@code GLOBAL IN} · {@code GLOBAL JOIN} 과 {@code ANY}/{@code ALL}/{@code ASOF} 조인 수식어를
     * 받는가. 안 읽으면 {@code FROM t1 ASOF JOIN t2} 의 {@code ASOF} 가 <b>별칭</b>이 되어 조인의
     * 종류가 조용히 사라진다.
     */
    public boolean globalJoinModifier() {
        return false;
    }

    /** {@code tuple(a, b).1} 처럼 점 뒤의 <b>숫자</b>가 튜플 원소 번호인가. */
    public boolean numericFieldAccess() {
        return false;
    }

    /**
     * 컬럼 모양이지만 어느 테이블의 열도 아닌 방언 고유 낱말({@code ROWNUM}·{@code LEVEL} 등)인가.
     * 인용하지 않았고 한정자가 없을 때만이다 — 인용한 {@code "LEVEL"} 은 그 이름의 진짜 컬럼이다.
     */
    // AST 에서 따로 읽지 않고 여기서 묻는 이유: 상류 sqlglot 도 이것을 Column 으로 읽는다. node 를
    // 바꾸면 상류 대조(SqlGlotDiffIntegrationTest)가 이 낱말이 든 문장마다 어긋난다.
    public final boolean isPseudoColumn(Column column) {
        if (column.qualifier() != null || column.identifier() == null || column.identifier().quoted()) {
            return false;
        }
        return pseudoColumns().contains(column.name().toUpperCase(Locale.ROOT));
    }

    /** 대문자. */
    protected Set<String> pseudoColumns() {
        return Set.of();
    }

    /** 테이블 자리에 오지만 어느 schema 의 테이블도 아닌 방언 고유 이름({@code DUAL} 등)인가. 인용하지 않았고 한정자가 없을 때만이다. */
    public final boolean isPseudoTable(Table table) {
        if (table.identifier() == null || table.identifier().quoted() || table.node("db") != null) {
            return false;
        }
        return pseudoTables().contains(table.name().toUpperCase(Locale.ROOT));
    }

    /** 대문자. */
    protected Set<String> pseudoTables() {
        return Set.of();
    }

    // 명시 등록이 전부다. 자동 등록을 두지 않는 이유는 "어떤 방언이 있는가" 가 실행해 봐야
    // 아는 값이면 안 되기 때문이다 — 그 목록이 곧 우리가 답할 수 있는 DBMS 의 목록이다.
    // Map.of 는 10 쌍이 상한이라 ofEntries 로 둔다.
    private static final Map<String, Dialect> REGISTRY = Map.ofEntries(
            Map.entry("postgres", new Postgres()),
            Map.entry("oracle", new Oracle()),
            Map.entry("tsql", new TSql()),
            Map.entry("mysql", new MySql()),
            Map.entry("bigquery", new BigQuery()),
            Map.entry("snowflake", new Snowflake()),
            Map.entry("databricks", new Databricks()),
            Map.entry("duckdb", new DuckDb()),
            Map.entry("sybase", new Sybase()),
            Map.entry("sap_iq", new SapIq()),
            Map.entry("db2", new Db2()),
            Map.entry("clickhouse", new ClickHouse()),
            Map.entry("cubrid", new Cubrid()),
            Map.entry("sqlite", new Sqlite()),
            Map.entry("soql", new Soql()));

    /**
     * @throws IllegalArgumentException 아직 이식되지 않은 토큰. <b>조용히 근사 방언으로 떨어지지
     *         않는다</b> — 근사가 파싱 실패보다 위험하다는 것이 이 이식의 출발점이었다.
     */
    public static Dialect of(String token) {
        Dialect dialect = REGISTRY.get(token.toLowerCase(Locale.ROOT));
        if (dialect == null) {
            throw new IllegalArgumentException(
                    "이식되지 않은 방언: " + token + " (가능: " + REGISTRY.keySet() + ")");
        }
        return dialect;
    }

    public static boolean supports(String token) {
        return REGISTRY.containsKey(token.toLowerCase(Locale.ROOT));
    }
}
