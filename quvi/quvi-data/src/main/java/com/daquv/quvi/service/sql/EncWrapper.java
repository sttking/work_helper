package com.daquv.quvi.service.sql;

import com.daquv.quvi.service.sl.manifest.ManifestColumns;
import com.daquv.quvi.service.sql.analyze.ColumnOrigin;
import com.daquv.quvi.service.sql.analyze.ComparisonSites;
import com.daquv.quvi.service.sql.analyze.ComparisonSites.Site;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.ScopeBuilder;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.AggFunc;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.All;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Any;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Count;
import com.daquv.quvi.sqlast.exp.DPipe;
import com.daquv.quvi.sqlast.exp.Distinct;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.Group;
import com.daquv.quvi.sqlast.exp.Having;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Is;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Lateral;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.NullSafeEQ;
import com.daquv.quvi.sqlast.exp.NullSafeNEQ;
import com.daquv.quvi.sqlast.exp.Order;
import com.daquv.quvi.sqlast.exp.Ordered;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Window;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 암호화 컬럼과 맞붙은 리터럴을 게이트웨이 토큰으로 감싼다 — {@code = '110-234'} 를
 * {@code = '{{enc.PA:110-234}}'} 로. 값을 실제로 암호화하는 것은 게이트웨이이고, 여기서
 * 하는 일은 <b>어느 자리가 어느 키로 암호화될 값인지 표시</b>하는 것뿐이다.
 *
 * <p><b>자리는 이름 해소 뒤, 권한 셰이핑 앞이다.</b> 이름 해소가 컬럼을 물리 이름으로 풀어야 키를 찾는다.
 * 셰이핑보다 앞인 이유는 둘이다 — 셰이핑본은 따옴표 없는 {@code {{변수}}} 를 담아 다시
 * 파싱되지 않고, 열 권한은 테이블을 인라인 뷰로 감싸 바깥 조건의 소속 테이블을 지운다(그 뒤에 감싸면
 * 암호화 컬럼 조건이 전부 "소속 미확정" 으로 거부된다). 토큰은 따옴표 안이라 셰이핑의 파싱을 깨지 않는다.
 *
 * <p>토큰은 <b>따옴표 안</b>이다 — 게이트웨이가 따옴표를 붙이지 않는다. 그래서
 * {@link ComparisonSites#apply} 의 기본 인용 경로를 그대로 타고, 결과가 여전히 문법적으로
 * 온전한 SQL 이다.
 *
 * <p><b>fail-closed</b>: 감쌀 수 없거나 감싸도 뜻이 맞지 않는 자리를 만나면 <b>쿼리를 거부</b>한다.
 * "모르면 그냥 둔다" 로 가면 평문 값이 그대로 나가거나(유출), 평문과
 * 암호문을 비교해 <b>예외 없이 0 건</b>이 된다(조용한 오답). 둘 다 거부보다 나쁘다.
 *
 * <p>Access Rule 이 주입한 조건은 감싸지 않는다 — 그 값은 게이트웨이가 채우는 placeholder 이거나 운영자가
 * 적은 리터럴이라, 암호화 컬럼에 거는 규칙의 값 처리는 규칙 작성자·게이트웨이 소관이다.
 */
@Slf4j
public final class EncWrapper {

    /**
     * 게이트웨이 계약 — {@code {{enc.<정책명>:<값>}}}. 바깥 따옴표는 인용 경로가 붙인다. 정책명에는
     * 점이 들어갈 수 있다({@code order.acno}) — 받는 쪽은 <b>첫 콜론</b>에서 갈라야 하고, 값 안의
     * 콜론은 그대로 값이다.
     */
    private static final String TOKEN_PREFIX = "{{enc.";
    private static final String TOKEN_INFIX = ":";
    private static final String TOKEN_SUFFIX = "}}";
    /** 같은 이름의 테이블들 사이에서 키가 갈린 컬럼 — 키 자리에 앉지만 키가 아니다. */
    private static final String UNDECIDED = "\u0000";

    /** 사유에 예외 문구를 싣지 않는다 — 내부 오류가 LLM 컨텍스트와 화면으로 새지 않게. */
    public static final String PROCESSING_FAILED_REASON = "암호화 컬럼을 처리하지 못해 쿼리를 실행하지 않습니다.";

    private EncWrapper() {
    }

    /** @param values 이 자리에서 감싼 값의 개수 ({@code IN} 이면 2 이상) */
    public record Applied(String table, String column, String encKey, int values) {
    }

    /**
     * 결과에서 게이트웨이가 풀어 줘야 할 컬럼 한 자리.
     *
     * <p><b>{@code index} 는 없을 수 있다.</b> SELECT 절에 별표가 하나라도 있으면 몇 번째 자리인지
     * 셀 수 없다 — {@code t.*} 가 몇 개로 펴질지는 그 테이블의 DDL 이 정하고 우리는 그것을 모른다.
     * 그 경우에만 이름으로 지목한다. 나머지는 번호로 정확히 짚는다.
     *
     * @param index          최외곽 SELECT 절에서 0-based 자리. 별표가 섞였으면 {@code null}
     * @param resultColumn   결과에 붙는 이름(별칭이 있으면 별칭)
     * @param sourceColumn   원래 물리 컬럼
     * @param decryptKeyName 게이트웨이가 이 컬럼을 풀 때 쓸 정책명 — SL semantic column 의 {@code dec_key}.
     *                       암호화 정책명과 같은 배포가 많지만 규약상 별개 값이라 그쪽을 베끼지 않는다
     */
    public record DecryptColumn(Integer index, String resultColumn, String sourceColumn,
                                String decryptKeyName) {
    }

    /**
     * @param sql            거부됐거나 대상이 없으면 입력 그대로
     * @param decryptColumns 출력 방향 — 입력 방향(감싸기)과 <b>완전히 별개 판정</b>이다. 겹칠 수도,
     *                       한쪽만 있을 수도 있다(조건 전용 주민번호 / 출력 전용 로그 payload)
     * @param rejection      {@code null} 이 아니면 이 SQL 을 실행해서는 안 된다
     */
    public record Result(String sql, boolean applied, List<Applied> appliedSites,
                         List<DecryptColumn> decryptColumns, String rejection) {

        public Result {
            appliedSites = appliedSites == null ? List.of() : List.copyOf(appliedSites);
            decryptColumns = decryptColumns == null ? List.of() : List.copyOf(decryptColumns);
        }

        /** 손대지 않았다 — 암호화 컬럼이 없는 배포·경로. */
        public static Result untouched(String sql) {
            return new Result(sql, false, List.of(), List.of(), null);
        }

        static Result rejected(String sql, String reason) {
            return new Result(sql, false, List.of(), List.of(), reason);
        }

        public boolean isRejected() {
            return rejection != null;
        }

        /** 게이트웨이 요청 {@code params} 에 실을 모양. 대상이 없으면 {@code null} — 키를 만들지 않는다. */
        public Map<String, Object> toRequestParams() {
            if (decryptColumns.isEmpty()) {
                return null;
            }
            List<Map<String, Object>> columns = new ArrayList<>(decryptColumns.size());
            for (DecryptColumn column : decryptColumns) {
                Map<String, Object> entry = new LinkedHashMap<>();
                // 셀 수 없었으면 키 자체를 만들지 않는다 — null 을 실으면 "0 번째" 로 읽힐 여지가 있다.
                if (column.index() != null) {
                    entry.put("index", column.index());
                }
                entry.put("resultColumn", column.resultColumn());
                entry.put("sourceColumn", column.sourceColumn());
                entry.put("decryptKeyName", column.decryptKeyName());
                columns.add(entry);
            }
            return Map.of("decrypt", Map.of("columns", columns));
        }
    }

    /**
     * manifest 에서 읽은 키 맵 — manifest 전체를 훑어 만들므로, 같은 manifest 로 여러 번 감싸는 쪽은 한 번
     * 만들어 두고 {@link #wrap(String, String, Keys)} 에 넘긴다. 여러 스레드가 함께 읽으므로 맵을 고치지 않는다.
     *
     * @param physicalColumns 암호화·복호화 키가 하나도 없으면 만들지 않아 비어 있다
     */
    public record Keys(Map<String, Map<String, String>> encKeys,
                       Map<String, Map<String, String>> decryptTargets,
                       Map<String, Map<String, String>> physicalColumns) {

        private static final Keys NONE = new Keys(Map.of(), Map.of(), Map.of());

        public static Keys of(Map<String, Object> manifest) {
            Map<String, Map<String, String>> enc = EncWrapper.encKeys(manifest);
            Map<String, Map<String, String>> dec = EncWrapper.decryptTargets(manifest);
            if (enc.isEmpty() && dec.isEmpty()) {
                return NONE;
            }
            return new Keys(enc, dec, EncWrapper.physicalColumns(manifest));
        }

        /**
         * 그 DB Source 의 semantic table 에 적힌 키만 — 다른 소스(PROXY 가 아닐 수 있다)에 같은 물리 이름의 semantic table 이
         * 있어도 그쪽에 남은 키는 감싸기·거부·복호화 어디에도 끼지 않는다.
         *
         * @param sourceId 문장이 실행될 DB Source 의 binding. {@code null} 이면 모르는 것이라 {@link #of(Map)} 와 같다
         */
        public static Keys of(Map<String, Object> manifest, Object sourceId) {
            return of(sourceId == null ? manifest : onSource(manifest, sourceId));
        }

        /** 둘 다 비어야 비었다 — 조건 전용(키만)과 출력 전용(복호화만) 컬럼이 따로 존재한다. */
        public boolean isEmpty() {
            return encKeys.isEmpty() && decryptTargets.isEmpty();
        }

        public boolean isKeyed(String table, String column) {
            if (table == null || column == null) {
                return false;
            }
            String t = table.toLowerCase(Locale.ROOT);
            String c = column.toLowerCase(Locale.ROOT);
            return encKeys.getOrDefault(t, Map.of()).containsKey(c)
                    || decryptTargets.getOrDefault(t, Map.of()).containsKey(c);
        }
    }

    /**
     * @param manifest SL manifest. 암호화 컬럼이 하나도 없으면 파싱조차 하지 않는다 — 비-암호화
     *                 배포가 ExecuteSql 마다 파싱 비용을 물지 않게.
     */
    public static Result wrap(String sql, String dialectToken, Map<String, Object> manifest) {
        return wrap(sql, dialectToken, Keys.of(manifest));
    }

    /** @param keys {@code null} 이면 키가 없는 것으로 본다 */
    public static Result wrap(String sql, String dialectToken, Keys keys) {
        if (keys == null || keys.isEmpty()) {
            return Result.untouched(sql);
        }
        Map<String, Map<String, String>> keysByTable = keys.encKeys();
        Map<String, Map<String, String>> decryptTargets = keys.decryptTargets();

        Dialect dialect;
        try {
            dialect = Dialect.of(dialectToken);
        } catch (IllegalArgumentException e) {
            return Result.rejected(sql, "방언을 해석할 수 없어 암호화 컬럼 처리를 못 합니다: " + e.getMessage());
        }

        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            // 여기서 원본 유지로 떨어지면 평문이 그대로 나간다 — 암호화 컬럼이 등록된 배포라 거부한다.
            // 파서 메시지는 멈춘 자리의 토큰(조건 값일 수 있다)을 싣는다 — 로그에는 종류와 길이만, 메시지는 거부 사유로만.
            log.warn("enc wrap 파싱 실패 — 거부: {} (sqlLength={})", e.getClass().getSimpleName(),
                    sql != null ? sql.length() : null);
            return Result.rejected(sql, "SQL 을 읽을 수 없어 암호화 컬럼을 처리하지 못했습니다: " + e.getMessage());
        }

        List<Site> sites;
        try {
            sites = ComparisonSites.extract(parsed, dialect, true);
        } catch (RuntimeException e) {
            log.warn("enc wrap 비교 자리 추출 실패: {}", e.getMessage());
            return Result.rejected(sql, "SQL 의 비교 자리를 읽지 못해 암호화 컬럼을 처리하지 못했습니다: " + e.getMessage());
        }

        Map<Integer, List<String>> byId = new LinkedHashMap<>();
        List<Applied> applied = new ArrayList<>();
        for (Site site : sites) {
            String rejection = collect(site, keysByTable, byId, applied);
            if (rejection != null) {
                return Result.rejected(sql, rejection);
            }
        }

        // 감싸는 자리 밖에서 암호화 컬럼이 쓰였으면 여기서 막는다 — 감싸기만으로는 "안 감싼 자리"
        // 를 못 본다. 그 자리가 곧 평문 유출이거나 조용한 오답이다.
        String misuse = verifyUsage(parsed, dialect, keysByTable, decryptTargets);
        if (misuse != null) {
            return Result.rejected(sql, misuse);
        }

        Decrypts decrypts = decryptColumns(parsed, sql, dialect, decryptTargets, keys.physicalColumns());
        if (decrypts.rejection() != null) {
            return Result.rejected(sql, decrypts.rejection());
        }
        List<DecryptColumn> decryptColumns = decrypts.columns();

        if (byId.isEmpty()) {
            return new Result(sql, false, List.of(), decryptColumns, null);
        }

        SqlRewrite rewrite = SqlRewrite.of(sql);
        if (!ComparisonSites.apply(parsed, rewrite, byId, dialect)) {
            // 자리를 골라 놓고 한 곳도 못 바꿨다 — 뽑기와 치환의 순회가 갈렸다는 뜻이다.
            return Result.rejected(sql, "암호화 컬럼 조건을 치환하지 못했습니다.");
        }
        return new Result(rewrite.apply(), true, applied, decryptColumns, null);
    }

    // -- 사용처 검증 (fail-closed) --------------------------------------

    /**
     * 암호화 컬럼이 <b>다룰 수 있는 모양 밖</b>에서 쓰였는지 본다.
     *
     * <p>되는 것 — 값이 암호문 그대로 결과로 나가 게이트웨이가 풀거나, 암호문 위에서도 뜻이 그대로인 자리:
     * <ul>
     *   <li>투영 · {@code GROUP BY}·{@code PARTITION BY} 키 — 함수로 가공해도 된다({@code NVL(enc_a, enc_b)}).
     *       결과로 나가는 칸은 복호화 목록에 실린다</li>
     *   <li>{@code DECODE}·simple {@code CASE} 의 비교 자리 — 맞춰보는 상대가 암호화 컬럼이나 {@code NULL} 일 때.
     *       {@code DECODE(enc_a, enc_b, 'Y', 'N')} 은 {@code enc_a = enc_b} 와 같다</li>
     *   <li>{@code COUNT} — 개수는 암호문으로 세도 같다</li>
     *   <li>값 전체를 맞춰보는 조건 — {@code = != IN} 과 {@code IS NULL}. 상대가 컬럼이면 그쪽도 암호화 컬럼이어야 한다. <b>복호화 정책명만 있는 컬럼은
     *       여기서 빠진다</b> — 감쌀 키가 없어 조건에 쓰면 평문이 암호문과 비교된다</li>
     * </ul>
     * 그 밖은 막는다 — 전부 <b>문법은 멀쩡하고 결과만 틀린다</b>:
     * <ul>
     *   <li>{@code enc_acct_no > '110'} · {@code BETWEEN} · {@code MAX} · {@code ORDER BY} — 암호문 순서는 원본 순서와 무관하다</li>
     *   <li>{@code enc_acct_no = 1102345} · {@code DECODE(enc, '110', …)} — 그 값이 감싸지지 않아 평문이 암호문과 비교된다</li>
     *   <li>{@code IN ('110-1', 2)} — 문자열이 아닌 것이 섞이면 목록 전체가 대상에서 빠진다</li>
     * </ul>
     * 투영 함수 중 {@code NVL(enc, '없음')}·{@code SUBSTR(enc, 1, 6)} 처럼 칸에 평문이 섞이거나 암호문이
     * 바뀌는 것도 막지 않는다 — 그 칸을 풀다 실패하는 것은 게이트웨이가 드러낸다.
     *
     * <p><b>테이블 소속을 따지지 않고 컬럼 <i>이름</i>만 본다.</b> 다른 테이블에 같은 이름의 평문
     * 컬럼이 있으면 과잉 거부가 되지만, 그 방향의 오차는 안전하다 — 반대로 놓치면 값이 샌다. 적힌 이름에
     * 더해 파생 테이블·CTE 가 바꿔 부른 원본 이름과 SELECT 별칭이 가리키는 값도 본다({@link #keyed}).
     * 단 소속이 정해진 자리는 그 테이블에 복호화 정책명만 있는지도 본다 — 이름으로 허용해도 감싸기는 소속
     * 테이블의 키를 찾으므로, 다른 테이블의 같은 이름이 암호화 컬럼이라는 것만으로 통과시키면 값이 평문으로 남는다.
     */
    private static String verifyUsage(Expression parsed, Dialect dialect,
                                      Map<String, Map<String, String>> keysByTable,
                                      Map<String, Map<String, String>> decryptTargets) {
        Set<String> wrappable = new LinkedHashSet<>();
        for (Map<String, String> columns : keysByTable.values()) {
            wrappable.addAll(columns.keySet());
        }
        Set<String> outputOnly = new LinkedHashSet<>();
        for (Map<String, String> columns : decryptTargets.values()) {
            for (String column : columns.keySet()) {
                if (!wrappable.contains(column)) {
                    outputOnly.add(column);
                }
            }
        }
        if (wrappable.isEmpty() && outputOnly.isEmpty()) {
            return null;
        }

        UsageIndex usage = collectUsage(parsed);
        Set<Column> readable = usage.readable();
        Set<Column> matchable = usage.matchable();
        Set<Column> literalCompared = usage.literalCompared();
        Set<Column> derivedInside = usage.derivedInside();
        Set<Column> unnamed = usage.unnamed();
        Set<Column> unwrappedCompared = usage.unwrappedCompared();
        Map<Column, List<Column>> counterparts = usage.counterparts();

        Map<Expression, Scope> scopes = scopeIndex(parsed, dialect);
        for (Expression node : parsed.walk()) {
            // 스칼라 서브쿼리 안의 그대로 투영은 그 SELECT 에서는 허용이지만, 그 값이 바깥 칸으로 나가는 자리가
            // 막히면 막힌 쪽이 이긴다.
            if (!(node instanceof Column column) || column.name() == null
                    || (readable.contains(column) && !derivedInside.contains(column) && !unnamed.contains(column)
                            && !counterparts.containsKey(column))) {
                continue;
            }
            Keyed keyed = keyed(column, scopes, wrappable, outputOnly, keysByTable, decryptTargets);
            if (keyed == null) {
                continue;
            }
            String name = keyed.name();
            if (derivedInside.contains(column)) {
                return "암호화 컬럼 '" + column.name() + "' 을 서브쿼리 안에서 함수나 스칼라 서브쿼리로 가공해 내보낼 수 없습니다 -"
                        + " 가공된 값은 어느 컬럼으로 풀어야 할지 따라갈 수 없습니다."
                        + " 함수와 스칼라 서브쿼리는 맨 바깥 SELECT 에서 써 주세요.";
            }
            if (unnamed.contains(column)) {
                return "암호화 컬럼 '" + column.name() + "' 을 가공한 항목에 별칭을 붙여 주세요 -"
                        + " SELECT 에 * 가 섞이면 결과 칸을 이름으로만 찾을 수 있습니다.";
            }
            Column plain = plainCounterpart(column, counterparts.getOrDefault(column, List.of()), scopes,
                    keysByTable, decryptTargets);
            if (plain != null) {
                return "암호화 컬럼 '" + column.name() + "' 을 암호화 컬럼으로 확인되지 않는 '" + plain.name()
                        + "' 과 맞춰볼 수 없습니다 - 평문과 암호문을 비교하게 됩니다. 암호화 컬럼끼리만 비교해 주세요."
                        + " '" + plain.name() + "' 도 암호화 컬럼이면 테이블 별칭을 붙이고, CTE·파생 테이블의 컬럼이면"
                        + " 그 안의 SELECT 에서 컬럼을 그대로 뽑아 AS 로 이름을 붙여 주세요.";
            }
            if (readable.contains(column)) {
                continue;
            }
            if (keyed.mixed()) {
                // 암호문끼리 맞춰보기와 IS NULL 은 소속을 몰라도 성립한다 — 값과 맞춰보는 자리만 감쌀 키를 못 정한다.
                if (matchable.contains(column) && !keyed.throughSelectAlias() && !comparedWithLiteral(column)
                        && !decryptOnly(keyed.owner(), keysByTable, decryptTargets)) {
                    continue;
                }
                return "암호화 컬럼일 수 있는 '" + column.name() + "' 의 소속 테이블을 확정할 수 없습니다"
                        + " (조인에서 테이블 별칭을 뺐거나, 집합 연산을 감싼 파생 테이블·CTE 이거나,"
                        + " * 나 실제 테이블에 컬럼 별칭 목록을 붙였습니다). 조인이면 컬럼에 테이블 별칭을 붙여 주세요."
                        + " 값 조건은 안쪽의 각 SELECT 에서 실제 테이블의 컬럼에 걸고, SELECT 에는 * 대신 컬럼을 나열해 주세요.";
            }
            if (literalCompared.contains(column)) {
                return "암호화 컬럼 '" + column.name() + "' 을 DECODE·CASE 에서 값과 맞춰볼 수 없습니다 -"
                        + " 그 자리의 값은 암호화되지 않아 평문과 암호문을 비교하게 됩니다."
                        + " CASE WHEN " + column.name() + " = '값' THEN … 으로 바꿔 주세요.";
            }
            if (wrappable.contains(name) && !decryptOnly(keyed.owner(), keysByTable, decryptTargets)) {
                // SELECT 별칭으로만 닿는 자리는 감싸기가 따라가지 않는다 — 비교 자리로 잡혀도 값은 평문 그대로다.
                if (matchable.contains(column) && !keyed.throughSelectAlias()) {
                    continue;
                }
                if (unwrappedCompared.contains(column)) {
                    return "암호화 컬럼 '" + column.name() + "' 을 값과 맞춰보는 비교는 WHERE·HAVING·JOIN ON·CASE WHEN"
                            + " 조건에서만 쓸 수 있습니다 - IF()·FILTER·SELECT 항목의 비교식에서는 값이 암호화되지 않아"
                            + " 평문과 암호문을 비교하게 됩니다. CASE WHEN " + column.name() + " = '값' THEN … 으로 바꿔 주세요.";
                }
                return "암호화 컬럼 '" + column.name() + "' 을 이 자리에서는 쓸 수 없습니다 —"
                        + " 값 전체를 맞춰보는 조건(=, !=, IN, IS NULL)·뽑기·GROUP BY·COUNT 만 됩니다."
                        + " 범위 비교·정렬·MAX/MIN 같은 집계는 암호문 위에서 성립하지 않습니다.";
            }
            // 복호화 정책명만 있고 암호화 정책명은 없는 컬럼 — 감쌀 키가 없으니 조건에 쓰면 평문이
            // 암호문과 비교되어 예외 없이 0 건이 된다.
            return outputOnlyRejection(column.name());
        }
        String position = verifyOrderPositions(parsed, scopes, wrappable, outputOnly, keysByTable, decryptTargets);
        if (position != null) {
            return position;
        }
        String natural = verifyNatural(parsed, scopes, keysByTable, decryptTargets);
        if (natural != null) {
            return natural;
        }
        String using = verifyUsing(parsed, scopes, keysByTable, decryptTargets);
        return using != null ? using
                : verifyValueSubqueries(parsed, scopes, usage.passedOn(), keysByTable, decryptTargets);
    }

    /**
     * {@code ORDER BY 1} 은 컬럼이 아니라 자리 번호만 적혀 있어 컬럼 순회에 걸리지 않는다 — 그 번호가 가리키는 SELECT 항목을
     * 집합 연산의 가지마다 찾아 이름으로 적은 정렬처럼 본다. 창·집계 안의 {@code ORDER BY 1} 은 자리 번호가 아니라 상수다.
     */
    private static String verifyOrderPositions(Expression parsed, Map<Expression, Scope> scopes,
                                               Set<String> wrappable, Set<String> outputOnly,
                                               Map<String, Map<String, String>> keysByTable,
                                               Map<String, Map<String, String>> decryptTargets) {
        for (Order order : parsed.findAll(Order.class)) {
            List<Select> selects = new ArrayList<>();
            branches(order.parent(), selects);
            for (Expression item : order.list("expressions")) {
                int position = item instanceof Ordered ordered ? orderPosition(ordered.node("this")) : 0;
                if (position == 0) {
                    continue;
                }
                for (Select select : selects) {
                    List<Expression> projections = select.projections();
                    if (hasStar(projections.subList(0, Math.min(position, projections.size())))) {
                        String exported = keyedFromStar(select, scopes, wrappable, outputOnly, keysByTable,
                                decryptTargets);
                        if (exported != null) {
                            return "ORDER BY " + position + " 이 암호화 컬럼 '" + exported + "' 을 가리킬 수 있습니다 -"
                                    + " SELECT 에 * 가 섞이면 몇 번째 칸인지 셀 수 없고, 정렬은 암호문 위에서 성립하지"
                                    + " 않습니다. 번호 대신 정렬할 평문 컬럼의 이름을 적어 주세요.";
                        }
                        continue;
                    }
                    String sorted = position <= projections.size()
                            ? keyedValue(projections.get(position - 1), scopes, wrappable, outputOnly, keysByTable, decryptTargets)
                            : null;
                    if (sorted != null) {
                        return "ORDER BY " + position + " 이 가리키는 암호화 컬럼 '" + sorted + "' 으로는 정렬할 수 없습니다 -"
                                + " 정렬은 암호문 위에서 성립하지 않습니다. 평문 컬럼으로 정렬해 주세요.";
                    }
                }
            }
        }
        return null;
    }

    /** 정렬 항목이 적은 1 부터의 자리 번호 — 자리 번호가 아니면 0. */
    private static int orderPosition(Expression item) {
        Expression value = item;
        while (value instanceof Paren) {
            value = value.node("this");
        }
        return value instanceof Literal literal && !literal.isString() && literal.value().matches("[0-9]{1,9}")
                ? Integer.parseInt(literal.value()) : 0;
    }

    /** 첫 별표와 그 뒤의 항목이 내보내는 암호화 컬럼 하나의 이름 — 없으면 {@code null}. */
    private static String keyedFromStar(Select select, Map<Expression, Scope> scopes,
                                        Set<String> wrappable, Set<String> outputOnly,
                                        Map<String, Map<String, String>> keysByTable,
                                        Map<String, Map<String, String>> decryptTargets) {
        boolean uncounted = false;
        for (Expression projection : select.projections()) {
            boolean star = hasStar(List.of(projection));
            uncounted |= star;
            if (!uncounted) {
                continue;
            }
            String name = star ? keyedOutput(projection, scopes.get(select), keysByTable, decryptTargets, false)
                    : keyedValue(projection, scopes, wrappable, outputOnly, keysByTable, decryptTargets);
            if (name != null) {
                return name;
            }
        }
        return null;
    }

    /** 별표가 아닌 SELECT 항목의 값이 온 암호화 컬럼 하나의 이름 — 없으면 {@code null}. */
    private static String keyedValue(Expression projection, Map<Expression, Scope> scopes,
                                     Set<String> wrappable, Set<String> outputOnly,
                                     Map<String, Map<String, String>> keysByTable,
                                     Map<String, Map<String, String>> decryptTargets) {
        for (Column output : Usage.of(projection).outputs()) {
            if (output.name() != null
                    && keyed(output, scopes, wrappable, outputOnly, keysByTable, decryptTargets) != null) {
                return output.name();
            }
        }
        return null;
    }

    /**
     * {@code NATURAL JOIN} 은 양쪽에 다 있는 이름을 모두 {@code =} 로 맞춰보는데 그 이름이 어디에도 적혀 있지 않다.
     * SL 에 없는 컬럼이 상대 테이블에 있을 수 있어 무엇과 맞춰지는지 확인할 길이 없으니, 암호화 컬럼이 걸리면 막는다.
     */
    private static String verifyNatural(Expression parsed, Map<Expression, Scope> scopes,
                                        Map<String, Map<String, String>> keysByTable,
                                        Map<String, Map<String, String>> decryptTargets) {
        for (Join join : parsed.findAll(Join.class)) {
            if (!"NATURAL".equalsIgnoreCase(join.string("kind"))) {
                continue;
            }
            Select select = enclosingSelect(join);
            Scope scope = select == null ? null : scopes.get(select);
            if (scope == null || mixedOutput(ColumnOrigin.naturalCandidates(scope, join),
                    keysByTable, decryptTargets, false) != null) {
                return "암호화 컬럼이 있는 테이블은 NATURAL JOIN 으로 조인할 수 없습니다 -"
                        + " 이름이 같은 컬럼을 모두 맞춰보므로 평문과 암호문을 비교하게 될 수 있습니다."
                        + " NATURAL JOIN 대신 JOIN … ON 에 맞춰볼 컬럼을 테이블 별칭을 붙여 적어 주세요.";
            }
        }
        return null;
    }

    /**
     * {@code USING (c)} 는 양쪽의 {@code c} 를 {@code =} 로 맞춰본다 — 컬럼이 아니라 이름만 적혀 있어 컬럼 순회에
     * 걸리지 않는다. 왼쪽에 소스가 여럿이면 그 이름을 가진 것은 하나이거나 앞선 {@code USING} 이 이미 합친 것이라, 하나만
     * 암호화 컬럼이면 된다.
     */
    private static String verifyUsing(Expression parsed, Map<Expression, Scope> scopes,
                                      Map<String, Map<String, String>> keysByTable,
                                      Map<String, Map<String, String>> decryptTargets) {
        for (Join join : parsed.findAll(Join.class)) {
            for (Expression item : join.list("using")) {
                String name = ((Identifier) item).name();
                Select select = enclosingSelect(join);
                Scope scope = select == null ? null : scopes.get(select);
                if (scope == null) {
                    String key = name.toLowerCase(Locale.ROOT);
                    if (knownEncColumn(keysByTable, key) || knownEncColumn(decryptTargets, key)) {
                        return usingRejection(name);
                    }
                    continue;
                }
                ColumnOrigin.UsingSides sides = ColumnOrigin.usingSides(scope, join, name);
                if (!anyKeyed(sides.left(), keysByTable, decryptTargets, false)
                        && !anyKeyed(sides.right(), keysByTable, decryptTargets, false)
                        && !anyKeyed(sides.apart(), keysByTable, decryptTargets, false)) {
                    continue;
                }
                if (!anyKeyed(sides.left(), keysByTable, decryptTargets, true)
                        || !anyKeyed(sides.right(), keysByTable, decryptTargets, true)) {
                    return usingRejection(name);
                }
                for (List<List<ColumnOrigin.Origin>> side : List.of(sides.left(), sides.right())) {
                    for (List<ColumnOrigin.Origin> source : side) {
                        for (ColumnOrigin.Origin origin : source) {
                            if (decryptOnly(origin, keysByTable, decryptTargets)) {
                                return outputOnlyRejection(name);
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private static boolean anyKeyed(List<List<ColumnOrigin.Origin>> sources,
                                    Map<String, Map<String, String>> keysByTable,
                                    Map<String, Map<String, String>> decryptTargets, boolean everyBranch) {
        for (List<ColumnOrigin.Origin> candidates : sources) {
            if (mixedOutput(candidates, keysByTable, decryptTargets, everyBranch) != null) {
                return true;
            }
        }
        return false;
    }

    private static String usingRejection(String name) {
        return "USING 의 '" + name + "' 이 조인의 양쪽 모두 암호화 컬럼인지 확인되지 않습니다 -"
                + " 한쪽만 암호화 컬럼이면 평문과 암호문을 비교하게 됩니다. 암호화 컬럼끼리만 조인해 주세요."
                + " 양쪽 다 암호화 컬럼이면 USING 대신 ON 에 테이블 별칭을 붙여 쓰고, CTE·파생 테이블의 컬럼이면"
                + " 그 안의 SELECT 에서 테이블 별칭을 붙인 컬럼을 그대로 뽑아 주세요.";
    }

    private static String outputOnlyRejection(String name) {
        return "컬럼 '" + name + "' 은 결과 복호화 대상일 뿐 조회 조건으로 쓸 수 없습니다 —"
                + " 조건에도 쓰려면 그 컬럼에 Encryption Key Name 을 등록해야 합니다.";
    }

    /**
     * 식의 자리에 놓인 서브쿼리가 암호화 컬럼을 그대로 내보내면 그 값이 쓰이는 자리로 판정한다 — 안쪽 SELECT 만
     * 보면 그대로 뽑기라 허용이지만, 바깥에서는 암호문이 평문 컬럼·감싸지 않은 값과 비교된다.
     */
    private static String verifyValueSubqueries(Expression parsed, Map<Expression, Scope> scopes, Set<Select> passedOn,
                                                Map<String, Map<String, String>> keysByTable,
                                                Map<String, Map<String, String>> decryptTargets) {
        for (Expression node : parsed.walk()) {
            if (!(node instanceof Select select) || passedOn.contains(select)) {
                continue;
            }
            Expression operand = select;
            while (operand.parent() instanceof Subquery || operand.parent() instanceof SetOperation
                    || operand.parent() instanceof Paren || operand.parent() instanceof Any
                    || operand.parent() instanceof All) {
                operand = operand.parent();
            }
            Expression user = operand.parent();
            if (user == null || user instanceof From || user instanceof CTE || user instanceof Lateral
                    || user instanceof Exists || (user instanceof Join join && join.target() == operand)
                    || (user instanceof Is && user.node("expression") instanceof Null)) {
                continue;
            }
            String exported = null;
            for (Expression projection : select.projections()) {
                exported = keyedOutput(projection, scopes.get(select), keysByTable, decryptTargets, false);
                if (exported != null) {
                    break;
                }
            }
            if (exported != null && !ciphertextOnly(user, scopes, keysByTable, decryptTargets)) {
                return "암호화 컬럼 '" + exported + "' 을 내보내는 서브쿼리를 이 자리에서는 쓸 수 없습니다 -"
                        + " 암호문을 평문 컬럼이나 암호화되지 않은 값과 맞춰보게 됩니다."
                        + " 암호화 컬럼끼리 JOIN 하거나, 값 조건을 서브쿼리 안의 WHERE 에 " + exported
                        + " = '값' 으로 넣고 EXISTS 로 바꿔 주세요.";
            }
        }
        return null;
    }

    /** 값 전체를 맞춰보는 비교이고 피연산자가 모두 암호화 컬럼을 그대로 내는가. */
    private static boolean ciphertextOnly(Expression comparison, Map<Expression, Scope> scopes,
                                          Map<String, Map<String, String>> keysByTable,
                                          Map<String, Map<String, String>> decryptTargets) {
        if (!(comparison instanceof EQ || comparison instanceof NEQ || comparison instanceof NullSafeEQ
                || comparison instanceof NullSafeNEQ || comparison instanceof In)) {
            return false;
        }
        for (Expression side : comparison.children()) {
            Expression value = side;
            while (value instanceof Paren || value instanceof Any || value instanceof All) {
                value = value.node("this");
            }
            List<Select> selects = new ArrayList<>();
            branches(value, selects);
            if (selects.isEmpty()) {
                // 컬럼과 서브쿼리의 비교에서 컬럼 쪽은 사용처 검증이 따로 본다
                Select owner = enclosingSelect(side);
                if (keyedOutput(value, owner == null ? null : scopes.get(owner), keysByTable, decryptTargets,
                        true) == null) {
                    return false;
                }
            }
            for (Select select : selects) {
                for (Expression projection : select.projections()) {
                    if (keyedOutput(projection, scopes.get(select), keysByTable, decryptTargets, true) == null) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    /**
     * 그 항목이 그대로 내는 암호화 컬럼의 이름 — 없으면 {@code null}. 소속이 정해지면 그 테이블의 키로만 본다:
     * 이름만 보면 다른 테이블의 같은 이름 평문 컬럼을 읽는 서브쿼리까지 거부한다.
     *
     * @param everyBranch 집합 연산을 지나온 값이면 모든 가지가 암호화 컬럼이어야 하나 — {@code false} 면 하나로 충분하다
     */
    private static String keyedOutput(Expression projection, Scope scope, Map<String, Map<String, String>> keysByTable,
                                      Map<String, Map<String, String>> decryptTargets, boolean everyBranch) {
        Expression value = projection instanceof Alias alias ? alias.node("this") : projection;
        if (value instanceof Star || (value instanceof Column star && star.node("this") instanceof Star)) {
            String qualifier = value instanceof Column star ? star.qualifier() : null;
            for (ColumnOrigin.StarOrigin origin : ColumnOrigin.star(scope, qualifier)) {
                String table = origin.table().toLowerCase(Locale.ROOT);
                for (Map<String, Map<String, String>> keys : List.of(keysByTable, decryptTargets)) {
                    Map<String, String> columns = keys.getOrDefault(table, Map.of());
                    if (origin.outputColumn() == null && !columns.isEmpty()) {
                        return columns.keySet().iterator().next();
                    }
                    if (origin.outputColumn() != null
                            && columns.containsKey(origin.sourceColumn().toLowerCase(Locale.ROOT))) {
                        return origin.outputColumn();
                    }
                }
            }
            return mixedOutput(ColumnOrigin.starCandidates(scope, qualifier), keysByTable, decryptTargets, everyBranch);
        }
        if (!(value instanceof Column column) || column.name() == null) {
            return null;
        }
        ColumnOrigin.Origin origin = ColumnOrigin.of(scope, column.qualifier(), column.name());
        boolean keyed;
        if (origin != null) {
            String table = origin.table().toLowerCase(Locale.ROOT);
            String name = origin.column().toLowerCase(Locale.ROOT);
            keyed = keysByTable.getOrDefault(table, Map.of()).containsKey(name)
                    || decryptTargets.getOrDefault(table, Map.of()).containsKey(name);
        } else {
            String name = column.name().toLowerCase(Locale.ROOT);
            keyed = ColumnOrigin.computed(scope, column.qualifier(), column.name()) == null
                    && (knownEncColumn(keysByTable, name) || knownEncColumn(decryptTargets, name))
                    || mixedOutput(ColumnOrigin.candidates(scope, column.qualifier(), column.name()),
                            keysByTable, decryptTargets, everyBranch) != null;
        }
        return keyed ? column.name() : null;
    }

    private static String mixedOutput(List<ColumnOrigin.Origin> candidates, Map<String, Map<String, String>> keysByTable,
                                      Map<String, Map<String, String>> decryptTargets, boolean everyBranch) {
        String found = null;
        for (ColumnOrigin.Origin candidate : candidates) {
            ColumnOrigin.Origin key = keyedAmong(List.of(candidate), keysByTable);
            if (key == null) {
                key = keyedAmong(List.of(candidate), decryptTargets);
            }
            if (everyBranch && (key == null || candidate.column() == null)) {
                return null;
            }
            if (found == null && key != null) {
                found = key.column();
            }
        }
        return found;
    }

    /** 후보 중 키가 걸린 첫 컬럼 — 어느 컬럼인지 모르는 후보는 그 테이블의 아무 키나 걸린 것으로 본다. 없으면 {@code null}. */
    private static ColumnOrigin.Origin keyedAmong(List<ColumnOrigin.Origin> candidates,
                                                  Map<String, Map<String, String>> keys) {
        for (ColumnOrigin.Origin candidate : candidates) {
            if (candidate.table() == null) {
                continue;
            }
            Map<String, String> columns = keys.getOrDefault(candidate.table().toLowerCase(Locale.ROOT), Map.of());
            if (candidate.column() == null && !columns.isEmpty()) {
                return new ColumnOrigin.Origin(candidate.table(), columns.keySet().iterator().next());
            }
            if (candidate.column() != null && columns.containsKey(candidate.column().toLowerCase(Locale.ROOT))) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * 컬럼 사용처의 분류 — 결과로 나가거나 값 전체를 맞춰보는 쪽은 허용, 나머지는 {@link #verifyUsage} 가 거부 문구를 고른다.
     *
     * @param passedOn     내보낸 값이 SELECT 항목·{@code GROUP BY} 키의 허용된 자리로 가는 스칼라 서브쿼리의 SELECT
     * @param counterparts 그 컬럼과 값 전체를 맞춰보는 상대 컬럼들
     */
    private record UsageIndex(Set<Column> readable, Set<Column> matchable, Set<Column> literalCompared,
                              Set<Column> derivedInside, Set<Column> unnamed, Set<Column> unwrappedCompared,
                              Set<Select> passedOn, Map<Column, List<Column>> counterparts) {
    }

    private static Set<Column> identitySet() {
        return Collections.newSetFromMap(new IdentityHashMap<>());
    }

    /** 문장을 한 번 훑어 컬럼 사용처를 분류한다. */
    private static UsageIndex collectUsage(Expression parsed) {
        // 집합 연산이면 가지마다 결과 칸을 채운다 — 첫 가지만 맨 바깥으로 보면 뒤 가지의 가공은 서브쿼리 안으로 읽힌다.
        Set<Select> outermost = Collections.newSetFromMap(new IdentityHashMap<>());
        outermost.addAll(outputSelects(parsed));
        Set<Column> readable = identitySet();   // 결과로 나가거나 그 자리에서 쓰이고 끝난다
        Set<Column> matchable = identitySet();  // 값 전체를 맞춰보는 비교
        Set<Column> literalCompared = identitySet();
        Set<Column> derivedInside = identitySet();
        Set<Column> unnamed = identitySet();
        // 값과 맞춰보는 비교는 감싸지는 자리에서만 성립한다 — IF()·FILTER·SELECT 의 비교식은 자리로 안 잡혀
        // 평문 값이 그대로 나간다.
        Set<Expression> wrappedSites = ComparisonSites.siteNodes(parsed);
        Set<Column> unwrappedCompared = identitySet();
        Set<Select> passedOn = Collections.newSetFromMap(new IdentityHashMap<>());
        Map<Column, List<Column>> counterparts = new IdentityHashMap<>();
        for (Expression node : parsed.walk()) {
            if (node instanceof Select select) {
                boolean starred = hasStar(select.projections());
                for (Expression projection : select.projections()) {
                    Expression inner = projection instanceof Alias alias ? alias.node("this") : projection;
                    if (inner instanceof Column) {
                        allow(readable, inner);
                        continue;
                    }
                    Usage usage = Usage.of(inner);
                    usage.consumed.forEach(readable::add);
                    usage.literalCompared.forEach(literalCompared::add);
                    passedOn.addAll(usage.passedOn);
                    counterparts.putAll(usage.counterparts);
                    for (Column column : usage.outputs) {
                        if (enclosingSelect(column) != select) {
                            // 스칼라 서브쿼리가 이 칸에 내보낸 값 — 그 SELECT 안의 자리는 바깥 순회가 따로 보고,
                            // 여기서는 이 칸이 어디로 나가는지만 본다.
                            if (!outermost.contains(select)) {
                                derivedInside.add(column);
                            } else if (starred && !(projection instanceof Alias)) {
                                unnamed.add(column);
                            }
                            continue;
                        }
                        if (!outermost.contains(select)) {
                            // 가공된 값은 바깥에서 원본 컬럼으로 되짚을 수 없어 복호화 목록에 오르지 못한다
                            // — 화면에 암호문이 그대로 나간다.
                            derivedInside.add(column);
                        } else if (starred && !(projection instanceof Alias)) {
                            // 별표가 섞이면 자리 번호를 안 싣고 이름으로만 짚는데, 별칭 없는 식의 결과 이름은
                            // DB 가 정한다 — 게이트웨이가 그 칸을 못 찾는다.
                            unnamed.add(column);
                        } else {
                            readable.add(column);
                        }
                    }
                }
                if (select.node("group") instanceof Group group) {
                    for (Expression key : group.list("expressions")) {
                        Usage usage = Usage.of(key);
                        usage.outputs.forEach(readable::add);
                        usage.consumed.forEach(readable::add);
                        usage.literalCompared.forEach(literalCompared::add);
                        passedOn.addAll(usage.passedOn);
                        counterparts.putAll(usage.counterparts);
                    }
                }
            } else if (node instanceof EQ || node instanceof NEQ) {
                Expression left = node.node("this");
                Expression right = node.node("expression");
                if (comparable(left, right)) {
                    boolean literal = isStringLiteral(left) || isStringLiteral(right);
                    Set<Column> sink = literal && !wrappedSites.contains(node) ? unwrappedCompared : matchable;
                    allow(sink, left);
                    allow(sink, right);
                    match(counterparts, left, right);
                }
            } else if (node instanceof In in && in.node("query") == null) {
                if (allStringLiterals(in.list("expressions"))) {
                    allow(wrappedSites.contains(node) ? matchable : unwrappedCompared, in.node("this"));
                }
            } else if (node instanceof Is && node.node("expression") instanceof Null) {
                allow(matchable, node.node("this"));
            }
        }
        return new UsageIndex(readable, matchable, literalCompared, derivedInside, unnamed, unwrappedCompared,
                passedOn, counterparts);
    }

    /**
     * @param name  암호화·복호화 키가 걸린 물리 컬럼 이름(소문자)
     * @param owner 그 자리의 컬럼이 읽는 실테이블 컬럼 — 감싸기와 같은 해소다. 정하지 못했거나 SELECT 별칭으로
     *              닿았으면 {@code null}
     * @param mixed 집합 연산의 가지 중 하나가 그 자리에 키가 걸린 컬럼을 내보내거나, 한정자 없는 이름을 여러 소스 중
     *              하나가 키가 걸린 컬럼으로 내보내거나, 별칭 목록의 자리를 셀 수 없는데 그 안에 키가 걸린 컬럼이 있다 —
     *              {@code owner} 는 그 컬럼이다
     */
    private record Keyed(String name, boolean throughSelectAlias, ColumnOrigin.Origin owner, boolean mixed) {

        Keyed(String name, boolean throughSelectAlias, ColumnOrigin.Origin owner) {
            this(name, throughSelectAlias, owner, false);
        }
    }

    /** 값 전체를 맞춰보는 비교({@code matchable})에 든 컬럼의 상대가 문자열 값인가. */
    private static boolean comparedWithLiteral(Column column) {
        Expression comparison = column.parent();
        return comparison instanceof In || isStringLiteral(comparison.node("this"))
                || isStringLiteral(comparison.node("expression"));
    }

    /**
     * 암호화 컬럼과 맞춰보는 상대 컬럼 중 암호화 컬럼으로 확인되지 않는 첫 컬럼, 없으면 {@code null}.
     * {@code column} 자신이 다른 테이블의 같은 이름 평문 컬럼이면 평문끼리의 비교라 {@code null} 이다.
     */
    private static Column plainCounterpart(Column column, List<Column> counterparts, Map<Expression, Scope> scopes,
                                           Map<String, Map<String, String>> keysByTable,
                                           Map<String, Map<String, String>> decryptTargets) {
        Select select = enclosingSelect(column);
        Scope scope = select == null ? null : scopes.get(select);
        if (counterparts.isEmpty() || keyedOutput(column, scope, keysByTable, decryptTargets, false) == null) {
            return null;
        }
        for (Column counterpart : counterparts) {
            if (keyedOutput(counterpart, scope, keysByTable, decryptTargets, true) == null) {
                return counterpart;
            }
        }
        return null;
    }

    /** 소속 테이블에서 그 컬럼이 복호화 정책명만 있고 Encryption Key Name 은 없나 — 소속을 모르면 {@code false}. */
    private static boolean decryptOnly(ColumnOrigin.Origin owner, Map<String, Map<String, String>> keysByTable,
                                       Map<String, Map<String, String>> decryptTargets) {
        if (owner == null || owner.table() == null || owner.column() == null) {
            return false;
        }
        String table = owner.table().toLowerCase(Locale.ROOT);
        String column = owner.column().toLowerCase(Locale.ROOT);
        return !keysByTable.getOrDefault(table, Map.of()).containsKey(column)
                && decryptTargets.getOrDefault(table, Map.of()).containsKey(column);
    }

    /**
     * 그 자리의 값이 온 컬럼 중 키가 걸린 것 — 없으면 {@code null}. 적힌 이름, 파생 테이블·CTE 를 지난 원본
     * 이름({@link ColumnOrigin}, 감싸기·복호화 목록과 같은 해소), {@code ORDER BY}·{@code GROUP BY}·{@code HAVING}
     * 이 부른 SELECT 별칭이 가리키는 값의 컬럼을 모두 본다. 이름 하나만 보면 바꿔 부른 암호화 컬럼이 범위 비교·
     * 정렬·{@code MAX} 를 그대로 빠져나간다.
     */
    private static Keyed keyed(Column column, Map<Expression, Scope> scopes,
                               Set<String> wrappable, Set<String> outputOnly,
                               Map<String, Map<String, String>> keysByTable,
                               Map<String, Map<String, String>> decryptTargets) {
        Select select = null;
        boolean aliasable = false;
        for (Expression at = column.parent(); at != null; at = at.parent()) {
            if (at instanceof Order || at instanceof Group || at instanceof Having) {
                aliasable = true;
            }
            if (at instanceof Select enclosing) {
                select = enclosing;
                break;
            }
            if (at instanceof SetOperation) {
                select = outermostSelect(at);  // 집합 연산의 ORDER BY 는 첫 가지의 이름을 부른다
                break;
            }
        }
        Scope scope = select == null ? null : scopes.get(select);
        ColumnOrigin.Origin owner = scope == null ? null : ColumnOrigin.of(scope, column.qualifier(), column.name());

        Set<String> direct = new LinkedHashSet<>();
        names(column, scope, direct);
        Set<String> viaAlias = new LinkedHashSet<>();
        List<Column> aliased = new ArrayList<>();
        if (aliasable && select != null && (column.qualifier() == null || column.qualifier().isBlank())) {
            for (Expression projection : select.projections()) {
                if (projection instanceof Alias alias
                        && column.name().equalsIgnoreCase(aliasName(alias.node("alias")))) {
                    Expression value = alias.node("this");
                    List<Column> outputs = value instanceof Column inner ? List.of(inner) : Usage.of(value).outputs();
                    outputs.forEach(output -> names(output, scope, viaAlias));
                    aliased.addAll(outputs);
                }
            }
        }

        for (String name : direct) {
            if (wrappable.contains(name)) {
                return new Keyed(name, false, owner);
            }
        }
        for (String name : viaAlias) {
            if (wrappable.contains(name)) {
                return new Keyed(name, true, null);
            }
        }
        for (String name : direct) {
            if (outputOnly.contains(name)) {
                return new Keyed(name, false, owner);
            }
        }
        for (String name : viaAlias) {
            if (outputOnly.contains(name)) {
                return new Keyed(name, true, null);
            }
        }
        for (Map<String, Map<String, String>> keys : List.of(keysByTable, decryptTargets)) {
            ColumnOrigin.Origin mixed = owner != null ? null : mixedKey(column, scope, keys);
            if (mixed != null) {
                return new Keyed(mixed.column().toLowerCase(Locale.ROOT), false, mixed, true);
            }
            for (Column output : aliased) {
                mixed = mixedKey(output, scope, keys);
                if (mixed != null) {
                    return new Keyed(mixed.column().toLowerCase(Locale.ROOT), true, mixed, true);
                }
            }
        }
        return null;
    }

    /** 소속이 하나로 정해지지 않는 컬럼에 섞여 드는 값 중 키가 걸린 것 — 없으면 {@code null}. */
    private static ColumnOrigin.Origin mixedKey(Column column, Scope scope, Map<String, Map<String, String>> keys) {
        if (scope == null || column.name() == null || column.node("this") instanceof Star) {
            return null;
        }
        return keyedAmong(ColumnOrigin.candidates(scope, column.qualifier(), column.name()), keys);
    }

    private static void names(Column column, Scope scope, Set<String> into) {
        if (column.name() == null || column.node("this") instanceof Star) {
            return;
        }
        into.add(column.name().toLowerCase(Locale.ROOT));
        ColumnOrigin.Origin origin = scope == null ? null : ColumnOrigin.of(scope, column.qualifier(), column.name());
        if (origin != null) {
            into.add(origin.column().toLowerCase(Locale.ROOT));
        }
    }

    private static Map<Expression, Scope> scopeIndex(Expression parsed, Dialect dialect) {
        Map<Expression, Scope> index = new IdentityHashMap<>();
        ScopeBuilder.build(parsed, dialect).ifPresent(root -> {
            for (Scope scope : root.traverse()) {
                index.put(scope.expression(), scope);
            }
        });
        return index;
    }

    /**
     * SELECT 항목·{@code GROUP BY} 키 하나 안에서 컬럼이 어떻게 쓰이는지. 어느 목록에도 없는 컬럼은 이
     * 판정이 허용하지 않은 자리에 있다 — 조건 방향({@code CASE WHEN} 조건 등)이 따로 보거나 거부된다.
     *
     * @param outputs         값이 결과 칸으로 흘러나간다 — 복호화 대상
     * @param consumed        그 자리에서 쓰이고 끝난다 — 암호문끼리 맞춰보기·{@code COUNT}·{@code PARTITION BY}
     * @param literalCompared {@code DECODE}·simple {@code CASE} 에서 감싸지 않은 값과 맞춰본다
     * @param passedOn        내보낸 값이 {@code outputs}·{@code consumed} 의 자리로 가는 스칼라 서브쿼리의 SELECT
     * @param counterparts    {@code DECODE}·simple {@code CASE} 에서 그 컬럼과 맞춰보는 상대 컬럼들
     */
    private record Usage(List<Column> outputs, List<Column> consumed, List<Column> literalCompared,
                         List<Select> passedOn, Map<Column, List<Column>> counterparts) {

        static Usage of(Expression node) {
            Usage usage = new Usage(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                    new IdentityHashMap<>());
            usage.trace(node, usage.outputs);
            return usage;
        }

        private void trace(Expression node, List<Column> sink) {
            if (node instanceof Subquery subquery) {
                // 스칼라 서브쿼리가 내보내는 값은 그대로 이 칸의 값이다 — 여기서 멈추면 그 칸은 복호화 목록에도
                // 거부에도 걸리지 않아 암호문이 화면에 나간다. 그 SELECT 안의 다른 자리는 바깥 순회가 따로 본다.
                List<Select> branches = new ArrayList<>();
                branches(subquery, branches);
                passedOn.addAll(branches);
                if (sink == outputs) {
                    for (Select branch : branches) {
                        if (branch.projections().size() == 1) {
                            trace(branch.projections().get(0), sink);
                        }
                    }
                }
                return;
            }
            if (node == null || node instanceof Select) {
                return;  // 그 SELECT 는 바깥 순회가 따로 본다
            }
            if (node instanceof Column column) {
                if (!(column.node("this") instanceof Star)) {
                    sink.add(column);
                }
                return;
            }
            if (node instanceof Alias || node instanceof Paren) {
                trace(node.node("this"), sink);
                return;
            }
            if (node instanceof Case caseExpression) {
                boolean simple = caseExpression.node("this") != null;
                List<Expression> compared = new ArrayList<>();
                if (simple) {
                    compared.add(caseExpression.node("this"));
                }
                for (Expression branch : caseExpression.list("ifs")) {
                    // searched CASE 의 조건은 조건 방향이 감싸고 검증한다 — 여기서 허용하면 그 판정을 건너뛴다.
                    if (simple) {
                        compared.add(branch.node("this"));
                    }
                    trace(branch.node("true"), sink);
                }
                trace(caseExpression.node("default"), sink);
                compare(compared);
                return;
            }
            if (node instanceof If) {
                trace(node.node("true"), sink);
                trace(node.node("false"), sink);
                return;
            }
            if (node instanceof Anonymous decode && "DECODE".equalsIgnoreCase(decode.string("this"))
                    && decode.list("expressions").size() >= 3) {
                // DECODE(대상, 비교1, 결과1, 비교2, 결과2, …, [기본값])
                List<Expression> args = decode.list("expressions");
                List<Expression> compared = new ArrayList<>();
                compared.add(args.get(0));
                int at = 1;
                for (; at + 1 < args.size(); at += 2) {
                    compared.add(args.get(at));
                    trace(args.get(at + 1), sink);
                }
                if (at < args.size()) {
                    trace(args.get(at), sink);
                }
                compare(compared);
                return;
            }
            if (node instanceof Count) {
                for (Expression arg : node.children()) {
                    if (arg instanceof Distinct distinct) {
                        distinct.list("expressions").forEach(value -> trace(value, consumed));
                    } else {
                        trace(arg, consumed);
                    }
                }
                return;
            }
            if (node instanceof Window window) {
                // 같은 값끼리 묶기라 GROUP BY 와 같다. 창 안의 ORDER BY 는 보지 않는다 — 암호문 순서는 뜻이 없다.
                window.list("partition_by").forEach(key -> trace(key, consumed));
                trace(window.node("this"), sink);
                return;
            }
            if (node instanceof AggFunc) {
                return;  // MAX·MIN·SUM… — 암호문의 순서·크기는 원본과 무관하다
            }
            if (node instanceof Func || node instanceof DPipe) {
                for (Expression child : node.children()) {
                    trace(child, sink);
                }
            }
        }

        /**
         * 맞춰보는 상대가 모두 컬럼(암호문끼리인지는 {@link #plainCounterpart} 가 본다)이거나 {@code NULL} 이어야
         * 암호문 위에서 그대로 성립한다.
         *
         * @param operands 첫 항목이 대상, 나머지가 대상과 하나씩 맞춰보는 값
         */
        private void compare(List<Expression> operands) {
            boolean columnsOnly = true;
            for (Expression operand : operands) {
                if (!(operand instanceof Column) && !(operand instanceof Null)) {
                    columnsOnly = false;
                }
            }
            for (Expression operand : operands) {
                // NULL 하고만 맞춰보는 서브쿼리 — 암호문이어도 없는 값은 없다
                if (operand instanceof Subquery
                        && operands.stream().allMatch(other -> other == operand || other instanceof Null)) {
                    branches(operand, passedOn);
                }
                if (operand instanceof Column column) {
                    (columnsOnly ? consumed : literalCompared).add(column);
                }
            }
            if (columnsOnly) {
                for (int at = 1; at < operands.size(); at++) {
                    match(counterparts, operands.get(0), operands.get(at));
                }
            }
        }
    }

    private static void allow(Set<Column> allowed, Expression node) {
        if (node instanceof Column column) {
            allowed.add(column);
        }
    }

    private static void match(Map<Column, List<Column>> counterparts, Expression left, Expression right) {
        if (left instanceof Column one && right instanceof Column other) {
            counterparts.computeIfAbsent(one, key -> new ArrayList<>()).add(other);
            counterparts.computeIfAbsent(other, key -> new ArrayList<>()).add(one);
        }
    }

    /** 반대편이 컬럼(암호문끼리인지는 {@link #plainCounterpart} 가 본다)이거나 문자열 리터럴(감싸진다)일 때만 맞춰볼 수 있다. */
    private static boolean comparable(Expression left, Expression right) {
        if (left == null || right == null) {
            return false;
        }
        return (left instanceof Column || isStringLiteral(left))
                && (right instanceof Column || isStringLiteral(right));
    }

    private static boolean allStringLiterals(List<Expression> values) {
        if (values.isEmpty()) {
            return false;
        }
        for (Expression value : values) {
            if (!isStringLiteral(value)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isStringLiteral(Expression node) {
        return node instanceof Literal literal && literal.isString();
    }

    // -- 복호화 목록 (출력 방향) -----------------------------------------

    /**
     * 최외곽 SELECT 의 투영을 훑어 복호화 대상만 고른다 — 집합 연산이면 가지마다. 조건 방향(감싸기)과
     * <b>보는 절이 다르다</b> — 여기는 SELECT, 저기는 WHERE 다.
     *
     * <p>같은 컬럼을 두 번 뽑으면 별칭 둘 다 담는다. 소속 테이블을 확정하지 못한 자리는 담지 않는다
     * — 여기서 틀리면 평문 컬럼을 복호화하라고 시켜 멀쩡한 값이 깨진다. 다만 그 이름이 복호화 대상 컬럼의
     * 이름이면 거부한다 — 빼면 실패 대신 암호문이 화면에 그대로 나간다.
     *
     * <p>자리 번호는 <b>별표가 하나도 없을 때만</b> 매긴다. {@code t.*} 가 몇 개로 펴질지는 그 테이블의
     * DDL 이 정하므로, 하나라도 섞이면 그 뒤 자리의 번호가 통째로 어긋난다 — 어긋난 번호는 문법 오류가
     * 아니라 <b>엉뚱한 컬럼을 복호화</b>하는 조용한 오답이 된다. 그래서 세다 마는 것보다 안 세는 편이 낫다.
     */
    private static Decrypts decryptColumns(Expression parsed, String source, Dialect dialect,
                                           Map<String, Map<String, String>> targets,
                                           Map<String, Map<String, String>> physicalColumns) {
        if (targets.isEmpty()) {
            return Decrypts.NONE;
        }
        Scope root = ScopeBuilder.build(parsed, dialect).orElse(null);
        if (root == null) {
            return Decrypts.NONE;
        }
        List<Select> branches = outputSelects(parsed);
        if (branches.isEmpty()) {
            return Decrypts.NONE;
        }
        Map<Expression, Scope> scopes = new IdentityHashMap<>();
        for (Scope scope : root.traverse()) {
            scopes.put(scope.expression(), scope);
        }
        Select first = branches.get(0);
        Scope firstScope = scopes.get(first);
        List<DecryptColumn> out = new ArrayList<>();
        if (firstScope != null) {
            Decrypts firstColumns = branchColumns(first, firstScope, source, dialect, targets, physicalColumns);
            if (firstColumns.rejection() != null) {
                return firstColumns;
            }
            out.addAll(firstColumns.columns());
        }

        // 집합 연산의 뒤 가지도 같은 결과 칸에 값을 붓는다 — 첫 가지만 보면 뒤 가지의 암호화 컬럼이 목록에서
        // 빠져 실패 대신 암호문이 화면에 나간다. 결과 이름은 첫 가지가 정하므로 자리 번호로 맞춘다.
        boolean merged = false;
        for (Select branch : branches.subList(1, branches.size())) {
            Scope scope = scopes.get(branch);
            if (scope == null) {
                continue;
            }
            Decrypts listed = branchColumns(branch, scope, source, dialect, targets, physicalColumns);
            if (listed.rejection() != null) {
                return listed;
            }
            for (DecryptColumn column : listed.columns()) {
                if (column.index() == null || hasStar(first.projections())) {
                    return Decrypts.rejected("집합 연산(UNION 등)의 가지에 * 가 섞여 암호화 컬럼 '"
                            + column.sourceColumn() + "' 이 결과의 몇 번째 칸인지 짚을 수 없습니다"
                            + " - 모든 가지에서 컬럼을 나열해 주세요.");
                }
                DecryptColumn placed = null;
                for (DecryptColumn existing : out) {
                    if (column.index().equals(existing.index())) {
                        placed = existing;
                        break;
                    }
                }
                if (placed == null) {
                    out.add(new DecryptColumn(column.index(),
                            resultName(first, column.index(), column.resultColumn(), source, dialect),
                            column.sourceColumn(), column.decryptKeyName()));
                    merged = true;
                } else if (!placed.decryptKeyName().equals(column.decryptKeyName())) {
                    // 칸 하나에 정책명 하나다 — 가지마다 다른 이름으로 풀어야 하는 칸은 게이트웨이에 실을 수 없다.
                    return Decrypts.rejected("집합 연산(UNION 등)의 " + (column.index() + 1)
                            + " 번째 칸에 Decryption Key Name 이 서로 다른 컬럼('" + placed.sourceColumn()
                            + "', '" + column.sourceColumn() + "')이 모입니다 - 한 칸에는 같은 Decryption Key Name 의 컬럼만 모아 주세요.");
                }
            }
        }
        if (merged) {
            out.sort((a, b) -> Integer.compare(a.index(), b.index()));
        }
        return new Decrypts(out, null);
    }

    /** @param rejection {@code null} 이 아니면 이 SQL 을 실행해서는 안 된다 */
    private record Decrypts(List<DecryptColumn> columns, String rejection) {

        static final Decrypts NONE = new Decrypts(List.of(), null);

        static Decrypts rejected(String reason) {
            return new Decrypts(List.of(), reason);
        }
    }

    /** 결과 칸을 채우는 SELECT 하나의 투영에서 복호화 대상을 고른다 — 자리 번호는 그 SELECT 안의 번호다. */
    private static Decrypts branchColumns(Select select, Scope scope, String source, Dialect dialect,
                                          Map<String, Map<String, String>> targets,
                                          Map<String, Map<String, String>> physicalColumns) {
        List<Expression> projections = select.projections();
        boolean numbered = !hasStar(projections);

        List<DecryptColumn> out = new ArrayList<>();
        for (int position = 0; position < projections.size(); position++) {
            Expression projection = projections.get(position);
            String alias = projection instanceof Alias aliased
                    ? aliasName(aliased.node("alias")) : null;
            Expression inner = projection instanceof Alias aliased
                    ? aliased.node("this") : projection;

            if (inner instanceof Star) {
                ColumnOrigin.Origin unsettled = keyedAmong(ColumnOrigin.unsettledStar(scope, null), targets);
                if (unsettled != null) {
                    return unsettledStarRejection(unsettled);
                }
                expandStar(scope, null, dialect, targets, physicalColumns, out);
                continue;
            }
            if (!(inner instanceof Column column)) {
                List<Column> outputs = Usage.of(inner).outputs();
                for (Column output : outputs) {
                    // 스칼라 서브쿼리가 내보낸 컬럼은 derivedOutput 처럼 그 서브쿼리의 FROM 으로 판정한다
                    if (unsettled(ownScope(output, scope), targets, output)) {
                        return unsettledRejection(output);
                    }
                }
                DecryptColumn derived = derivedOutput(scope, targets, outputs,
                        numbered ? position : null, alias != null ? alias : sourceText(inner, source, dialect));
                if (derived != null) {
                    out.add(derived);
                }
                continue;
            }
            if (column.node("this") instanceof Star) {
                ColumnOrigin.Origin unsettled = keyedAmong(
                        ColumnOrigin.unsettledStar(scope, column.qualifier()), targets);
                if (unsettled != null) {
                    return unsettledStarRejection(unsettled);
                }
                expandStar(scope, column.qualifier(), dialect, targets, physicalColumns, out);
                continue;
            }
            String name = column.name();
            if (name == null) {
                continue;
            }
            // 실테이블에서 멈추지 않는다 — 인라인 뷰·CTE 를 지나 안쪽 실테이블까지 본다.
            ColumnOrigin.Origin origin = ColumnOrigin.of(scope, column.qualifier(), name);
            if (origin == null && unsettled(scope, targets, column)) {
                return unsettledRejection(column);
            }
            String decKey = origin == null ? null : decKeyFor(targets, origin.table(), origin.column());
            if (decKey == null) {
                continue;
            }
            out.add(new DecryptColumn(numbered ? position : null,
                    alias != null ? alias : name, origin.column(), decKey));
        }
        return new Decrypts(out, null);
    }

    /**
     * 소속 테이블을 확정하지 못했는데 이름이 어느 테이블의 복호화 대상 컬럼 이름이거나 집합 연산의 가지가 그런 컬럼을
     * 내보내는 자리 — 조인에서 한정자를 뺐거나 집합 연산을 감싼 파생 테이블에서 읽었다. 파생 테이블이 계산해 내보낸
     * 값은 소속이 정해진 것으로 본다 — 그 값이 암호화 컬럼을 가공한 것이면 사용처 검증이 이미 거부했다.
     */
    private static boolean unsettled(Scope scope, Map<String, Map<String, String>> targets, Column column) {
        String name = column.name();
        if (name == null || ColumnOrigin.of(scope, column.qualifier(), name) != null
                || ColumnOrigin.computed(scope, column.qualifier(), name) != null) {
            return false;
        }
        String key = name.toLowerCase(Locale.ROOT);
        for (Map<String, String> columns : targets.values()) {
            if (columns.containsKey(key)) {
                return true;
            }
        }
        return mixedKey(column, scope, targets) != null;
    }

    private static Decrypts unsettledRejection(Column column) {
        return Decrypts.rejected("Decryption Key Name 이 걸린 컬럼일 수 있는 '" + column.name()
                + "' 의 소속 테이블을 확정할 수 없습니다 (조인에서 테이블 별칭을 뺐거나, 집합 연산을 감싼 파생 테이블·CTE"
                + " 에서 읽었거나, * 나 실제 테이블에 컬럼 별칭 목록을 붙였습니다)."
                + " 테이블 별칭을 붙여 실제 테이블의 컬럼을 직접 조회하도록 SQL 을 바꿔 주세요.");
    }

    private static Decrypts unsettledStarRejection(ColumnOrigin.Origin origin) {
        return Decrypts.rejected("* 가 Decryption Key Name 이 걸린 컬럼 '" + origin.column()
                + "' 을 내보낼 수 있는데 그 값이 어느 결과 칸으로 나가는지 확정할 수 없습니다 (집합 연산을 감싼 파생 테이블·CTE"
                + " 를 * 로 펼쳤거나, 그 안의 조인에서 테이블 별칭을 뺐거나, * 나 실제 테이블에 컬럼 별칭 목록을 붙였습니다)."
                + " 집합 연산을 맨 바깥에 두고 각 SELECT 에서 실제 테이블의 컬럼을 테이블 별칭과 함께 나열해 주세요.");
    }

    /** 집합 연산의 결과 이름은 첫 가지의 그 자리가 정한다. 첫 가지에 그 자리가 없으면(DB 가 거부할 문장) fallback 이다. */
    private static String resultName(Select first, int index, String fallback, String source, Dialect dialect) {
        List<Expression> projections = first.projections();
        if (index >= projections.size()) {
            return fallback;
        }
        Expression projection = projections.get(index);
        if (projection instanceof Alias alias) {
            String name = aliasName(alias.node("alias"));
            if (name != null) {
                return name;
            }
        }
        if (projection instanceof Column column && column.name() != null) {
            return column.name();
        }
        return sourceText(projection, source, dialect);
    }

    /**
     * 함수로 가공한 칸 — 값이 흘러나오는 암호화 컬럼이 하나라도 있으면 그 칸을 통째로 풀게 한다. 칸에 평문이
     * 섞여도({@code NVL(enc, '없음')}) 빼지 않는다 — 빼면 실패 대신 암호문이 화면에 그대로 나간다.
     */
    private static DecryptColumn derivedOutput(Scope scope, Map<String, Map<String, String>> targets,
                                               List<Column> outputs, Integer index, String resultColumn) {
        for (Column column : outputs) {
            if (column.name() == null) {
                continue;
            }
            ColumnOrigin.Origin origin = ColumnOrigin.of(ownScope(column, scope), column.qualifier(), column.name());
            String decKey = origin == null ? null : decKeyFor(targets, origin.table(), origin.column());
            if (decKey != null) {
                // 칸 하나에 정책명 하나다. 정책명이 다른 컬럼이 섞이면({@code COALESCE(enc_c, enc_d)}) 첫
                // 컬럼 것을 싣는다 — 실제로 풀리지 않으면 게이트웨이 복호화 실패로 드러난다.
                return new DecryptColumn(index, resultColumn, origin.column(), decKey);
            }
        }
        return null;
    }

    /**
     * 스칼라 서브쿼리가 내보낸 컬럼은 그 서브쿼리의 FROM 으로 푼다 — 바깥 블록으로 풀면 한정자 없는 이름이 바깥
     * 테이블의 같은 이름 컬럼으로 읽힌다. 찾지 못하면 {@code null} 이라 칸에 싣지 않는다.
     */
    private static Scope ownScope(Column column, Scope scope) {
        Select owner = enclosingSelect(column);
        if (owner == null || owner == scope.expression()) {
            return scope;
        }
        for (Scope inner : scope.traverse()) {
            if (inner.expression() == owner) {
                return inner;
            }
        }
        return null;
    }

    private static Select enclosingSelect(Expression node) {
        for (Expression at = node.parent(); at != null; at = at.parent()) {
            if (at instanceof Select select) {
                return select;
            }
        }
        return null;
    }

    /** 별칭 없는 식의 결과 이름은 DB 가 정한다 — 번호로 짚을 때만 쓰이니 원문을 그대로 싣는다. */
    private static String sourceText(Expression node, String source, Dialect dialect) {
        if (node.hasSpan() && node.end() <= source.length()) {
            return source.substring(node.start(), node.end());
        }
        return node.sql(dialect);
    }

    /** 별표가 하나라도 있으면 그 뒤 자리의 번호를 셀 수 없다 — 몇 개로 펴질지 모르기 때문이다. */
    private static boolean hasStar(List<Expression> projections) {
        for (Expression projection : projections) {
            Expression inner = projection instanceof Alias alias ? alias.node("this") : projection;
            if (inner instanceof Star
                    || (inner instanceof Column column && column.node("this") instanceof Star)) {
                return true;
            }
        }
        return false;
    }

    /** {@code SELECT *} · {@code t.*} — 인라인 뷰·CTE 같은 파생 테이블을 거쳐도 안쪽 실테이블까지 펼친다. */
    private static void expandStar(Scope scope, String qualifier, Dialect dialect,
                                   Map<String, Map<String, String>> targets,
                                   Map<String, Map<String, String>> physicalColumns, List<DecryptColumn> out) {
        for (ColumnOrigin.StarOrigin origin : ColumnOrigin.star(scope, qualifier)) {
            if (origin.outputColumn() != null) {
                // 파생 테이블이 이름을 붙여 내보낸 컬럼 하나
                String decKey = decKeyFor(targets, origin.table(), origin.sourceColumn());
                if (decKey != null) {
                    out.add(new DecryptColumn(null, origin.outputColumn(), origin.sourceColumn(), decKey));
                }
                continue;
            }
            String table = origin.table().toLowerCase(Locale.ROOT);
            Map<String, String> columns = targets.get(table);
            if (columns == null) {
                continue;
            }
            Map<String, String> spellings = physicalColumns.getOrDefault(table, Map.of());
            for (Map.Entry<String, String> column : columns.entrySet()) {
                if (!UNDECIDED.equals(column.getValue())) {
                    String physical = spellings.getOrDefault(column.getKey(), column.getKey());
                    out.add(new DecryptColumn(null, folded(physical, dialect), physical, column.getValue()));
                }
            }
        }
    }

    /**
     * 별표로 펴진 칸은 번호 없이 이름으로만 찾히고, 그 이름은 SQL 에 적힌 적이 없어 DB 가 붙인다 — 인용 없는
     * 식별자를 방언대로 접은 것이다(Oracle 이면 대문자). 인용해 만든 대소문자 섞인 컬럼은 여기서 어긋나지만,
     * 접지 않으면 흔한 쪽이 어긋난다.
     */
    private static String folded(String name, Dialect dialect) {
        return switch (dialect.unquotedFolding()) {
            case LOWER -> name.toLowerCase(Locale.ROOT);
            case UPPER -> name.toUpperCase(Locale.ROOT);
            case NONE -> name;
        };
    }

    private static String aliasName(Expression node) {
        return node instanceof Identifier identifier ? identifier.name() : null;
    }

    /** 복호화 대상이 아니거나 어느 테이블의 정책인지 정할 수 없으면 {@code null} — 평문을 풀면 값이 깨진다. */
    private static String decKeyFor(Map<String, Map<String, String>> targets, String table, String column) {
        Map<String, String> columns = targets.get(table.toLowerCase(Locale.ROOT));
        String decKey = columns == null ? null : columns.get(column.toLowerCase(Locale.ROOT));
        return UNDECIDED.equals(decKey) ? null : decKey;
    }

    /** 결과 칸을 채우는 SELECT 들 — 집합 연산이면 가지마다 하나이고, 첫 원소가 결과 이름을 정하는 첫 가지다. */
    private static List<Select> outputSelects(Expression parsed) {
        List<Select> out = new ArrayList<>();
        Expression body = unwrapSubquery(parsed);
        if (body instanceof SetOperation) {
            branches(body, out);
            return out;
        }
        Select select = outermostSelect(parsed);
        if (select != null) {
            out.add(select);
        }
        return out;
    }

    private static void branches(Expression node, List<Select> out) {
        Expression body = unwrapSubquery(node);
        if (body instanceof SetOperation setOperation) {
            branches(setOperation.left(), out);
            branches(setOperation.right(), out);
        } else if (body instanceof Select select) {
            out.add(select);
        }
    }

    private static Expression unwrapSubquery(Expression node) {
        Expression at = node;
        while (at instanceof Subquery) {
            at = at.node("this");
        }
        return at;
    }

    /** UNION 이면 첫 가지 — 결과 컬럼 이름을 정하는 것이 그쪽이다. */
    private static Select outermostSelect(Expression parsed) {
        if (parsed instanceof Select select) {
            return select;
        }
        for (Expression node : parsed.walk()) {
            if (node instanceof Select select) {
                return select;
            }
        }
        return null;
    }

    /** 테이블(소문자) → 복호화 대상 물리 컬럼(소문자) → 복호화 정책명. {@code dec_key} 가 없는 컬럼은 담지 않는다. */
    private static Map<String, Map<String, String>> decryptTargets(Map<String, Object> manifest) {
        return keysByTable(manifest, "dec_key");
    }

    /** 테이블(소문자) → 컬럼(소문자) → SL 에 적힌 물리 컬럼명. 같은 이름의 테이블이 여럿이면 먼저 적힌 쪽이다. */
    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, String>> physicalColumns(Map<String, Object> manifest) {
        Map<String, Map<String, String>> out = new HashMap<>();
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> models)) {
            return out;
        }
        for (Object entry : models) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> model = (Map<String, Object>) raw;
            for (String name : tableNames(model)) {
                Map<String, String> columns = out.computeIfAbsent(name, k -> new HashMap<>());
                for (Map<String, Object> element : ManifestColumns.withInactive(model)) {
                    String column = text(element.get("column"));
                    if (column != null) {
                        columns.putIfAbsent(column.toLowerCase(Locale.ROOT), column);
                    }
                }
            }
        }
        return out;
    }

    /**
     * 이 자리에서 감쌀 값을 {@code byId} 에 담는다.
     *
     * @return 거부 사유. {@code null} 이면 통과(감쌀 대상이 아니어서 통과한 경우 포함)
     */
    private static String collect(Site site, Map<String, Map<String, String>> keysByTable,
                                  Map<Integer, List<String>> byId, List<Applied> applied) {
        String column = site.column() == null ? null : site.column().column();
        if (column == null) {
            return null;
        }
        String table = site.column().table();
        String columnKey = column.toLowerCase(Locale.ROOT);

        if (table == null) {
            // 별칭을 실테이블로 환원하지 못한 자리(CTE·파생테이블). "main DB 다" 가 아니라 "모른다" 라,
            // 그 컬럼명이 어딘가 암호화 컬럼이면 감싸야 하는 자리인지 아닌지를 단정할 수 없다.
            if (knownEncColumn(keysByTable, columnKey)) {
                return "암호화 컬럼일 수 있는 '" + column + "' 의 소속 테이블을 확정할 수 없습니다"
                        + " (CTE·파생 테이블). 실제 테이블을 직접 조회하도록 SQL 을 바꿔주세요.";
            }
            return null;
        }

        Map<String, String> columns = keysByTable.get(table.toLowerCase(Locale.ROOT));
        String encKey = columns == null ? null : columns.get(columnKey);
        if (encKey == null) {
            return null;  // 평문 컬럼 — 대상이 아니다
        }
        if (UNDECIDED.equals(encKey)) {
            return "이름이 '" + table + "' 인 테이블이 여럿이고 컬럼 '" + column + "' 의 Encryption Key Name 이 서로 달라"
                    + " 어느 이름으로 감쌀지 정할 수 없습니다.";
        }

        // 암호문끼리의 비교라 값을 통째로 맞춰보는 것만 성립한다. 부분 일치는 감싸도 뜻이 맞지
        // 않는데 문법은 멀쩡해서, 실행하면 예외 없이 0 건이 나온다.
        if ("LIKE".equals(site.op()) || "ILIKE".equals(site.op())) {
            return "암호화 컬럼 '" + table + "." + column + "' 에는 부분 일치(LIKE)를 쓸 수 없습니다"
                    + " — 값 전체가 일치하는 조건(=, IN)으로 바꿔주세요.";
        }

        List<String> tokens = new ArrayList<>(site.literals().size());
        for (String literal : site.literals()) {
            if (literal == null) {
                return "암호화 컬럼 '" + table + "." + column + "' 의 조건 값을 읽지 못했습니다.";
            }
            if (literal.contains("{{") || literal.contains(TOKEN_SUFFIX)) {
                // 값 안의 }} 가 토큰을 먼저 닫아 뒷부분이 SQL 본문으로 새어 나간다.
                return "암호화 컬럼 '" + table + "." + column + "' 의 조건 값에 '{{' 또는 '}}' 를 쓸 수 없습니다.";
            }
            tokens.add(TOKEN_PREFIX + encKey + TOKEN_INFIX + literal + TOKEN_SUFFIX);
        }
        if (tokens.isEmpty()) {
            return null;
        }
        byId.put(site.siteId(), tokens);
        applied.add(new Applied(table, column, encKey, tokens.size()));
        return null;
    }

    private static boolean knownEncColumn(Map<String, Map<String, String>> keysByTable, String columnKey) {
        for (Map<String, String> columns : keysByTable.values()) {
            if (columns.containsKey(columnKey)) {
                return true;
            }
        }
        return false;
    }

    // -- manifest ------------------------------------------------------

    /**
     * 그 물리 컬럼에 암호화나 복호화 키가 걸렸나 — 같은 이름의 semantic table 끼리 갈려 정할 수 없어도 걸린 것으로 본다. 표시 단계를
     * 거치지 않고 SQL 을 짓는 자리가 그 컬럼을 거르기·정렬·값 목록에서 받을지 가른다.
     */
    public static boolean isKeyed(Map<String, Object> manifest, String table, String column) {
        return Keys.of(manifest).isKeyed(table, column);
    }

    /**
     * 테이블(소문자) → 컬럼(소문자) → 암호화 키. {@code enc_key} 가 없는 컬럼은 담지 않는다 —
     * 이 맵의 크기가 곧 "이 배포가 암호화를 쓰는가" 다.
     *
     * <p>테이블 키는 물리 이름({@code node_relation.alias})과 semantic table 이름 <b>둘 다</b>로 넣는다.
     * SL 전개가 semantic table 이름을 물리 이름으로 바꿔 주지만, 전개가 일어나지 않은 SQL 도 이 단계를 지난다.
     */
    private static Map<String, Map<String, String>> encKeys(Map<String, Object> manifest) {
        return keysByTable(manifest, "enc_key");
    }

    /**
     * 테이블(소문자) → 컬럼(소문자) → {@code keyField} 의 값. 같은 이름으로 불리는 semantic table 이 여럿(한 소스의 다른 schema,
     * 또는 다른 소스)인데 한 컬럼의 값이 갈리면 — 한쪽만 키가 있거나 키가 서로 다르면 — {@link #UNDECIDED} 다. SQL 의
     * 컬럼 소속은 테이블 이름까지만 풀려 그 자리가 어느 테이블인지 모르고, 아무 쪽 키나 쓰면 다른 테이블의 값이
     * 엉뚱한 키로 감싸지거나 풀린다.
     */
    @SuppressWarnings("unchecked")
    private static Map<String, Map<String, String>> keysByTable(Map<String, Object> manifest, String keyField) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        Map<String, Set<String>> unkeyed = new HashMap<>();
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> models)) {
            return out;
        }
        for (Object entry : models) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> model = (Map<String, Object>) raw;
            Map<String, String> keyed = new LinkedHashMap<>();
            Set<String> plain = new LinkedHashSet<>();
            // 질의 표면에서 내려간 열도 남은 키가 걸린다 — 허용 모드에서는 그 열이 실행될 수 있다.
            for (Map<String, Object> element : ManifestColumns.withInactive(model)) {
                // 물리 컬럼명이 없으면 감쌀 자리를 짚을 수 없다 — SQL 에 나오는 이름이 그것이다.
                String column = text(element.get("column"));
                if (column == null) {
                    continue;
                }
                String key = text(element.get(keyField));
                if (key != null) {
                    keyed.put(column.toLowerCase(Locale.ROOT), key);
                } else {
                    plain.add(column.toLowerCase(Locale.ROOT));
                }
            }
            for (String name : tableNames(model)) {
                Map<String, String> columns = out.computeIfAbsent(name, k -> new LinkedHashMap<>());
                Set<String> seenPlain = unkeyed.computeIfAbsent(name, k -> new HashSet<>());
                keyed.forEach((column, key) -> columns.merge(column,
                        seenPlain.contains(column) ? UNDECIDED : key,
                        (before, now) -> before.equals(now) ? before : UNDECIDED));
                for (String column : plain) {
                    seenPlain.add(column);
                    columns.computeIfPresent(column, (k, v) -> UNDECIDED);
                }
            }
        }
        out.values().removeIf(Map::isEmpty);
        return out;
    }

    // 소스를 안 밝힌 semantic table 은 어느 소스에도 맞는 것으로 둔다 — Access Rule 색인과 같은 판정이다.
    private static Map<String, Object> onSource(Map<String, Object> manifest, Object sourceId) {
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> models)) {
            return manifest;
        }
        List<Object> kept = new ArrayList<>(models.size());
        for (Object entry : models) {
            Object owner = entry instanceof Map<?, ?> model ? model.get("universe_source_id") : null;
            if (owner == null || String.valueOf(owner).equals(String.valueOf(sourceId))) {
                kept.add(entry);
            }
        }
        Map<String, Object> filtered = new HashMap<>(manifest);
        filtered.put("semantic_tables", kept);
        return filtered;
    }

    @SuppressWarnings("unchecked")
    private static List<String> tableNames(Map<String, Object> model) {
        List<String> names = new ArrayList<>(2);
        if (model.get("node_relation") instanceof Map<?, ?> relation) {
            String alias = text(((Map<String, Object>) relation).get("alias"));
            if (alias != null) {
                names.add(alias.toLowerCase(Locale.ROOT));
            }
        }
        String name = text(model.get("name"));
        if (name != null && !names.contains(name.toLowerCase(Locale.ROOT))) {
            names.add(name.toLowerCase(Locale.ROOT));
        }
        return names;
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }
}
