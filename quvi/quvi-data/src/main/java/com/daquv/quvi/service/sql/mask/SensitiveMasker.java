package com.daquv.quvi.service.sql.mask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.service.sl.codemapping.ReverseCodeMappingApplier;
import com.daquv.quvi.service.sl.manifest.ManifestColumns;
import com.daquv.quvi.service.sql.ResultPresentation;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;

/**
 * 결과 캐리어에서 민감 컬럼의 값을 가린 <b>사본</b>을 만든다 — 원본 캐리어는 건드리지 않는다.
 *
 * <p>사본인 것이 이 클래스의 핵심 계약이다. agent 는 원본을 봐야 하고(다음 반복의 도구
 * 결과), 가린 것은 <b>남는 기록</b>에만 간다. 역매핑({@code ReverseCodeMappingApplier})이
 * in-place 인 것과 반대인 이유가 이것이다.
 *
 * <p>두 진입점을 둔다: 전량이 힙에 있으면 {@link #mask} 한 방에, streaming spill 은
 * {@link #newBatchMasker} 로 받은 {@link BatchMasker} 를 batch 마다 — 같은 판정 코어를 공유한다.
 *
 * <p><b>Masking 은 접근 통제가 아니다.</b> agent 가 원본을 보므로 답변 문장·차트 라벨로 값이 다시 나올
 * 수 있고, 그 경로는 {@link #redact} 의 문자열 치환으로만 좁힌다(부분 문자열·형식 변형은 놓친다).
 * "그 사람이 값을 알 수 없게" 가 필요하면 Access Rule(column)이 그 몫이다.
 */
public final class SensitiveMasker {

    /**
     * 치환 재료로 삼을 최소 길이 — <b>값의 출처(직접 민감 / 파생)와 무관하게</b> 값의 모양으로만 정한다.
     *
     * <ul>
     *   <li>한 글자 값은 늘 제외한다 — {@code M}·{@code 1} 을 문장에서 치환하면 {@code gender = 'M'}·
     *       {@code LIMIT 1}·"총 1 건" 이 함께 망가진다.</li>
     *   <li>숫자로만 된 값은 {@link #NUMERIC_MIN_LENGTH} 자리부터 — {@code 100}·{@code 12} 는
     *       금액·건수로 문장에 흔하다. 네 자리부터는 원본 조각(주민번호 앞자리·계좌 뒷자리)일
     *       가능성이 우연보다 크다.</li>
     *   <li>그 밖의 값(글자나 기호가 든 값)은 {@link #TEXT_MIN_LENGTH} 글자부터 — 두 글자 이름({@code 김구})도,
     *       {@code 0.5}·{@code -12} 도 치환한다.</li>
     * </ul>
     * 무관한 낱말 한가운데서 걸리는 것은 하한이 아니라 낱말 경계가 막는다. 하한은 <b>문장 치환</b>에만
     * 걸리고 표의 Masking(자리)에는 걸리지 않는다.
     */
    private static final int TEXT_MIN_LENGTH = 2;
    private static final int NUMERIC_MIN_LENGTH = 4;

    private static final Pattern DIGITS_ONLY = Pattern.compile("\\d+");

    /**
     * 이 원본 값을 문장 치환 재료로 삼는가 — {@link #TEXT_MIN_LENGTH}·{@link #NUMERIC_MIN_LENGTH} 규칙.
     * 값을 걷는 자리와 치환하는 자리가 <b>같은 판정</b>을 쓴다: 걷을 때 거르면 체크포인트·정규식이 작아지고,
     * 치환할 때 한 번 더 거르면 밖에서 들어온 값 집합(승계 복원)도 같은 규칙을 탄다.
     */
    static boolean isRedactable(String original) {
        if (original == null || original.length() < TEXT_MIN_LENGTH) {
            return false;
        }
        if (!DIGITS_ONLY.matcher(original).matches()) {
            return true;
        }
        return original.length() >= NUMERIC_MIN_LENGTH;
    }

    /**
     * 한 turn 이 문장 치환에 쓸 수 있는 값 개수 상한. 넘으면 치환을 <b>포기하지 않고</b> 본문을
     * 통째로 버린다({@link #OVERFLOW_MARKER}) — 수만 개의 대안을 담은 정규식은 문장마다 초를
     * 먹고, 그렇다고 치환을 건너뛰면 그 turn 의 기록이 전부 원본으로 남는다.
     */
    public static final int MAX_REDACT_VALUES = 10_000;

    /** 값이 너무 많아 본문을 저장하지 않았다는 표시. 저장분에 본문 대신 이것이 앉는다. */
    public static final String OVERFLOW_MARKER = "[Masking: 민감 값이 너무 많아 본문을 저장하지 않았습니다]";

    /**
     * 재개한 turn 이 앞선 실행의 Masking 기록을 되살리지 못해 본문을 저장하지 않았다는 표시.
     * {@link #OVERFLOW_MARKER} 와 문구를 가른다 — 운영자가 trace 에서 보는 원인이 다르다(하나는 값이
     * 너무 많았고, 하나는 그 기록이 생기기 전 체크포인트를 이어받았다).
     */
    public static final String RESTORE_FAILED_MARKER = "[Masking: Masking 기록을 복원하지 못해 본문을 저장하지 않았습니다]";

    /** 여러 문장을 한 본문으로 이어 판정에 넘길 때 문장 사이에 두는 구분 — {@code *} 가 어느 테이블을 읽는지는 문장마다 본다. */
    public static final String STATEMENT_BREAK = ";\n";

    // SELECT 목록의 * · t.* 만 — COUNT(*) 와 곱셈은 아니다.
    private static final Pattern PROJECTED_STAR =
            Pattern.compile("(?i)(?:\\bselect(?:\\s+(?:distinct|all|top\\s+\\d+))?|[,.]|\\*/)\\s*\\*");

    // 문장이 어느 방언인지 이 판정은 받지 않는다 — 차례로 대 보아 처음 읽는 것을 쓴다.
    private static final List<Dialect> DIALECTS = List.of("postgres", "oracle", "tsql", "mysql", "bigquery",
            "snowflake", "databricks", "duckdb", "clickhouse", "db2", "sybase", "sap_iq", "cubrid", "sqlite")
            .stream().map(Dialect::of).toList();

    private SensitiveMasker() {
    }

    /**
     * @param result       가린 사본. 가릴 것이 없으면 입력과 같은 참조다(참조 동일성이 곧 무변경 신호).
     * @param maskedValues 가려진 <b>원본</b> 값 → 그 자리에 들어간 가린 값. 삽입 순서 보존.
     *                     {@link #redact} 가 이것으로 문장을 치환한다.
     */
    public record Masked(SqlResult result, Map<String, String> maskedValues) {

        public Masked {
            maskedValues = maskedValues == null ? Map.of() : maskedValues;
        }

        public boolean isEmpty() {
            return maskedValues.isEmpty();
        }
    }

    /**
     * 이 version 에서 무엇이 민감 컬럼인가. manifest 1회 해석의 결과물이며 배치마다 재사용한다.
     *
     * @param sensitive 물리 컬럼명(소문자) → Masking Format
     * @param known     manifest 가 아는 물리 컬럼명(소문자) 전체 — 민감 여부 무관.
     *                  결과 컬럼이 "아는 평문 컬럼" 인지 "되짚지 못한 파생식" 인지를 가른다.
     * @param sensitiveTables 민감 컬럼이 있는 실테이블(소문자, 한정자 없음) — 이 테이블의 {@code *} 는 민감 컬럼을 짚은 것이다
     */
    public record Catalog(Map<String, MaskFormat> sensitive, Set<String> known, Set<String> sensitiveTables) {

        public Catalog {
            sensitive = sensitive == null ? Map.of() : Map.copyOf(sensitive);
            known = known == null ? Set.of() : Set.copyOf(known);
            sensitiveTables = sensitiveTables == null ? Set.of() : Set.copyOf(sensitiveTables);
        }

        public Catalog(Map<String, MaskFormat> sensitive, Set<String> known) {
            this(sensitive, known, Set.of());
        }

        public boolean isEmpty() {
            return sensitive.isEmpty();
        }
    }

    /**
     * SL manifest → 민감 컬럼 사전. 민감 컬럼이 하나도 없으면 {@code null} — 호출자는 이 한 번의
     * null 검사로 Masking 경로 전체를 건너뛴다(이 사전의 크기가 곧 "이 배포가 Masking 을 쓰는가" 다).
     *
     * <p>{@code EncWrapper} 와 달리 테이블로 나누지 않는다 — 결과 컬럼을 되짚어 얻는 것은 컬럼
     * 이름뿐이라(소속 테이블은 {@code select_alias_trace} 에 없다) 테이블 축을 만들어 봐야 판정에
     * 쓰이지 못한다. 이름이 겹치는 평문 컬럼까지 가려지는 쪽이 새는 쪽보다 낫다.
     */
    public static Catalog catalog(Map<String, Object> manifest) {
        return catalog(manifest, MaskLevel::masksRecords);
    }

    /**
     * 일반 사용자에게 가려야 하는 컬럼의 사전 — {@link #catalog(Map)} 의 컬럼을 <b>포함</b>한다. 같은 판정
     * (라인리지·fail-closed)을 사전만 바꿔 한 번 더 돌린다: 단계마다 판정 규칙이 갈리면 같은 결과가
     * 열람자에 따라 다른 이유로 새거나 가려진다.
     */
    public static Catalog userCatalog(Map<String, Object> manifest) {
        return catalog(manifest, MaskLevel::masksForUsers);
    }

    /**
     * API 호출자가 가리는 컬럼의 사전 — 물리 컬럼명(소문자) → 실테이블(소문자, 한정자 없음) → 정책명. 정책명이 붙은 컬럼이 없으면 null.
     *
     * <p>Masking 의 {@link Catalog} 와 달리 테이블까지 든다 — 이름이 겹친 다른 테이블의 컬럼에 정책명이 붙으면 그 컬럼이
     * API 호출자에게 원본으로 나간다. Masking 은 겹치면 더 가리지만 이쪽은 덜 가리는 쪽으로 틀린다.
     *
     * @param policies 정책명이 하나라도 붙은 컬럼만 든다. 같은 이름의 정책 없는 semantic column 은 {@link #NO_POLICY} 로 든다.
     *                 한 테이블 안에서 갈리면 manifest 에 먼저 나온 정책명이다
     * @param known    manifest 가 아는 물리 컬럼명 전체 — {@link Catalog#known} 과 같은 쓰임
     * @param fallback Fallback Policy Name — 한 결과 컬럼에 정책이 둘 이상 섞일 때 싣는다. null 이면 SQL 에 먼저 나온 것의 정책명
     */
    public record PolicyCatalog(Map<String, Map<String, String>> policies, Set<String> known, String fallback) {

        public static final String NO_POLICY = "";

        public PolicyCatalog {
            policies = policies == null ? Map.of() : Map.copyOf(policies);
            known = known == null ? Set.of() : Set.copyOf(known);
            fallback = fallback == null || fallback.isBlank() ? null : fallback.strip();
        }

        public PolicyCatalog(Map<String, Map<String, String>> policies, Set<String> known) {
            this(policies, known, null);
        }

        // manifest 와 함께 캐시된 사전에 Fallback Policy Name 을 판정마다 붙인다 — 이중화 배포에서 인스턴스마다 다른 이름이 나가지 않게.
        public PolicyCatalog withFallback(String fallback) {
            return new PolicyCatalog(policies, known, fallback);
        }

        /**
         * 이 원본 컬럼일 수 있는 정책명들. 정책이 없으면 빈 집합.
         *
         * @param table 원본 컬럼의 실테이블(소문자, 한정자 없음). 사전에 그 테이블이 있으면 그 semantic column 하나를 따르고, 모르거나
         *              사전에 없으면(등록 안 된 테이블·이름 표기 차이) 이름이 같은 semantic column 의 정책 전부다 — 표시 없이 나간
         *              컬럼은 호출자가 원본으로 내니, 단정하지 못하면 표시하는 쪽으로 간다
         */
        Set<String> resolve(String column, String table) {
            Set<String> out = new LinkedHashSet<>();
            if (SelectAliasTrace.ALL_COLUMNS.equals(column)) {
                // 실테이블의 * — 그 테이블의 어느 컬럼이든 나올 수 있다. SQL 에 순서가 없어 이름 순으로 둔다.
                Set<String> named = new TreeSet<>();
                policies.values().forEach(byTable -> {
                    String policy = table == null ? null : byTable.get(table);
                    if (policy != null && !NO_POLICY.equals(policy)) named.add(policy);
                });
                out.addAll(named);
                return out;
            }
            Map<String, String> byTable = policies.get(column);
            if (byTable == null) {
                return out;
            }
            String exact = table == null ? null : byTable.get(table);
            if (exact != null) {
                if (!NO_POLICY.equals(exact)) out.add(exact);
                return out;
            }
            for (String policy : byTable.values()) {
                if (!NO_POLICY.equals(policy)) out.add(policy);
            }
            return out;
        }
    }

    @SuppressWarnings("unchecked")
    public static PolicyCatalog policyCatalog(Map<String, Object> manifest) {
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> models)) {
            return null;
        }
        Map<String, Map<String, String>> byColumn = new LinkedHashMap<>();
        Set<String> withPolicy = new LinkedHashSet<>();
        Set<String> known = new LinkedHashSet<>();
        for (Object entry : models) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            String table = tableOf((Map<String, Object>) raw);
            // 질의 표면에서 내려간 열도 남은 값이 걸린다 — 허용 모드에서는 그 열이 실행될 수 있다.
            for (Object columnRaw : ManifestColumns.withInactive(raw)) {
                if (!(columnRaw instanceof Map<?, ?> element)) {
                    continue;
                }
                String column = text(element.get("column"));
                if (column == null) {
                    continue;
                }
                String key = column.toLowerCase(Locale.ROOT);
                known.add(key);
                String policy = text(element.get("mask_policy"));
                if (policy != null) {
                    withPolicy.add(key);
                }
                String value = policy == null ? PolicyCatalog.NO_POLICY : policy;
                byColumn.computeIfAbsent(key, k -> new LinkedHashMap<>())
                        .merge(table, value, (a, b) -> PolicyCatalog.NO_POLICY.equals(a) ? b : a);
            }
        }
        byColumn.keySet().retainAll(withPolicy);
        return byColumn.isEmpty() ? null : new PolicyCatalog(byColumn, known);
    }

    /** semantic table 의 실테이블 — 소문자, 한정자 없이. 모르면 빈 문자열(그 semantic column 끼리 한 테이블로 묶인다). */
    private static String tableOf(Map<String, Object> model) {
        String table = model.get("node_relation") instanceof Map<?, ?> relation ? text(relation.get("alias")) : null;
        return table == null ? "" : unqualified(table);
    }

    private static String unqualified(String table) {
        String bare = table.substring(table.lastIndexOf('.') + 1).replace("\"", "").replace("`", "");
        return bare.toLowerCase(Locale.ROOT);
    }

    /**
     * 결과 컬럼마다 API 호출자에게 실을 정책명 — 결과 컬럼 이름 → 정책명. 표시하지 않을 컬럼은 맵에 없고, 값은 늘 정책명이다
     * ({@code mask} 만 있고 정책명이 없는 표시는 호출자와 합의한 형식에 없다).
     *
     * <p>화면 Masking 의 판정(fail-closed)과 따로 간다. 결과 컬럼의 값이 나오는 원본 컬럼({@code valueSources} — 함수 인자·
     * 연산·CASE 결과까지)에 정책 컬럼이 있으면 그 정책명을 싣는다. 함수로 가공돼 나가도({@code NVL}·{@code SUBSTR}·
     * {@code ||}) 원래 정책명 그대로다. 정책 컬럼이 조건·{@code COUNT} 에만 쓰였으면 값이 나오지 않으니 싣지 않는다.
     * 정책이 둘 이상 섞이면(정책이 다른 컬럼을 이어 붙임, 집합연산의 같은 자리, 어느 테이블의 것인지 모르는 같은 이름 컬럼)
     * Fallback Policy Name({@link PolicyCatalog#fallback})이고, 그것을 정하지 않았으면 SQL 에 먼저 나온 것의 정책명이다.
     *
     * @param valueSources 결과 컬럼(소문자) → 원본 컬럼들({@code 테이블.컬럼}, {@code 컬럼} 또는 {@code 테이블.*}). 표에 없는 결과
     *                     컬럼은 이름 그대로 정책 컬럼과 맞춰 본다({@code SELECT *}). {@link SelectAliasTrace#ANY_RESULT_COLUMN}
     *                     키의 출처는 모든 결과 컬럼에 더한다. null 허용
     */
    public static Map<String, String> policyAnnotations(PolicyCatalog policies,
                                                        Map<String, List<String>> valueSources,
                                                        List<ColumnHeader> columns) {
        Map<String, String> out = new LinkedHashMap<>();
        if (policies == null || columns == null) {
            return out;
        }
        Map<String, List<String>> sources = valueSources == null ? Map.of() : valueSources;
        List<String> anywhere = sources.getOrDefault(SelectAliasTrace.ANY_RESULT_COLUMN, List.of());
        for (ColumnHeader header : columns) {
            String name = header == null || header.name() == null ? "" : header.name();
            if (name.isBlank()) {
                continue;
            }
            String lower = name.toLowerCase(Locale.ROOT);
            List<String> from = new ArrayList<>(sources.containsKey(lower) ? sources.get(lower) : List.of(lower));
            from.addAll(anywhere);
            Set<String> found = new LinkedHashSet<>();
            for (String source : from) {
                if (source == null) {
                    continue;
                }
                int dot = source.lastIndexOf('.');
                String column = source.substring(dot + 1).toLowerCase(Locale.ROOT);
                String table = dot <= 0 ? null : unqualified(source.substring(0, dot));
                found.addAll(policies.resolve(column, table));
            }
            if (found.size() == 1 || (found.size() > 1 && policies.fallback() == null)) {
                out.put(name, found.iterator().next());
            } else if (found.size() > 1) {
                out.put(name, policies.fallback());
            }
        }
        return out;
    }

    /**
     * 운영자에게 나가는 화면에서 가려야 하는 컬럼의 사전 — {@link #catalog(Map)} 의 컬럼에 화면에서만 가리는 컬럼을 더한다.
     * 남는 기록의 처리에는 쓰지 않는다: 화면에서만 가리는 컬럼은 trace·저장분에 원본으로 남는다.
     */
    public static Catalog operatorCatalog(Map<String, Object> manifest) {
        return catalog(manifest, MaskLevel::masksOperatorScreens);
    }

    @SuppressWarnings("unchecked")
    private static Catalog catalog(Map<String, Object> manifest, Predicate<MaskLevel> masks) {
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> models)) {
            return null;
        }
        Map<String, MaskFormat> sensitive = new LinkedHashMap<>();
        Set<String> known = new LinkedHashSet<>();
        Set<String> sensitiveTables = new LinkedHashSet<>();
        for (Object entry : models) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> model = (Map<String, Object>) raw;
            for (Object columnRaw : ManifestColumns.withInactive(model)) {
                if (!(columnRaw instanceof Map<?, ?> element)) {
                    continue;
                }
                String column = text(element.get("column"));
                if (column == null) {
                    continue;
                }
                String key = column.toLowerCase(Locale.ROOT);
                known.add(key);
                if (masks.test(MaskLevel.of(text(element.get("mask_level"))))) {
                    // 사전은 이름으로만 짝을 짓는다 — 같은 이름이 다른 형식으로 다시 나오면 어느 쪽이 센지 정할 수
                    // 없으니(정규식·자리를 직접 적는 규칙) 전부 가린다. 나중 것이 이기면 앞 테이블의 값이 부분 형식으로 샌다.
                    sensitive.merge(key, MaskFormat.of(text(element.get("mask_format"))),
                            (kept, next) -> kept.token().equals(next.token()) ? kept : MaskFormat.FULL);
                    // 실테이블 이름을 따로 두지 않은 semantic table 은 그 이름이 곧 실테이블이다.
                    String table = tableOf(model);
                    String name = text(model.get("name"));
                    if (!table.isEmpty()) {
                        sensitiveTables.add(table);
                    } else if (name != null) {
                        sensitiveTables.add(unqualified(name));
                    }
                }
            }
        }
        return sensitive.isEmpty() ? null : new Catalog(sensitive, known, sensitiveTables);
    }

    /**
     * 민감 컬럼과 비교되는 문자열 리터럴 → 가린 값. 결과 값과 같은 치환 재료({@link #redact})로 쓰여
     * {@code WHERE 고객명 = '홍길동'} 의 조건값이 남는 기록에서 가려진다. 실행하는 문장은 건드리지 않는다.
     *
     * <p>짝은 컬럼 이름으로만 짓는다 — 사전이 테이블을 모르고, 같은 이름의 평문 컬럼이 과하게 가려지는 쪽이
     * 민감 컬럼의 조건값이 새는 쪽보다 낫다. {@code LIKE} 는 양끝 와일드카드를 떼고 알맹이를 가린다.
     */
    public static Map<String, String> literalValues(Catalog catalog, List<SqlAnalysisService.ComparisonSite> sites) {
        if (catalog == null || catalog.isEmpty() || sites == null || sites.isEmpty()) {
            return Map.of();
        }
        Map<String, String> values = new LinkedHashMap<>();
        for (SqlAnalysisService.ComparisonSite site : sites) {
            MaskFormat format = site.columnName() == null
                    ? null : catalog.sensitive().get(site.columnName().toLowerCase(Locale.ROOT));
            if (format == null) {
                continue;
            }
            boolean pattern = site.op() != null && site.op().toUpperCase(Locale.ROOT).contains("LIKE");
            for (String literal : site.literals()) {
                String core = pattern ? stripWildcards(literal) : literal;
                if (core != null) {
                    collect(values, core, maskValue(core, format));
                }
            }
        }
        return values;
    }

    private static String stripWildcards(String pattern) {
        if (pattern == null) {
            return null;
        }
        int from = 0;
        int to = pattern.length();
        while (from < to && (pattern.charAt(from) == '%' || pattern.charAt(from) == '_')) {
            from++;
        }
        while (to > from && (pattern.charAt(to - 1) == '%' || pattern.charAt(to - 1) == '_')) {
            to--;
        }
        return pattern.substring(from, to);
    }

    /**
     * 전량이 힙에 있는 경로용 one-shot.
     *
     * @param catalog          {@link #catalog}. null 이면 no-op(입력을 그대로 돌려준다).
     * @param sql              실제로 실행된 문장. 되짚지 못한 결과 컬럼의 fail-closed 판정에 쓴다.
     * @param selectAliasTrace {@code alias_lower → source_column}. null 허용 — 없으면 결과 컬럼명 직접 매칭만.
     * @param result           원본 캐리어. <b>변형하지 않는다.</b>
     */
    public static Masked mask(Catalog catalog, String sql,
                              Map<String, String> selectAliasTrace, SqlResult result) {
        return mask(catalog, sql, selectAliasTrace, null, result);
    }

    /** @param reach {@link #newBatchMasker(Catalog, String, Map, String)} 의 것 */
    public static Masked mask(Catalog catalog, String sql, Map<String, String> selectAliasTrace, String reach,
                              SqlResult result) {
        if (result == null) {
            return new Masked(null, Map.of());
        }
        BatchMasker masker = newBatchMasker(catalog, sql, selectAliasTrace, reach);
        if (masker == null) {
            return new Masked(result, Map.of());
        }
        List<Object[]> masked = masker.apply(result.columns(), result.rows());
        if (masked == null) {
            return new Masked(result, Map.of());
        }
        return new Masked(
                new SqlResult(masker.maskedHeader(result.columns()), masked), masker.maskedValues());
    }

    /**
     * 적는 시점에 굳혀 둔 판정({@link BatchMasker#columnPlan})으로 가린 사본을 만든다 — 읽는 자리에는 그 turn 의
     * 사전도 라인리지도 없다. 원본 캐리어를 변형하지 않는다.
     *
     * @param plan 결과 컬럼 위치 → Masking Format. 비었으면 입력을 그대로 돌려준다.
     */
    public static SqlResult applyPlan(SqlResult result, Map<Integer, MaskFormat> plan) {
        if (result == null || plan == null || plan.isEmpty()) {
            return result;
        }
        List<Object[]> out = new ArrayList<>(result.rows().size());
        for (Object[] row : result.rows()) {
            Object[] copy = row == null ? null : row.clone();
            if (copy != null) {
                for (Map.Entry<Integer, MaskFormat> e : plan.entrySet()) {
                    int idx = e.getKey();
                    if (idx >= 0 && idx < copy.length && copy[idx] != null) {
                        copy[idx] = maskValue(copy[idx], e.getValue());
                    }
                }
            }
            out.add(copy);
        }
        return new SqlResult(
                ReverseCodeMappingApplier.retypeVarchar(result.columns(), plan.keySet()), out);
    }

    /**
     * 이 판정으로 가려지는 값(원본 → 가린 값) — 그 결과를 인용한 문장을 치환할 재료. 짧은 값은 버린다.
     *
     * <p>{@link #MAX_REDACT_VALUES} 를 넘기는 순간 모으기를 멈춘다 — 넘친 집합은 {@link #redact} 가 본문을 통째로 버리므로
     * 그 이상은 쓸모가 없고, 큰 채점 결과에서 힙과 저장소만 채운다. 넘쳤다는 사실은 크기가 상한보다 크다는 것으로 남는다.
     */
    public static Map<String, String> valuesUnderPlan(SqlResult result, Map<Integer, MaskFormat> plan) {
        return valuesUnderPlan(result, plan, cell -> null);
    }

    /**
     * @param alsoWrittenAs 그 결과를 인용하는 문장이 원본 셀을 다른 글자로 옮겨 적는 꼴(자른 값·다시 적은 숫자), 없으면
     *                      null — 치환은 글자 그대로만 맞히므로 그 꼴도 같은 가린 값으로 넣어야 문장에서 빠지지 않는다
     */
    public static Map<String, String> valuesUnderPlan(SqlResult result, Map<Integer, MaskFormat> plan,
                                                      Function<Object, String> alsoWrittenAs) {
        Map<String, String> out = new LinkedHashMap<>();
        if (result == null || plan == null || plan.isEmpty()) {
            return out;
        }
        for (Object[] row : result.rows()) {
            if (row == null) {
                continue;
            }
            if (out.size() > MAX_REDACT_VALUES) {
                break;
            }
            for (Map.Entry<Integer, MaskFormat> e : plan.entrySet()) {
                int idx = e.getKey();
                if (idx < 0 || idx >= row.length || row[idx] == null) {
                    continue;
                }
                String masked = maskValue(row[idx], e.getValue());
                if (collectCell(out, row[idx], masked)) {
                    String written = alsoWrittenAs.apply(row[idx]);
                    if (written != null) {
                        collect(out, written, masked);
                    }
                }
            }
        }
        return out;
    }

    /**
     * 컬럼 판정을 아직 하지 않은 masker. <b>가릴 대상이 없으면 null</b>(이 배포가 Masking 을 안 쓰거나
     * catalog 가 비었을 때) — 호출자는 null 이면 원본을 그대로 흘린다.
     */
    public static BatchMasker newBatchMasker(Catalog catalog, String sql,
                                             Map<String, String> selectAliasTrace) {
        return newBatchMasker(catalog, sql, selectAliasTrace, null);
    }

    /**
     * @param reach 결과가 읽은 적재를 만든 추출 문장들 — 조립 문장은 물리 컬럼 이름을 짚지 않아, 문장이 민감 컬럼에 닿았는지는
     *              이것까지 본다. 집합연산 판정에는 쓰지 않는다. null 허용
     */
    public static BatchMasker newBatchMasker(Catalog catalog, String sql,
                                             Map<String, String> selectAliasTrace, String reach) {
        if (catalog == null || catalog.isEmpty()) {
            return null;
        }
        // 집합연산이 든 문장의 결과 컬럼은 전부 되짚지 못한 것이다 — 헤더 이름은 첫 갈래가 정하는데 값은
        // 모든 갈래에서 온다. 첫 갈래의 평문 컬럼으로 "안전"이라 판정하면 뒤 갈래의 민감 컬럼이
        // 같은 자리에 섞여 들어오고, 첫 갈래의 민감 컬럼 형식으로 가리면 뒤 갈래의 다른 값이 그 형식으로 나간다.
        boolean setOperation = AstNodes.hasSetOperation(sql);
        Map<String, String> trace = setOperation || selectAliasTrace == null ? Map.of() : selectAliasTrace;
        boolean named = touchesSensitive(sql, catalog.sensitive().keySet())
                || touchesSensitive(reach, catalog.sensitive().keySet());
        boolean starred = !named && (starsSensitiveTable(catalog, sql) || starsSensitiveTable(catalog, reach));
        BatchMasker masker = new BatchMasker(catalog, named, trace, setOperation);
        return starred ? masker.touchedByStar(
                !setOperation && SelectAliasTrace.leavesOutOnlyStarColumns(parse(sql), trace)) : masker;
    }

    /**
     * 문장이 민감 컬럼이 있는 실테이블을 {@code *} 로 읽는가 — 이름은 어디에도 없지만 그 컬럼을 짚은 것이다.
     * 읽지 못한 문장은 {@code *} 와 테이블 이름이 함께 있는지만 본다(넘치게 맞는 쪽).
     */
    private static boolean starsSensitiveTable(Catalog catalog, String sql) {
        if (sql == null || catalog.sensitiveTables().isEmpty() || sql.indexOf('*') < 0) {
            return false;
        }
        for (String statement : sql.split(STATEMENT_BREAK)) {
            if (!PROJECTED_STAR.matcher(statement).find() || !touchesSensitive(statement, catalog.sensitiveTables())) {
                continue;
            }
            Expression parsed = parse(statement);
            if (parsed == null || SelectAliasTrace.extractStarTables(parsed).stream()
                    .anyMatch(table -> catalog.sensitiveTables().contains(unqualified(table)))) {
                return true;
            }
        }
        return false;
    }

    /** 어느 방언으로도 읽지 못하면 null. */
    private static Expression parse(String sql) {
        for (Dialect dialect : DIALECTS) {
            try {
                return SqlAst.parseOne(sql, dialect);
            } catch (RuntimeException e) {
                // 다음 방언으로 대 본다.
            }
        }
        return null;
    }

    /**
     * 이 실행이 민감 컬럼에 <b>닿았는가</b> — 저장물을 at-rest 암호화할지의 판정.
     *
     * <p>결과 헤더를 보기 전에 답할 수 있어야 한다: streaming 경로는 첫 batch 가 store 로 나가기
     * 전에 at-rest 암호화 여부가 정해져 있어야 하기 때문이다. 그래서 문장 본문과 라인리지만 본다.
     *
     * <p>실테이블의 {@code *} 는 본문에도 라인리지에도 컬럼 이름이 없어, 그 테이블에 민감 컬럼이 있는지로 본다.
     * <b>함정</b>: 이것만으로는 모자라다 — 사전이 모르는 이름(view·synonym)의 {@code *} 는 빠진다. 헤더로만 드러나는 닿음은 {@link MaskedValueRegistry} 가 헤더 해석에서 더한다.
     *
     * <p><b>결과에 실리지 않고 조건에만 쓰인 민감 컬럼도 참으로 친다.</b> 그 경우 값 자체는 결과에
     * 없지만 어떤 행이 뽑혔는지가 이미 그 값을 말한다({@code WHERE ssn = ...} 의 결과 한 행).
     */
    public static boolean touchesSensitive(Catalog catalog, String sql,
                                           Map<String, String> selectAliasTrace) {
        if (catalog == null || catalog.isEmpty()) {
            return false;
        }
        if (touchesSensitive(sql, catalog.sensitive().keySet()) || starsSensitiveTable(catalog, sql)) {
            return true;
        }
        if (selectAliasTrace == null) {
            return false;
        }
        for (String source : selectAliasTrace.values()) {
            if (source != null && catalog.sensitive().containsKey(source.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 문장이 민감 컬럼 이름을 하나라도 짚는가. 식별자 경계로만 끊어 본다 — AST 가 아니라 본문
     * 스캔인 이유는 이 판정이 <b>넘치게 맞아야</b> 하기 때문이다(주석·문자열 리터럴 안의 우연한
     * 일치까지 걸리는 쪽이, 파싱이 실패해 한 건도 못 걸리는 쪽보다 낫다).
     */
    private static boolean touchesSensitive(String sql, Set<String> names) {
        if (sql == null || sql.isBlank()) {
            return false;
        }
        String lower = sql.toLowerCase(Locale.ROOT);
        for (String column : names) {
            int from = 0;
            while (true) {
                int at = lower.indexOf(column, from);
                if (at < 0) {
                    break;
                }
                if (!isIdentifierChar(lower, at - 1)
                        && !isIdentifierChar(lower, at + column.length())) {
                    return true;
                }
                from = at + 1;
            }
        }
        return false;
    }

    /**
     * {@link #newBatchMasker(Catalog, String, Map, String)} 의 {@code reach} 를 결과와 함께 남길 꼴 — 다음 turn 이 지난 조립
     * 결과를 지금의 Masking 으로 다시 판정할 때 reach 자리에 그대로 넣는다. 낱말이 없으면 null.
     *
     * <p>식별자 낱말만 남긴다: 추출 문장은 조건값을 품는데 이 사본은 아무도 실행하지 않는다. 그래서 문자열 리터럴·주석
     * 안에만 있는 이름과 숫자로 시작하는 낱말은 이 꼴로는 닿음이 되지 않는다.
     */
    public static String reachNames(String reach) {
        if (reach == null || reach.isBlank()) {
            return null;
        }
        Set<String> names = new LinkedHashSet<>();
        int n = reach.length();
        int i = 0;
        while (i < n) {
            char c = reach.charAt(i);
            if (c == '\'') {
                i++;
                while (i < n && (reach.charAt(i) != '\'' || i + 1 < n && reach.charAt(i + 1) == '\'')) {
                    i += reach.charAt(i) == '\'' ? 2 : 1;
                }
                i++;
            } else if (reach.startsWith("--", i)) {
                int end = reach.indexOf('\n', i);
                i = end < 0 ? n : end + 1;
            } else if (reach.startsWith("/*", i)) {
                int end = reach.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else if (isIdentifierChar(reach, i)) {
                int start = i;
                while (isIdentifierChar(reach, i)) {
                    i++;
                }
                if (!Character.isDigit(reach.charAt(start))) {
                    names.add(reach.substring(start, i).toLowerCase(Locale.ROOT));
                }
            } else {
                i++;
            }
        }
        return names.isEmpty() ? null : String.join(" ", names);
    }

    private static boolean isIdentifierChar(String s, int index) {
        if (index < 0 || index >= s.length()) {
            return false;
        }
        char c = s.charAt(index);
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#';
    }

    /**
     * 문장에서 가려진 원본 값을 그 가린 값으로 바꾼다 — 표를 가려도 답변 문장이 원본을 다시 말하는
     * 경로를 좁히는 용도.
     *
     * <p>값 전체를 <b>정규식 하나로 컴파일해 한 번만 훑는다</b>. 값마다 문자열을 다시 만들면 값이
     * 늘 때 문장 길이 × 값 개수가 되고, 앞서 바꾼 자리를 뒤 값이 다시 건드릴 여지도 생긴다.
     * 대안은 <b>긴 값부터</b> 놓는다 — 정규식 교대는 먼저 맞는 쪽을 택하므로, 짧은 값이 앞에 있으면
     * 긴 값의 앞부분만 잘려 나간다.
     *
     * <p><b>낱말 경계로만</b> 바꾼다(유니코드 낱말 기준이라 한글도 낱말이다). 경계를 안 두면 계좌번호의
     * 일부가 무관한 숫자열 안에서 걸리고, 두 글자 이름이 긴 낱말 한가운데서 걸린다. 대신 조사가 붙은
     * 형태(<code>홍길동님</code>)는 놓친다.
     *
     * @return 치환본. 바꿀 게 없으면 입력을 그대로 반환한다. 값이 {@link #MAX_REDACT_VALUES} 를
     *         넘으면 본문 대신 {@link #OVERFLOW_MARKER}.
     */
    public static String redact(String text, Map<String, String> maskedValues) {
        return redact(text, maskedValues, () -> redactionPattern(maskedValues));
    }

    /**
     * 컴파일한 패턴을 문장마다 다시 쓰려는 쪽의 형태. <b>계약</b>: {@code pattern} 은 이 맵 키의 부분집합으로
     * {@link #redactionPattern} 이 만든 것을 낸다 — 맞은 문자열을 이 맵에서 찾아 바꾼다. 넘침이면 부르지 않는다.
     */
    static String redact(String text, Map<String, String> maskedValues, Supplier<Pattern> pattern) {
        if (text == null || text.isEmpty() || maskedValues == null || maskedValues.isEmpty()) {
            return text;
        }
        if (maskedValues.size() > MAX_REDACT_VALUES) {
            return OVERFLOW_MARKER;
        }
        Pattern compiled = pattern.get();
        if (compiled == null) {
            return text;
        }
        Matcher matcher = compiled.matcher(text);
        StringBuilder out = new StringBuilder(text.length());
        boolean hit = false;
        while (matcher.find()) {
            hit = true;
            matcher.appendReplacement(out,
                    Matcher.quoteReplacement(maskedValues.get(matcher.group())));
        }
        if (!hit) {
            return text;
        }
        matcher.appendTail(out);
        return out.toString();
    }

    /** 치환 대상 전체를 담은 교대 패턴. 쓸 값이 하나도 없으면 null. */
    static Pattern redactionPattern(Map<String, String> maskedValues) {
        List<String> originals = new ArrayList<>(maskedValues.size());
        for (String original : maskedValues.keySet()) {
            if (isRedactable(original)) {
                originals.add(original);
            }
        }
        if (originals.isEmpty()) {
            return null;
        }
        originals.sort(Comparator.comparingInt(String::length).reversed());
        StringBuilder alternation = new StringBuilder();
        for (String original : originals) {
            if (alternation.length() > 0) {
                alternation.append('|');
            }
            alternation.append(Pattern.quote(original));
        }
        // 낱말 경계는 lookaround 로 둔다 — \b 는 값이 기호로 시작·끝날 때(예 "(주)다큐브") 맞지 않는다.
        return Pattern.compile("(?<!\\w)(?:" + alternation + ")(?!\\w)",
                Pattern.UNICODE_CHARACTER_CLASS);
    }

    /**
     * 가려진 값 하나를 치환 재료로 모은다 — 값을 걷는 모든 자리가 이 한 판정을 쓴다. 갈라지면 저장되는 trace 와
     * 화면이 서로 다르게 가려진다. {@link #MAX_REDACT_VALUES} 를 하나 넘긴 크기까지만 채워 넘침을 크기로 남긴다.
     *
     * @return 치환 재료로 삼을 값인가 — 이미 들어 있어 새로 넣지 않았어도 true
     */
    private static boolean collect(Map<String, String> into, String original, String masked) {
        if (original.equals(masked) || !isRedactable(original) || into.size() > MAX_REDACT_VALUES) {
            return false;
        }
        into.putIfAbsent(original, masked);
        return true;
    }

    /**
     * 셀 하나를 드라이버가 준 글자와 결과 page 가 적는 글자로 함께 모은다 — agent 는 page 의 글자를 답에 옮겨 적고
     * Trace 는 그 page 를 LLM 입력으로 남기는데, Oracle NUMBER·DATE 는 두 글자가 다르다({@code 3.5E+7} / {@code 35000000}).
     * page 의 글자는 표시 글자와 그것이 JSON 문자열 안에 escape 된 글자 둘이다.
     *
     * @return 드라이버 글자를 재료로 삼았는가 — {@link #collect} 의 것
     */
    private static boolean collectCell(Map<String, String> into, Object cell, String masked) {
        String original = String.valueOf(cell);
        boolean taken = collect(into, original, masked);
        String shown = ResultPresentation.cellText(cell);
        if (shown != null && !shown.equals(original)) {
            collect(into, shown, masked);
        }
        // page 는 JSON 이라 따옴표·역슬래시·줄바꿈이 든 값은 escape 된 글자로 적힌다 — 가린 값도 escape 해 page 를 깨지 않는다.
        String escaped = ResultPresentation.escapedOnPage(shown);
        if (escaped != null && !escaped.equals(shown)) {
            collect(into, escaped, ResultPresentation.escapedOnPage(masked));
        }
        return taken;
    }

    /** 값 하나를 형식대로 가린다. null 은 null 로 둔다 — 없는 값은 가릴 것도 없다. */
    static String maskValue(Object value, MaskFormat format) {
        if (value == null) {
            return null;
        }
        return (format == null ? MaskFormat.FULL : format).apply(String.valueOf(value));
    }

    /**
     * batch 단위 masker. 첫 batch 의 <b>헤더</b>로 결과컬럼→Masking Format 을 1회 해석한 뒤 이후 모든
     * batch 에 같은 판정을 적용한다 — 컬럼은 execution 내내 고정이라 첫 해석이 전체에 유효하다.
     * 가려진 원본 값은 batch 를 가로질러 누적한다(문장 치환 재료).
     *
     * <p>스레드 안전하지 않다 — 한 execution 의 batch 를 순서대로 흘리는 단일 소비자용.
     */
    public static final class BatchMasker {

        private final Catalog catalog;
        private final boolean sqlTouchesSensitive;
        private final Map<String, String> selectAliasTrace;
        private final Map<String, String> maskedValues = new LinkedHashMap<>();
        private Map<Integer, MaskFormat> byColumn;
        private BatchMasker companion;
        private Runnable whenMasking;
        private final boolean nothingTraced;
        private boolean sparesUnregistered;
        private boolean untracedAreStarColumns;
        private boolean touchedByStar;
        private boolean headersAreStarColumns;

        /** 자기는 아무것도 가리지 않는 masker — 짝만 걷게 할 때의 몸통이다({@link #withCompanion}). */
        public static BatchMasker passthrough() {
            return new BatchMasker(new Catalog(Map.of(), Set.of()), false, Map.of(), false);
        }

        /**
         * 같은 batch 를 함께 걷을 짝 — 사전만 다른 두 번째 판정(일반 사용자용). batch 를 흘리는 쪽은 masker
         * 하나만 알면 된다. 짝에게 가는 것은 {@link #harvest} 뿐이다.
         */
        public BatchMasker withCompanion(BatchMasker companion) {
            this.companion = companion;
            return this;
        }

        /**
         * 라인리지로 되짚은 원천이 Semantic Layer 에 없는 컬럼이면 가리지 않는다 — 물리 표를 보여 주는 화면(SQL 편집기)의 판정이다.
         * 등록되지 않은 컬럼은 Masking 을 가질 수 없다. 되짚지 못한 컬럼은 그대로 fail-closed 다.
         *
         * @param untracedAreStarColumns 라인리지에 없는 헤더가 전부 실테이블 {@code *} 의 물리 컬럼이다
         *                               ({@link SelectAliasTrace#leavesOutOnlyStarColumns}) — 그 헤더는 자기 이름으로 되짚는다
         */
        public BatchMasker sparingUnregistered(boolean untracedAreStarColumns) {
            this.sparesUnregistered = true;
            this.untracedAreStarColumns = untracedAreStarColumns;
            return this;
        }

        /**
         * 문장이 민감 컬럼을 실테이블의 {@code *} 로만 읽는다 — 되짚지 못한 컬럼은 이름을 짚은 문장처럼 가리되, {@code *} 가 낸
         * 물리 컬럼의 헤더는 이름으로 맞춘다.
         *
         * @param headersAreStarColumns 라인리지에 없는 헤더가 전부 그 물리 컬럼이다. 아니면 사전이 아는 이름만 그렇게 본다
         */
        private BatchMasker touchedByStar(boolean headersAreStarColumns) {
            this.touchedByStar = true;
            this.headersAreStarColumns = headersAreStarColumns;
            return this;
        }

        public BatchMasker companion() {
            return companion;
        }

        /** 헤더 해석에서 가릴 컬럼이 하나라도 나오면 한 번 부른다 — 첫 batch 를 걷는 자리라 그 batch 가 저장되기 전이다. */
        public BatchMasker whenMasking(Runnable action) {
            this.whenMasking = action;
            return this;
        }

        /** @param nothingTraced 결과 컬럼 전부가 되짚지 못한 것이다(집합연산) — 라인리지에 없는 헤더도 이름으로 맞추지 않는다 */
        BatchMasker(Catalog catalog, boolean sqlTouchesSensitive, Map<String, String> selectAliasTrace,
                    boolean nothingTraced) {
            this.catalog = catalog;
            this.sqlTouchesSensitive = sqlTouchesSensitive;
            this.selectAliasTrace = selectAliasTrace;
            this.nothingTraced = nothingTraced;
        }

        /**
         * @return 가린 <b>새 행 배열</b> 목록. 이 batch 에서 가릴 컬럼이 없으면 {@code null} —
         *         호출자는 입력 batch 를 그대로 쓰면 된다(불필요한 복사 회피).
         */
        public List<Object[]> apply(List<ColumnHeader> columns, List<Object[]> batch) {
            resolveOnce(columns);
            if (byColumn.isEmpty() || batch == null || batch.isEmpty()) {
                return null;
            }
            List<Object[]> out = new ArrayList<>(batch.size());
            for (Object[] row : batch) {
                Object[] copy = row == null ? null : row.clone();
                if (copy != null) {
                    for (Map.Entry<Integer, MaskFormat> e : byColumn.entrySet()) {
                        int idx = e.getKey();
                        if (idx >= copy.length || copy[idx] == null) {
                            continue;
                        }
                        Object value = copy[idx];
                        String masked = maskValue(value, e.getValue());
                        copy[idx] = masked;
                        collectCell(maskedValues, value, masked);
                    }
                }
                out.add(copy);
            }
            return out;
        }

        /**
         * 사본을 만들지 않고 <b>가려질 값만 걷는다</b> — 저장물을 at-rest 암호화로 처리하는 경로(결과 행)가
         * 쓴다. 그 행들은 원본 그대로 저장되지만, 같은 turn 의 LLM 입출력 기록은 별표로 가야 하므로
         * 치환 재료는 여전히 필요하다.
         */
        public void harvest(List<ColumnHeader> columns, List<Object[]> batch) {
            if (companion != null) {
                companion.harvest(columns, batch);
            }
            resolveOnce(columns);
            if (byColumn.isEmpty() || batch == null || batch.isEmpty() || maskedValues.size() > MAX_REDACT_VALUES) {
                return;
            }
            for (Object[] row : batch) {
                if (row == null) {
                    continue;
                }
                for (Map.Entry<Integer, MaskFormat> e : byColumn.entrySet()) {
                    int idx = e.getKey();
                    if (idx >= row.length || row[idx] == null) {
                        continue;
                    }
                    collectCell(maskedValues, row[idx], maskValue(row[idx], e.getValue()));
                }
            }
        }

        /** 결과 컬럼 위치 → Masking Format. 결과와 함께 저장해 읽는 자리가 같은 판정으로 가리게 한다. */
        public Map<Integer, MaskFormat> columnPlan(List<ColumnHeader> columns) {
            resolveOnce(columns);
            return Map.copyOf(byColumn);
        }

        /** 가려진 컬럼의 헤더를 VARCHAR 로 정정한 목록. 바꿀 게 없으면 입력을 그대로 반환한다. */
        public List<ColumnHeader> maskedHeader(List<ColumnHeader> columns) {
            resolveOnce(columns);
            return ReverseCodeMappingApplier.retypeVarchar(columns, byColumn.keySet());
        }

        /** 지금까지 가려진 원본 값 → 가린 값. 삽입 순서 보존. */
        public Map<String, String> maskedValues() {
            return maskedValues;
        }

        /** 이 결과에서 가려지는 컬럼이 하나라도 있는가 (헤더 해석 뒤에만 유효). */
        public boolean masksAnything() {
            return byColumn != null && !byColumn.isEmpty();
        }

        private void resolveOnce(List<ColumnHeader> columns) {
            if (byColumn != null) {
                return;
            }
            byColumn = resolve(columns);
            if (!byColumn.isEmpty() && whenMasking != null) {
                whenMasking.run();
            }
        }

        /**
         * 결과 컬럼 → Masking Format. 판정 순서가 곧 fail-closed 규칙이다.
         *
         * <ol>
         *   <li>라인리지가 되짚지 못했다고 적은 컬럼(빈 원천 — 파생식)과 집합연산의 컬럼은 문장이 민감 컬럼을 짚었거나
         *       이름이 민감 컬럼이면 통째로 가린다. 이름이 같아도 그 컬럼의 Masking Format 으로 가리지 않는다 — 부분
         *       형식은 남기는 조각이 변환된 값에 걸린다 — 뒷자리를 가리는 형식이면 {@code acno || 'XXXXX' AS acno} 는 붙인 리터럴만
         *       가리고 원본을 낸다.</li>
         *   <li>라인리지로 되짚은 원천(없으면 결과 컬럼명 자신)이 민감 컬럼이면 그 형식으로 가린다.
         *       {@code SELECT *} 의 헤더는 물리 컬럼명 그대로라 이 한 줄이 잡는다.</li>
         *   <li><b>라인리지에 있는</b> 컬럼의 원천이 manifest 가 아는 평문 컬럼이면 가리지 않는다.
         *       라인리지에 없는데 이름만 평문 컬럼과 같은 것은 근거가 되지 못한다 — 파생식 별칭이
         *       우연히 그 이름일 수 있고, 그 우연 하나가 판정을 통째로 뒤집는다. 실테이블 {@code *} 의 헤더뿐이라고 알려 준
         *       결과({@link #sparingUnregistered})의 빠진 헤더는 자기 이름으로 되짚은 것으로 친다.</li>
         *   <li>둘 다 아니면(이름이 비어 있는 컬럼 포함) <b>되짚지 못한 파생식</b>이다 — 문장이 민감 컬럼을 짚었으면 통째로 가린다.
         *       {@code CONCAT(name,'')}·{@code SUBSTR(ssn,1,6)} 은 원본이 새고 {@code COUNT(ssn)} 은
         *       새지 않지만, 식마다 새는지 판정하는 대신 둘 다 가린다. 과하게 가려진 집계값은 눈에
         *       띄지만, 새어 나간 주민번호는 눈에 띄지 않는다. 민감 컬럼을 실테이블의 {@code *} 로만 읽은 문장({@link #touchedByStar})도
         *       짚은 것으로 치되, {@code *} 가 낸 평문 컬럼의 헤더와 라인리지로 되짚은 컬럼은 가리지 않는다.</li>
         * </ol>
         */
        private Map<Integer, MaskFormat> resolve(List<ColumnHeader> columns) {
            Map<Integer, MaskFormat> out = new LinkedHashMap<>();
            if (columns == null) {
                return out;
            }
            for (int i = 0; i < columns.size(); i++) {
                ColumnHeader header = columns.get(i);
                String name = header == null ? null : header.name();
                if (name == null || name.isBlank()) {
                    // 별칭 없는 식에 빈 label 을 주는 DBMS 가 있다 — 이름이 없으면 되짚을 근거도 없다.
                    if (sqlTouchesSensitive || touchedByStar) {
                        out.put(i, MaskFormat.FULL);
                    }
                    continue;
                }
                String lower = name.toLowerCase(Locale.ROOT);
                String traced = nothingTraced ? "" : selectAliasTrace.get(lower);
                if (traced == null && untracedAreStarColumns) {
                    traced = lower;
                }
                if (traced != null && traced.isEmpty()) {
                    if (sqlTouchesSensitive || touchedByStar || catalog.sensitive().containsKey(lower)) {
                        out.put(i, MaskFormat.FULL);
                    }
                    continue;
                }
                String source = traced != null ? traced.toLowerCase(Locale.ROOT) : lower;

                MaskFormat format = catalog.sensitive().get(source);
                if (format != null) {
                    out.put(i, format);
                } else if (traced != null && (catalog.known().contains(source) || sparesUnregistered)) {
                    continue;
                } else if (sqlTouchesSensitive || touchedByStar && traced == null && !headersAreStarColumns
                        && !catalog.known().contains(lower)) {
                    out.put(i, MaskFormat.FULL);
                }
            }
            return out;
        }
    }

    private static String text(Object value) {
        if (!(value instanceof String s)) {
            return null;
        }
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
