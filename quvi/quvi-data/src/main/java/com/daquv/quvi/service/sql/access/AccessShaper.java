package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.entity.AccessRuleEnforcement;
import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.service.sl.manifest.SemanticLayerLoader;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.ScopeBuilder;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Or;
import com.daquv.quvi.sqlast.exp.Xor;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Where;
import com.daquv.quvi.service.sql.EncWrapper;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 권한 셰이핑 — semantic table 당 Access Rule(행·열·물리 주소)을 SQL 의 source 자리에 주입한다.
 *
 * <p><b>주입 자리는 FROM 의 source 하나뿐이다.</b> 쿼리 본문(WHERE·ON)은 건드리지 않는다.
 *
 * <ul>
 *   <li><b>{@code type=where}</b> — 그 semantic table 참조를 술어가 적용된 인라인 뷰
 *       ({@code (SELECT * FROM t WHERE 술어) t})로 치환.</li>
 *   <li><b>{@code type=column}</b> — 같은 인라인 뷰의 <b>투영 목록</b>을 채운다
 *       ({@code (SELECT {{cols}} FROM t) t}). 규칙이 이것 하나뿐이어도 뷰를 만든다. 건너뛰면
 *       SQL 이 valid 한 채 제한 컬럼이 나가므로 저장 enforcement 와 무관하게 항상 mandatory.</li>
 *   <li><b>{@code type=relation}</b> — 그 semantic table 참조를 {@code table(p1, p2)} 함수형으로
 *       재작성. 물리 주소라 구조적으로 항상 mandatory.</li>
 * </ul>
 *
 * <p><b>투영 목록은 quvi-data 가 찍는 텍스트 하나뿐이다</b> — 인라인 뷰의 {@code SELECT} 를 여기서
 * 만들어 넣으므로, 사용자 본문의 {@code SELECT *}·{@code SELECT e.*}·{@code COUNT(*)} 는 대상이 될
 * 수가 없다. 반대로 파싱된 트리에서 {@code *} 를 찾아 바꾸는 구현이면 {@code COUNT(*)} 안의 별표까지
 * 잡혀 {@code COUNT({{cols}})} 가 된다.
 *
 * <p><b>목록을 아는 열 규칙은 본문 참조도 판정한다</b> — 리터럴 목록이면 뷰가 내보낼 이름을 여기서
 * 아므로, 본문이 가려질 컬럼을 짚었는지 실행 전에 보고 거부한다({@code deniedColumns}). placeholder
 * 목록은 filler 몫이라 판정하지 않는다(알려면 identity-blind 를 물러야 한다) — 그쪽의 신호는 실행
 * 시점 이름 해소 실패뿐이고, 그것을 정책 등급으로 되돌리는 것은 실행 표면의 일이다.
 *
 * <p><b>enforcement</b>: mandatory 규칙을 적용할 수 없으면 <b>쿼리를 거부</b>한다(fail-closed).
 * best-effort 규칙은 그 규칙만 건너뛴다(fail-open). 여기서 fail-open 을 넓히면 권한이 안 걸린
 * 행이 조용히 나간다.
 *
 * <p><b>원문은 주입한 자리 밖에서 글자 하나 바뀌지 않는다</b>(텍스트 구간 편집). 옛 구현은 트리를
 * 다시 찍었고, 그 탓에 물리 테이블명의 대소문자가 깨지는 것을 막는 별도 옵션이 필요했다
 * ({@code mis_emp_info} 가 {@code MIS_EMP_INFO} 로) — 그 방어는 여기서 필요가 없다.
 *
 * <p>{@code {{변수}}} 는 그 자체로 SQL 이 아니라 <b>규칙을 파싱하기 위해서만</b> sentinel 문자열로
 * 바꾼다. 주입되는 텍스트에서 원형으로 되돌리고, <b>최종 SQL 에 실제로 주입된</b> 토큰만
 * placeholder 로 수집한다(건너뛴 best-effort 규칙의 토큰과 본문 리터럴·주석의 {@code {{…}}} 는 제외).
 *
 * <p><b>함정 — 그 sentinel 은 따옴표로 감싼 리터럴이라, 조각에는 따옴표를 붙이지 않는다.</b>
 * 작성자가 {@code lower('{{sender}}')} 처럼 직접 감싸면 {@code lower(''__RLS_PH_0__'')} 이 되어
 * 따옴표가 두 겹이 되고 파싱이 실패한다 — mandatory 규칙이면 쿼리가 거부된다.
 */
@Slf4j
public class AccessShaper {

    /** {@code {{변수명}}} — 규칙 표현식 안의 치환 자리. */
    private static final Pattern PLACEHOLDER =
            Pattern.compile("\\{\\{\\s*" + RequestAttributes.NAME + "\\s*\\}\\}");

    /** 작성자가 직접 감싼 따옴표 — sentinel 이 이미 따옴표를 붙이므로 두 겹이 된다. */
    private static final Pattern QUOTED_PLACEHOLDER = Pattern.compile("'\\s*\\{\\{|\\}\\}\\s*'");

    /**
     * 인자로 받은 이름·패턴의 테이블(사전·Join 테이블 포함)을 읽는 함수. 읽힌 테이블은 트리에 {@code Table} 노드로
     * 안 생겨 감쌀 자리도 거부할 근거도 없다. 서버 밖으로 안 나가므로 읽기 전용 게이트도 막지 않는다.
     */
    // 막을 테이블 이름을 인자에서 찾는 방식은 merge(REGEXP('...')) 처럼 패턴으로 닿는 호출을 못 막는다 — 함수 자체를 본다.
    private static final Map<String, Set<String>> TABLE_READING_FUNCTIONS = Map.of(
            "clickhouse", Set.of("MERGE", "LOOP", "DICTIONARY", "MERGETREEINDEX", "MERGETREEPROJECTION",
                    "TIMESERIESDATA", "TIMESERIESTAGS", "TIMESERIESMETRICS", "TIMESERIESSELECTOR",
                    "PROMETHEUSQUERY", "PROMETHEUSQUERYRANGE",
                    "DICTGET*", "DICTHAS", "DICTISIN", "JOINGET", "JOINGETORNULL"));

    private final SemanticLayerLoader semanticLayerLoader;
    private final String dialect;

    /**
     * {@link #sensitiveCatalog}·{@link #encryptionKeys} 해석 재사용 — 키는 manifest 인스턴스 자신이다.
     *
     * <p>둘을 <b>한 객체로</b> 묶는다. 필드 둘로 두면 다른 스레드가 "새 manifest + 옛 catalog" 를
     * 보는 찰나가 생기고, 그 찰나에 물어본 쪽은 바뀐 SL version 에 옛 민감 컬럼 목록을 쓴다.
     */
    private record CatalogCache(Map<String, Object> manifest, SensitiveMasker.Catalog catalog,
                                SensitiveMasker.Catalog operatorCatalog, SensitiveMasker.Catalog userCatalog,
                                SensitiveMasker.PolicyCatalog policyCatalog, EncWrapper.Keys encryptionKeys,
                                Map<Long, EncWrapper.Keys> encryptionKeysBySource) {

        EncWrapper.Keys encryptionKeys(Long sourceId) {
            return sourceId == null ? encryptionKeys
                    : encryptionKeysBySource.computeIfAbsent(sourceId, id -> EncWrapper.Keys.of(manifest, id));
        }
    }

    private volatile CatalogCache catalogCache;

    public AccessShaper(SemanticLayerLoader semanticLayerLoader, String dialect) {
        if (dialect == null || dialect.isBlank()) {
            throw new IllegalArgumentException("dialect가 필요합니다.");
        }
        this.semanticLayerLoader = semanticLayerLoader;
        this.dialect = dialect;
    }

    /** 셰이핑한 SQL 의 방언 토큰 — 그 SQL 에 끼우는 리터럴은 이 방언의 규칙으로 적는다. */
    public String dialect() {
        return dialect;
    }

    /**
     * 현재 SL manifest 의 규칙으로 셰이핑한다. 규칙 없음·미참조면 {@code applied=false} 로 원본
     * SQL 이 그대로 돌아온다. mandatory 규칙을 적용할 수 없으면 {@code rejected=true} 다.
     */
    public ShapeResult applyAccessRules(String sql) {
        return applyAccessRules(sql, RequestAttributes.empty());
    }

    /**
     * 이번 요청이 실어 온 속성까지 보고 셰이핑한다 — {@code deny} 규칙의 조건이 그 속성으로 판정된다.
     *
     * <p>속성을 안 넘기면 조건을 채울 값이 없어 {@code deny} 가 걸린 semantic table 은 전부 거부된다(fail-closed).
     * placeholder <b>치환</b>은 여기서 하지 않는다 — {@code applied_rules}·규칙 미리보기·gold 검증이
     * 전부 이 결과를 읽으므로, 값이 든 문자열은 실행 직전 한 자리에서만 만든다
     * ({@code AccessShapingService}).
     */
    public ShapeResult applyAccessRules(String sql, RequestAttributes attributes) {
        return applyAccessRules(sql, attributes, Fragments.NONE);
    }

    /**
     * 실행 자원을 아는 쪽이 부르는 오버로드 — 규칙 조각이 다른 DB Source 를 짚었는지와 암호화 표시를 할지를
     * {@code fragments} 가 답한다({@link AccessShapingService}).
     */
    public ShapeResult applyAccessRules(String sql, RequestAttributes attributes, Fragments fragments) {
        Map<String, Object> manifest = semanticLayerLoader != null
                ? semanticLayerLoader.loadSemanticLayer() : null;
        // 규칙이 하나도 없으면 파싱조차 하지 않는다 — 비-RLS 배포에서 ExecuteSql 마다
        // 파싱 비용을 물지 않기 위해서다.
        if (!manifestHasAccessRules(manifest)) {
            return ShapeResult.notApplied(sql);
        }
        EncWrapper.Keys encryptionKeys = fragments != null && fragments.encrypt()
                ? catalogs(manifest).encryptionKeys(fragments.targetSourceId()) : null;
        return shape(sql, dialect, manifest, attributes, true, fragments, encryptionKeys);
    }

    /**
     * 관계형 형태만 넣는다 — 행·열 권한과 테이블 거부는 걸지 않는다. 권한 축 밖에 서는 문장도 물리 주소는 온전해야 한다.
     *
     * @param targetSourceId {@link Fragments#targetSourceId} 와 같다
     */
    public ShapeResult applyRelationForm(String sql, Long targetSourceId) {
        Map<String, Object> relations = relationRulesOnly(manifest());
        if (!manifestHasAccessRules(relations)) {
            return ShapeResult.notApplied(sql);
        }
        return shape(sql, dialect, relations, RequestAttributes.empty(), false,
                new Fragments(AccessRuleSources.SAME_SOURCE, false, targetSourceId));
    }

    // 규칙이 비는 semantic table 도 남긴다 — 같은 이름의 다른 테이블이 있다는 사실이 어느 것인지 가르는 재료다.
    private static Map<String, Object> relationRulesOnly(Map<String, Object> manifest) {
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> models)) {
            return manifest;
        }
        List<Object> kept = new ArrayList<>();
        for (Object entry : models) {
            if (!(entry instanceof Map<?, ?> model)) {
                continue;
            }
            List<?> rules = AccessRuleType.rulesOf(model);
            Map<Object, Object> copy = new LinkedHashMap<>(model);
            copy.put(AccessRuleType.MANIFEST_KEY, rules == null ? List.of() : rules.stream()
                    .filter(rule -> rule instanceof Map<?, ?> r
                            && ruleType(lower(r.get("type"), AccessRuleType.WHERE.token())) == AccessRuleType.RELATION)
                    .toList());
            kept.add(copy);
        }
        Map<String, Object> out = new LinkedHashMap<>(manifest);
        out.put("semantic_tables", kept);
        return out;
    }

    /**
     * 이 문장이 이번 요청자에게 닫힌 semantic table 을 읽는가 — {@link #applyAccessRules} 가 맨 먼저 하는 판정만 한다.
     * 문장을 못 읽거나 규칙이 없으면 false 다(거부는 다른 판정의 몫으로 남는다).
     *
     * @param targetSourceId {@link Fragments#targetSourceId} 와 같다
     */
    public boolean deniesTable(String sql, RequestAttributes attributes, Long targetSourceId) {
        Map<String, Object> manifest = manifest();
        if (!manifestHasAccessRules(manifest)) {
            return false;
        }
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, Dialect.of(dialect));
        } catch (RuntimeException e) {
            return false;
        }
        List<String> denied = AccessDenial.deniedTables(manifest, parsed, Dialect.of(dialect), attributes,
                targetSourceId);
        if (denied.isEmpty()) {
            return false;
        }
        log.info("access_shaping 테이블 거부 - tables: {}", denied);
        return true;
    }

    /** 이 semantic table 들(논리 이름) 중 이번 요청자에게 닫힌 것이 있는가 — 어느 DB Source 의 것이든 제 규칙으로 본다. */
    public boolean deniesAnyOf(Collection<String> semanticTableNames, RequestAttributes attributes) {
        Set<String> denied = new LinkedHashSet<>(AccessDenial.deniedTableNames(manifest(), attributes));
        denied.retainAll(semanticTableNames);
        if (denied.isEmpty()) {
            return false;
        }
        log.info("access_shaping 테이블 거부 - tables: {}", denied);
        return true;
    }

    /** 이 셰이퍼가 보는 Semantic Layer version. {@code null} 이면 요청자 Universe 의 main 이다. */
    public Long ruleVersionId() {
        return semanticLayerLoader != null ? semanticLayerLoader.versionId() : null;
    }

    /**
     * 규칙 조각을 꽂기 전에 거는 후처리의 재료 — 실행 대상을 아는 쪽만 채울 수 있다.
     *
     * @param sources 조각의 subquery 가 짚은 테이블이 실행 대상과 같은 DB Source 에 있는가
     * @param encrypt 실행 대상이 암호화 표시를 받아 주는가(PROXY 연결). 본문과 같은 표시를 조각에도 건다
     * @param targetSourceId 이 문장이 실행될 DB Source 의 binding. 같은 이름의 테이블이 여러 소스에 있을 때 어느 semantic table 의
     *                      규칙을 걸지 가르는 근거라 모르면 {@code null} — 그때는 모호한 것으로 거부한다
     */
    public record Fragments(AccessRuleSources sources, boolean encrypt, Long targetSourceId) {

        /** 실행 대상을 모르는 경로 — 조각을 실행 대상과 같은 소스로 보고, 암호화 표시를 하지 않는다. */
        public static final Fragments NONE = new Fragments(AccessRuleSources.SAME_SOURCE, false, null);

        public Fragments {
            sources = sources == null ? AccessRuleSources.SAME_SOURCE : sources;
        }

        public Fragments(AccessRuleSources sources, boolean encrypt) {
            this(sources, encrypt, null);
        }
    }

    /**
     * 이 셰이퍼가 보는 manifest 에 Access Rule 이 하나라도 있는가 — 셰이핑이 실패했을 때 원본으로
     * degrade 해도 되는지(규칙 없음)와 거부해야 하는지(규칙 있음)를 가르는 판정이다.
     */
    public boolean hasAccessRules() {
        return manifestHasAccessRules(manifest());
    }

    /** 그 DB Source 의 그 물리 컬럼에 암호화나 복호화 키가 걸렸나({@link EncWrapper#isKeyed}). */
    public boolean keysColumn(String table, String column, Long sourceId) {
        return encryptionKeys(sourceId).isKeyed(table, column);
    }

    /**
     * 셰이핑이 보는 manifest 의 암호화·복호화 키 — 암호화 표시는 {@link #manifest} 대신 이것을 넘긴다.
     *
     * @param sourceId 문장이 실행될 DB Source 의 binding({@link EncWrapper.Keys#of(Map, Object)}). 모르면 {@code null}
     */
    public EncWrapper.Keys encryptionKeys(Long sourceId) {
        return catalogs().encryptionKeys(sourceId);
    }

    /**
     * 셰이핑이 보는 manifest 그대로. 암호화 표시가 이것을 읽는다 — 두 단계가 다른 SL version 을 보면 한쪽만
     * 적용된 문장이 나간다. null 허용(loader 없음).
     */
    public Map<String, Object> manifest() {
        return semanticLayerLoader != null ? semanticLayerLoader.loadSemanticLayer() : null;
    }

    /**
     * 셰이핑이 보는 것과 <b>같은 manifest</b> 에서 읽은 민감 컬럼 사전. 민감 컬럼이 없으면 null.
     *
     * <p>manifest 를 밖으로 내보내는 대신 여기서 해석해 돌려준다 — 결과 Masking 은 셰이핑과 같은 SL
     * version 을 봐야 한다(version 이 갈리면 가려야 할 컬럼을 모르는 채 결과를 적재한다).
     */
    public SensitiveMasker.Catalog sensitiveCatalog() {
        return catalogs().catalog();
    }

    /**
     * 운영자에게 나가는 화면에서 가려야 하는 컬럼의 사전 — {@link #sensitiveCatalog} 의 컬럼을 포함한다. 없으면 null.
     * 남는 기록(at-rest 암호화·trace 치환)의 판정에는 쓰지 않는다 — 그쪽은 {@link #sensitiveCatalog} 다.
     */
    public SensitiveMasker.Catalog operatorCatalog() {
        return catalogs().operatorCatalog();
    }

    /** API 호출자가 가리는 컬럼과 그 정책명. 없으면 null. */
    public SensitiveMasker.PolicyCatalog policyCatalog() {
        return catalogs().policyCatalog();
    }

    /** 일반 사용자에게 가려야 하는 컬럼의 사전 — {@link #operatorCatalog} 의 컬럼을 포함한다. 없으면 null. */
    public SensitiveMasker.Catalog userCatalog() {
        return catalogs().userCatalog();
    }

    private CatalogCache catalogs() {
        return catalogs(manifest());
    }

    private CatalogCache catalogs(Map<String, Object> manifest) {
        // 같은 manifest 인스턴스면 해석을 재사용한다 — 로더가 인스턴스 캐시라 참조 동일성이 곧
        // "같은 SL version" 이다. 경합해서 두 번 해석해도 결과가 같아 잠그지 않는다.
        CatalogCache cached = catalogCache;
        if (manifest != null && cached != null && cached.manifest() == manifest) {
            return cached;
        }
        CatalogCache resolved = new CatalogCache(manifest,
                SensitiveMasker.catalog(manifest), SensitiveMasker.operatorCatalog(manifest),
                SensitiveMasker.userCatalog(manifest), SensitiveMasker.policyCatalog(manifest),
                EncWrapper.Keys.of(manifest), new ConcurrentHashMap<>());
        this.catalogCache = resolved;
        return resolved;
    }

    /**
     * 미리보기·검증용 — 후보 규칙이 든 manifest 를 직접 실어 부른다(건너뛰기 최적화 없음).
     *
     * <p>이름이 {@link #applyAccessRules} 와 다른 것이 의도다: 인자 하나 차이로 갈리는 오버로드였을
     * 때 {@code any()} 하나가 두 메서드에 다 맞아 호출부가 어느 쪽을 부르는지 읽히지 않았다.
     *
     * <p><b>{@code deny} 는 판정하지 않는다</b> — probe SQL 이 보호될 테이블 자신을 읽으므로,
     * 판정하면 같이 등록한 다른 규칙의 오타가 영영 검증되지 않는다.
     */
    public ShapeResult previewAccessRules(String sql, Map<String, Object> manifestOverride) {
        return shape(sql, dialect, manifestOverride);
    }

    /** 규칙 등록 검증용 — 조각이 다른 DB Source 를 짚으면 그 모양이 값으로 옮겨질 수 있는지까지 본다. */
    public ShapeResult previewAccessRules(String sql, Map<String, Object> manifestOverride,
                                          AccessRuleSources sources) {
        return previewAccessRules(sql, manifestOverride, sources, null);
    }

    /** @param targetSourceId 문장이 읽을 DB Source — 같은 이름의 테이블이 다른 소스에도 Semantic Table 로 있을 때 이 소스의 것으로 판정한다 */
    public ShapeResult previewAccessRules(String sql, Map<String, Object> manifestOverride,
                                          AccessRuleSources sources, Long targetSourceId) {
        return shape(sql, dialect, manifestOverride, RequestAttributes.empty(), false,
                new Fragments(sources, false, targetSourceId));
    }

    /**
     * 미리보기를 한 사람으로 — 그 사람의 Request Attribute 로 {@code deny} 와 조건 있는 열 제한까지 판정한다. 규칙 등록
     * 검증에는 쓰지 않는다: 위 이유로 검증은 속성 없이 한다.
     */
    public ShapeResult previewAccessRulesAs(String sql, Map<String, Object> manifestOverride,
                                            AccessRuleSources sources, RequestAttributes attributes) {
        return shape(sql, dialect, manifestOverride, attributes, true, new Fragments(sources, false));
    }

    // -- 셰이핑 --------------------------------------------------------

    public static ShapeResult shape(String sql, String dialectToken, Map<String, Object> manifest) {
        return shape(sql, dialectToken, manifest, RequestAttributes.empty(), false);
    }

    /**
     * @param attributes   {@code deny} 조건을 판정할 이번 요청의 속성
     * @param judgeDenials {@code deny} 규칙을 판정할 것인가. 규칙 등록 검증·미리보기는 {@code false} 다 —
     *                     probe SQL 이 보호된 테이블 자신을 읽으므로, 켜 두면 같이 등록한 다른 규칙의
     *                     오타가 영영 검증되지 않는다
     */
    public static ShapeResult shape(String sql, String dialectToken, Map<String, Object> manifest,
                                    RequestAttributes attributes, boolean judgeDenials) {
        return shape(sql, dialectToken, manifest, attributes, judgeDenials, Fragments.NONE);
    }

    static ShapeResult shape(String sql, String dialectToken, Map<String, Object> manifest,
                             RequestAttributes attributes, boolean judgeDenials, Fragments fragments) {
        return shape(sql, dialectToken, manifest, attributes, judgeDenials, fragments, null);
    }

    /** @param encryptionKeys {@code manifest} 에서 만든 키. {@code null} 이면 암호화 표시가 필요할 때 여기서 만든다 */
    private static ShapeResult shape(String sql, String dialectToken, Map<String, Object> manifest,
                                     RequestAttributes attributes, boolean judgeDenials, Fragments fragments,
                                     EncWrapper.Keys encryptionKeys) {
        Dialect at;
        try {
            at = Dialect.of(dialectToken);
        } catch (IllegalArgumentException e) {
            return ShapeResult.failed(e.getMessage());
        }
        if (manifest == null) {
            return ShapeResult.notApplied(sql);
        }

        // 여기부터는 규칙이 있는 manifest 다(진입 게이트를 지났거나 후보 규칙을 직접 실었다). 문장을
        // 못 읽으면 어느 규칙이 걸려야 하는지도 모르므로 원본을 내보낼 수 없다 — 거부한다(fail-closed).
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, at);
        } catch (RuntimeException e) {
            // 파서 메시지는 멈춘 자리의 토큰(조건 값일 수 있다)을 싣는다 — 로그에는 종류와 길이만, 메시지는 거부 사유로만.
            log.warn("access_shaping 파싱 실패 — 거부: {} (sqlLength={})", e.getClass().getSimpleName(),
                    sql != null ? sql.length() : null);
            return ShapeResult.rejected(sql, "쿼리를 읽을 수 없어 Access Rule 을 적용하지 못했습니다 - "
                    + "실행하지 않습니다: " + e.getMessage(), List.of());
        }

        // 인자로 테이블을 읽는 함수는 어느 semantic table 을 읽는지 모르므로, 이 실행 소스에 MANDATORY 규칙이 하나라도 있으면
        // 거부한다. 문장이 짚은 테이블만 보는 아래 판정(거부·준비·감싸기)은 이 테이블을 못 본다.
        String tableReadingCall = tableReadingCall(parsed, at.token());
        if (tableReadingCall != null
                && hasMandatoryRule(manifest, fragments != null ? fragments.targetSourceId() : null)) {
            log.info("access_shaping 인자로 테이블을 읽는 함수 — 거부: {}", tableReadingCall);
            return ShapeResult.rejected(sql, tableReadingCall + " 는 인자로 받은 테이블을 읽어 Access Rule 을 넣을 "
                    + "자리가 없습니다 - 실행하지 않습니다. 테이블을 FROM 에 이름으로 쓰세요.", List.of());
        }

        // 테이블 거부를 <b>가장 먼저</b> 판정한다. 뒤에 두면 규칙 결함 문구가 먼저 나가 어느 테이블이
        // 걸렸는지 알려 준다 — 그 문구는 테이블 이름을 싣는다.
        if (judgeDenials) {
            List<String> denied = AccessDenial.deniedTables(manifest, parsed, at, attributes,
                    fragments != null ? fragments.targetSourceId() : null);
            if (!denied.isEmpty()) {
                log.info("access_shaping 테이블 거부 - tables: {}", denied);
                return ShapeResult.tableDenied(sql);
            }
        }

        Sentinels sentinels = new Sentinels();
        List<String> invalidColumns = new ArrayList<>();
        SemanticTableIndex<Prepared> preparedByTable =
                new SemanticTableIndex<>(fragments != null ? fragments.targetSourceId() : null);

        Rejection rejection = prepareRules(manifest, at, sentinels, invalidColumns, preparedByTable,
                candidateTables(manifest, parsed, fragments != null ? fragments.targetSourceId() : null),
                attributes, fragments != null ? fragments : Fragments.NONE,
                encryptionKeys);
        if (rejection != null) {
            return ShapeResult.rejected(sql, rejection.reason(), invalidColumns);
        }
        if (!preparedByTable.hasValues()) {
            // FROM 객체에 규칙이 없어도 관계로 읽는 부모·자식 객체는 규칙을 받지 못한다 — 준비된 규칙이 없다는 이유로 건너뛰지 않는다.
            if (!at.derivedTables()) {
                Scope pathScope = ScopeBuilder.build(parsed, at).orElse(null);
                if (pathScope != null) {
                    ShapeResult refused = refuseRelationshipRead(sql, pathScope, manifest,
                            fragments != null ? fragments.targetSourceId() : null, invalidColumns);
                    if (refused != null) {
                        return refused;
                    }
                }
            }
            return ShapeResult.notApplied(sql, invalidColumns);
        }

        // 이름이 같은 테이블이 schema 마다(또는 실행 소스를 모르는 채 소스마다) 있고 그중 하나라도 규칙이 있는데 참조가 이를 안 밝혔으면,
        // DB 가 어느 쪽을 읽을지 여기서는 모른다 — 아무 쪽 규칙이나 걸면 다른 테이블의 행이 그 규칙 밖으로 나간다.
        for (Table table : parsed.findAll(Table.class)) {
            SemanticTableIndex.Lookup<Prepared> lookup = preparedByTable.find(table);
            if (lookup.ambiguous() && lookup.anyValue()) {
                return ShapeResult.rejected(sql, "테이블 '" + table.name() + "' 이 여러 schema 또는 DB Source 에 있어 어느 "
                        + "Access Rule 을 적용할지 정할 수 없습니다 - schema 를 붙이거나 Semantic Layer 의 table 이름으로 쓰세요.", invalidColumns);
            }
        }

        // 이름 해소가 안 되면(질의가 아니거나 읽을 수 없는 모양) 주입할 수 없다 — 어느 SELECT 가
        // 어느 테이블을 읽는지 모르는 채로 술어를 끼우면 엉뚱한 블록에 걸린다. 그렇다고 원본을
        // 내보내면 규칙이 걸려야 할 테이블을 짚은 문장이 무필터로 나간다 — 파싱 실패와 같은 거부다.
        Scope rootScope = ScopeBuilder.build(parsed, at).orElse(null);
        if (rootScope == null) {
            log.warn("access_shaping 이름 해소 실패 — 거부");
            return ShapeResult.rejected(sql, "쿼리의 테이블 참조를 풀 수 없어 Access Rule 을 적용하지 "
                    + "못했습니다 - 실행하지 않습니다.", invalidColumns);
        }

        // 감쌀 자리는 이름 해소가 FROM 소스로 등록한 참조뿐이다. VALUES 행 속 서브쿼리처럼 scope 를 받지 못한 자리가
        // 읽은 semantic table 은 어느 scope 에도 없어 아래 컬럼 판정과 감싸기를 둘 다 비켜 간다 — 그대로 두면
        // 행·열 권한 없이 나간다.
        List<String> unreached = unreachedSources(parsed, rootScope, preparedByTable);
        if (!unreached.isEmpty()) {
            return ShapeResult.rejected(sql,
                    "필수 Access Rule 을 넣을 자리를 찾지 못해 쿼리를 거부합니다: "
                            + String.join(", ", unreached), invalidColumns);
        }

        // 목록을 아는 규칙에 한해, 본문이 가려질 컬럼을 짚었는지 <b>실행 전에</b> 판정한다.
        List<String> deniedColumns = deniedColumnReferences(rootScope, preparedByTable);
        if (!deniedColumns.isEmpty()) {
            return ShapeResult.columnDenied(sql,
                    "열람 권한이 없는 컬럼을 참조해 쿼리를 실행하지 않았습니다: " + String.join(", ", deniedColumns),
                    deniedColumns, invalidColumns);
        }

        if (!at.derivedTables()) {
            return shapeInPlace(sql, parsed, rootScope, at, manifest, preparedByTable, sentinels, invalidColumns,
                    fragments != null ? fragments.targetSourceId() : null);
        }

        SqlRewrite rewrite = SqlRewrite.of(sql);
        List<AppliedRule> appliedRules = new ArrayList<>();
        List<KnownColumnList> knownColumnLists = new ArrayList<>();
        Set<List<Object>> seenRules = new HashSet<>();
        // 행이 좁혀질 수 있는 source node(where 술어·관계형 형태 인자) — 그 자리가 결과 의미를 뒤집는 자리인지 판정하는 재료다.
        List<Table> shapedTables = new ArrayList<>();

        // 관계형 형태를 <b>먼저</b> 넣는다. 두 재작성이 같은 지점(테이블 이름의 끝)에 편집을
        // 얹고 SqlRewrite 는 같은 지점의 삽입을 지시한 순서대로 넣으므로, 순서를 뒤집으면
        // `t WHERE 술어)(p1, p2)` 가 나온다 — 파라미터는 인라인 뷰 안쪽에 있어야 한다.
        List<String> relationFailed = new ArrayList<>();
        boolean applied = rewriteRelations(parsed, rootScope, preparedByTable, sentinels, rewrite, appliedRules,
                seenRules, relationFailed, shapedTables);
        if (!relationFailed.isEmpty()) {
            return ShapeResult.rejected(sql,
                    "관계형 형태(파라미터 함수) Access Rule 을 적용할 수 없어 쿼리를 거부합니다: "
                            + String.join(", ", relationFailed), invalidColumns);
        }

        List<String> wrapFailed = new ArrayList<>();
        Set<String> demoted = new LinkedHashSet<>();
        applied |= wrapSources(rootScope, at, preparedByTable, sentinels, rewrite, appliedRules,
                knownColumnLists, seenRules, wrapFailed, demoted, shapedTables);
        if (!wrapFailed.isEmpty()) {
            return ShapeResult.rejected(sql,
                    "필수 Access Rule 을 넣을 자리를 찾지 못해 쿼리를 거부합니다: "
                            + String.join(", ", wrapFailed), invalidColumns);
        }
        demoteSchemaQualifiedColumns(parsed, demoted, rewrite);

        if (!applied) {
            return ShapeResult.notApplied(sql, invalidColumns);
        }

        String shaped = rewrite.apply();
        // 자리는 주입한 텍스트 안에서만 찾는다 — 본문의 리터럴·주석에 사람·agent 가 쓴 {{…}} 는 원문 그대로 둘 글자다.
        List<Integer> slots = new ArrayList<>();
        for (SqlRewrite.Range range : rewrite.insertedRanges()) {
            slots.addAll(PlaceholderFiller.slots(shaped, range.start(), range.end()));
        }
        return ShapeResult.shaped(shaped, PlaceholderFiller.tokens(shaped, slots), slots,
                columnPlaceholders(appliedRules), appliedRules, knownColumnLists, AccessDistortion.detect(shapedTables));
    }

    // -- 규칙 준비 -----------------------------------------------------

    /**
     * semantic table 당 준비된 규칙. {@code predicates} 의 컬럼은 <b>수식 없이</b> 저장한다 — 술어는 인라인 뷰
     * 안으로 들어가고 거기엔 그 테이블 하나뿐이라 수식할 것이 없다.
     *
     * <p>{@code projections} 는 sentinel 이 살아 있는 상태의 투영 원소들이다(주입 직전 복원). 비어
     * 있으면 인라인 뷰의 투영은 {@code *} 다.
     */
    private static final class Prepared {

        private final List<PreparedPredicate> predicates = new ArrayList<>();
        private final List<String> viewParams = new ArrayList<>();
        private final List<String> projections = new ArrayList<>();
        private final List<Projection> projectionParts = new ArrayList<>();
        private final Set<String> visibleNames = new LinkedHashSet<>();
        private final Map<String, String> canonical;
        private final String model;
        private final String table;
        private final Map<String, String> columnNames;
        // 열·물리 주소 규칙은 여럿이 한 목록으로 합쳐져 한 번에 주입된다 — 그래서 설명도 type 별로 모아 둔다.
        private final Map<String, Set<String>> descriptions = new LinkedHashMap<>();
        private boolean namesKnown = true;
        private boolean hidesOnCondition;

        Prepared(Map<String, String> canonical, String model, String table, Map<String, String> columnNames) {
            this.canonical = canonical;
            this.model = model;
            this.table = table;
            this.columnNames = columnNames;
        }

        String model() {
            return model;
        }

        /**
         * 본문이 쓴 이름(소문자 물리 컬럼 또는 semantic column 이름)을 거부 응답의 표기로 — {@code 테이블.컬럼} semantic 이름에, 물리 이름이
         * 다르면 괄호로 물리 이름을 붙인다.
         */
        String reference(String lowered) {
            String physical = canonical.getOrDefault(lowered, lowered);
            String element = columnNames.getOrDefault(lowered, physical);
            String semantic = (model != null ? model : table) + "." + element;
            String physicalName = (table != null ? table : model) + "." + physical;
            return semantic.equalsIgnoreCase(physicalName) ? semantic : semantic + " (" + physicalName + ")";
        }

        /** 본문이 쓴 이름이 가리키는 물리 컬럼(소문자). 이 semantic table 의 열이 아니면 {@code null}. */
        String physicalOf(String lowered) {
            String physical = canonical.get(lowered);
            return physical == null ? null : physical.toLowerCase(Locale.ROOT);
        }

        /**
         * 본문이 쓸 수 있는 이 semantic table 의 이름(소문자) 중 뷰가 내보내지 않는 것과 그 거부 응답 표기({@link #reference}) —
         * 실행 전 판정이 막는 이름과 같은 기준이다.
         */
        Map<String, String> hiddenReferences() {
            Map<String, String> hidden = new LinkedHashMap<>();
            for (String name : canonical.keySet()) {
                if (!visibleNames.contains(physicalOf(name)) && !visibleNames.contains(name)) {
                    hidden.put(name, reference(name));
                }
            }
            return hidden;
        }

        void addDescription(String type, String description) {
            if (description != null) {
                descriptions.computeIfAbsent(type, k -> new LinkedHashSet<>()).add(description);
            }
        }

        /** 같은 type 의 설명 여럿은 한 줄로 잇는다. 없으면 {@code null}. */
        String description(String type) {
            Set<String> found = descriptions.get(type);
            return found == null || found.isEmpty() ? null : String.join(" · ", found);
        }

        List<PreparedPredicate> predicates() {
            return predicates;
        }

        List<String> viewParams() {
            return viewParams;
        }

        List<String> projections() {
            return projections;
        }

        Set<String> columns() {
            return canonical.keySet();
        }

        Set<String> visibleNames() {
            return visibleNames;
        }

        /** 조건이 참이 아니라 막을 열이 있다 — 보이는 열 목록을 quvi-data 가 계산해 낸 경우다. */
        boolean hidesOnCondition() {
            return hidesOnCondition;
        }

        /**
         * 이 뷰가 내보내는 이름을 <b>빠짐없이</b> 아는가. 투영이 비면 뷰의 투영은 {@code *} 라
         * 가려지는 것이 없고, placeholder·식이 섞이면 목록이 filler 몫이라 quvi-data 가 모른다 —
         * 어느 쪽이든 본문 참조를 실행 전에 판정할 수 없다.
         */
        boolean visibleKnown() {
            return namesKnown && !projections.isEmpty();
        }

        /**
         * 이미 있는 투영은 다시 담지 않는다 — 규칙이 여럿이면 목록이 겹치는 것이 정상이고(공통 키 컬럼),
         * 겹친 채로 이으면 뷰에 같은 이름이 두 번 생겨 바깥 본문의 그 컬럼 참조가 ambiguous 로 죽는다.
         * 유출이 아니라 무증상 실행 실패라 운영자가 원인을 찾을 단서가 없다.
         */
        void addProjection(Projection projection) {
            if (!projections.contains(projection.sql())) {
                projections.add(projection.sql());
                projectionParts.add(projection);
            }
            addVisible(projection.outputName());
        }

        /**
         * 막을 열을 읽는 투영을 뺀다. 읽는 열을 모르는 원소(채워지지 않은 {@code {{cols}}} 같은 리터럴)가
         * 있으면 {@code false} — 그 원소가 무엇을 내보낼지 몰라 막았다고 말할 수 없다.
         */
        boolean dropProjectionsReading(Set<String> hidden) {
            List<Projection> kept = new ArrayList<>();
            for (Projection part : projectionParts) {
                if (part.outputName() == null && part.reads().isEmpty()) {
                    return false;
                }
                if (Collections.disjoint(part.reads(), hidden)) {
                    kept.add(part);
                }
            }
            projections.clear();
            projectionParts.clear();
            visibleNames.clear();
            namesKnown = true;
            kept.forEach(this::addProjection);
            return true;
        }

        /** 출력 이름이 없는 원소가 하나라도 섞이면 집합 전체가 불완전해진다. */
        void addVisible(String outputName) {
            if (outputName == null || outputName.isBlank()) {
                namesKnown = false;
                return;
            }
            visibleNames.add(outputName.toLowerCase(Locale.ROOT));
        }
    }

    /**
     * 투영 원소 하나 — 뷰에 찍힐 SQL, 그것이 내보내는 이름({@code null} = 유도 불가), 그것이 읽는 열
     * (소문자 물리 이름). 읽는 열은 막을 열을 걸러 낼 때 본다 — 별칭({@code birth_date AS b})으로
     * 이름이 바뀌어도 값은 그 열에서 나온다.
     */
    private record Projection(String sql, String outputName, Set<String> reads) {
    }

    /** {@code mandatory} 는 이 술어를 못 넣었을 때 쿼리를 거부해야 하는지다. */
    private record PreparedPredicate(Expression predicate, boolean mandatory, String description) {
    }

    /**
     * 규칙 원문이 얽힌 거부 — 사유는 답 화면까지 가므로 식을 싣지 않고, 운영자가 고칠 원문은 로그로만 남긴다.
     */
    private static Rejection ruleRejection(String tableLabel, String ruleText, String reason) {
        log.warn("access_shaping 필수 규칙 거부 ({}): {} — 규칙: {}", tableLabel, reason, ruleText);
        return new Rejection(reason);
    }

    private record Rejection(String reason) {
    }

    // 규칙이 가리킨 이름 중 이 semantic table 에 없는 것 — 이미 담은 이름은 다시 담지 않는다. 모르는 type 은 where 로 읽는다(옛 동작).
    private static void addInvalid(List<String> invalidColumns, Collection<String> names) {
        for (String name : names) {
            if (!invalidColumns.contains(name)) {
                invalidColumns.add(name);
            }
        }
    }

    private static AccessRuleType ruleType(String token) {
        for (AccessRuleType candidate : AccessRuleType.values()) {
            if (candidate.token().equals(token)) {
                return candidate;
            }
        }
        return AccessRuleType.WHERE;
    }

    @SuppressWarnings("unchecked")
    private static Rejection prepareRules(Map<String, Object> manifest, Dialect dialect,
                                          Sentinels sentinels, List<String> invalidColumns,
                                          SemanticTableIndex<Prepared> preparedByTable,
                                          Set<Map<String, Object>> candidates,
                                          RequestAttributes attributes, Fragments fragments,
                                          EncWrapper.Keys encryptionKeys) {
        Object models = manifest.get("semantic_tables");
        if (!(models instanceof List<?> semanticTableList)) {
            return null;
        }
        // 규칙 술어마다 감싸므로 키는 여기서 한 번만 만든다 — 만들 때 manifest 전체를 훑는다.
        EncWrapper.Keys keys = encryptionKeys == null && fragments.encrypt()
                ? EncWrapper.Keys.of(manifest, fragments.targetSourceId()) : encryptionKeys;
        for (Object entry : semanticTableList) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> model = (Map<String, Object>) raw;
            List<?> rules = AccessRuleType.rulesOf(model);
            Map<String, Object> nodeRelation = model.get("node_relation") instanceof Map<?, ?> nr
                    ? (Map<String, Object>) nr : Map.of();
            // 문장의 참조가 후보로 삼지 않는 semantic table 의 규칙은 준비하지 않는다 — 준비는 규칙 결함으로 문장을 거부하고,
            // 조각이 가리킨 소스를 이 요청자로 조회한다. 이름만 같은 다른 DB Source·schema 의 것이 그러면 읽지도 않는 테이블의
            // 규칙이 문장을 거부한다.
            if (rules == null || rules.isEmpty() || !candidates.contains(model)) {
                preparedByTable.add(model, null);
                continue;
            }
            String tableLabel = text(nodeRelation.get("alias"));
            if (tableLabel == null) {
                tableLabel = text(model.get("name"));
            }
            if (tableLabel == null) {
                tableLabel = "?";
            }

            Map<String, String> columnsCanonical = AccessColumnVisibility.columnsOf(model);
            Set<String> selfNames = new LinkedHashSet<>();
            AccessRuleFragments.addLower(selfNames, text(model.get("name")));
            AccessRuleFragments.addLower(selfNames, text(nodeRelation.get("alias")));
            Prepared prepared = new Prepared(columnsCanonical, text(model.get("name")),
                    text(nodeRelation.get("alias")), semanticColumnNamesByColumn(model));
            // 이 요청자에게서 빠질 열(소문자 물리 이름) — 조건이 참이 아닌 막을 열 규칙들의 합.
            Set<String> hidden = new LinkedHashSet<>();

            for (Object ruleEntry : rules) {
                if (!(ruleEntry instanceof Map<?, ?> ruleRaw)) {
                    continue;
                }
                Map<String, Object> rule = (Map<String, Object>) ruleRaw;
                String expression = text(rule.get("expression"));
                if (expression == null || expression.isBlank()) {
                    continue;
                }
                expression = expression.strip();
                // 로그에는 운영자가 쓴 원문만 남긴다 — 아래에서 Request Attribute 값으로 채운 식은 이 요청자의 권한 값이다.
                String ruleText = expression;
                AccessRuleType type = ruleType(lower(rule.get("type"), AccessRuleType.WHERE.token()));
                boolean bestEffort = AccessRuleEnforcement.BEST_EFFORT.token()
                        .equals(lower(rule.get("enforcement"), AccessRuleEnforcement.MANDATORY.token()));
                String description = text(rule.get("description"));
                if (description != null) {
                    description = description.isBlank() ? null : description.strip();
                }
                String condition = text(rule.get("condition"));
                if (condition != null) {
                    condition = condition.isBlank() ? null : condition.strip();
                }

                // deny 는 source 를 다시 쓰지 않는다 — 판정은 AccessDenial 이 이미 끝냈다.
                if (type == AccessRuleType.DENY) {
                    continue;
                }

                if (type == AccessRuleType.RELATION) {
                    for (String parameter : expression.split(",")) {
                        String trimmed = parameter.strip();
                        if (!trimmed.isEmpty()) {
                            prepared.viewParams().add(sentinels.sentinelize(trimmed));
                        }
                    }
                    prepared.addDescription("relation", description);
                    continue;
                }

                if (type == AccessRuleType.COLUMN && condition != null) {
                    // 막을 열 모양 — 조건이 참인 사람에게는 막을 것이 없다. 판정을 못 하면(속성이 안 왔거나
                    // 이름이 안 맞으면) 참이 아니다: 막는 쪽으로 접힌다.
                    if (attributes != null && AccessDenial.isTrue(condition, attributes)) {
                        continue;
                    }
                    List<String> unknown = new ArrayList<>();
                    for (String name : expression.split(",")) {
                        String trimmed = name.strip();
                        if (trimmed.isEmpty()) {
                            continue;
                        }
                        String physical = columnsCanonical.get(trimmed.toLowerCase(Locale.ROOT));
                        if (physical == null) {
                            unknown.add(trimmed);
                        } else {
                            hidden.add(physical.toLowerCase(Locale.ROOT));
                        }
                    }
                    if (!unknown.isEmpty()) {
                        addInvalid(invalidColumns, unknown);
                        return new Rejection("테이블 '" + tableLabel + "'의 열 제한 규칙에 없는 컬럼이 있어 쿼리를 "
                                + "거부합니다: " + String.join(", ", unknown));
                    }
                    prepared.addDescription("column", description);
                    continue;
                }

                if (type == AccessRuleType.COLUMN) {
                    // 이 자리는 값이 아니라 <b>컬럼 이름</b>이다 — 값 치환({{var}} → '값')으로 채우면
                    // 뷰가 컬럼 대신 문자열 상수를 내보내 제한이 조용히 사라진다. 그래서 여기서
                    // 식별자로 먼저 채우고, 이 semantic table 의 컬럼이 아닌 이름은 안 채운다.
                    expression = AccessColumnVisibility.fillIdentifiers(
                            expression, columnsCanonical, attributes, text(model.get("name")));
                    List<String> badColumns = new ArrayList<>();
                    List<String> foreignColumns = new ArrayList<>();
                    List<Projection> projections = parseProjections(sentinels.sentinelize(expression),
                            dialect, columnsCanonical, selfNames, badColumns, foreignColumns);
                    if (projections != null && badColumns.isEmpty() && foreignColumns.isEmpty()) {
                        if (fragments.encrypt()) {
                            // 열 규칙은 항상 mandatory 라 감쌀 수 없는 자리는 규칙을 건너뛰지 않고 문장을 거부한다.
                            List<Projection> marked = new ArrayList<>();
                            for (Projection projection : projections) {
                                EncryptedProjection result = markEncryption(projection, dialect, keys, tableLabel);
                                if (result.rejection() != null) {
                                    return new Rejection("테이블 '" + tableLabel + "'의 필수 Access Rule 을 적용할 수 "
                                            + "없어 쿼리를 거부합니다: " + result.rejection());
                                }
                                marked.add(result.projection());
                            }
                            projections = marked;
                        }
                        projections.forEach(prepared::addProjection);
                        prepared.addDescription("column", description);
                        continue;
                    }
                    // COLUMN 은 enforcement 값과 무관하게 mandatory 다 — 건너뛰면 SQL 은 valid 한 채
                    // 제한 컬럼이 그대로 나간다(RELATION 의 "생략하면 invalid" 와 근거가 다르다).
                    addInvalid(invalidColumns, badColumns);
                    if (!foreignColumns.isEmpty()) {
                        return ruleRejection(tableLabel, ruleText, "테이블 '" + tableLabel
                                + "'의 열람 컬럼 규칙이 쿼리 쪽 이름(" + String.join(", ", foreignColumns)
                                + ")으로 수식돼 있어 적용할 수 없습니다 - 규칙의 컬럼은 수식 없이 쓰거나 그 "
                                + "테이블명으로만 수식합니다");
                    }
                    // WHERE 규칙과 같은 이유로 따옴표를 먼저 짚는다 — 목록 자리에서도 sentinel 이
                    // 따옴표를 붙이므로 두 겹이 되고, 원문만 되돌려주면 그것도 정상 SQL 로 읽힌다.
                    if (QUOTED_PLACEHOLDER.matcher(expression).find()) {
                        return ruleRejection(tableLabel, ruleText, "테이블 '" + tableLabel
                                + "'의 열람 컬럼 규칙에서 placeholder 에 따옴표가 붙어 있습니다 - {{변수}} 는 "
                                + "따옴표 없이 씁니다");
                    }
                    return badColumns.isEmpty()
                            ? ruleRejection(tableLabel, ruleText, "테이블 '" + tableLabel
                                    + "'의 열람 컬럼 규칙을 파싱할 수 없어 쿼리를 거부합니다")
                            : new Rejection("테이블 '" + tableLabel + "'의 열람 컬럼 규칙에 없는 컬럼이 있어 쿼리를 "
                                    + "거부합니다: " + String.join(", ", badColumns));
                }

                // 조각도 후처리를 거친다 — 다른 DB Source 를 짚은 subquery 는 값으로, 남은 이름은 물리 이름으로.
                // 꽂기는 여전히 마지막이다(아래 wrapSources).
                // 실행 소스를 안 받은 경로(미리보기)에서는 규칙이 걸린 semantic table 의 소스가 곧 실행 소스다.
                Object fragmentSourceId = fragments.targetSourceId() != null ? fragments.targetSourceId()
                        : model.get("universe_source_id");
                AccessRuleFragments.Compiled compiled = AccessRuleFragments.compile(
                        sentinels.sentinelize(expression), dialect, manifest, selfNames,
                        columnsCanonical.keySet(), fragments.sources(), sentinels::restore, attributes,
                        fragmentSourceId);
                if (compiled.rejected()) {
                    if (bestEffort) {
                        log.info("access_shaping best-effort 규칙 건너뜀 ({}): {}", tableLabel, compiled.rejection());
                        continue;
                    }
                    return new Rejection("테이블 '" + tableLabel + "'의 필수 Access Rule 을 적용할 수 없어 쿼리를 "
                            + "거부합니다: " + compiled.rejection());
                }
                Expression predicate = parsePredicate(compiled.sql(), dialect);
                List<String> bad = new ArrayList<>();
                List<String> foreign = new ArrayList<>();
                if (predicate != null) {
                    checkColumns(predicate, columnsCanonical, selfNames, bad, foreign);
                }
                if (predicate != null && bad.isEmpty() && foreign.isEmpty() && fragments.encrypt()) {
                    EncryptedPredicate marked = markEncryption(predicate, dialect, keys, tableLabel);
                    if (marked.rejection() != null) {
                        if (bestEffort) {
                            log.info("access_shaping best-effort 규칙 건너뜀 ({}): {}", tableLabel, marked.rejection());
                            continue;
                        }
                        return new Rejection("테이블 '" + tableLabel + "'의 필수 Access Rule 을 적용할 수 없어 "
                                + "쿼리를 거부합니다: " + marked.rejection());
                    }
                    predicate = marked.predicate();
                }
                if (predicate != null && bad.isEmpty() && foreign.isEmpty()) {
                    // OR·XOR 결합은 괄호로 보존한다 — AND 로 이으면 결합이 뒤집혀 규칙이 헐거워진다.
                    prepared.predicates().add(new PreparedPredicate(
                            predicate instanceof Or || predicate instanceof Xor ? parenthesize(predicate) : predicate,
                            !bestEffort, description));
                    continue;
                }
                addInvalid(invalidColumns, bad);
                if (bestEffort) {
                    log.info("access_shaping best-effort 규칙 건너뜀 ({}): {}", tableLabel, expression);
                    continue;
                }
                if (!foreign.isEmpty()) {
                    return ruleRejection(tableLabel, ruleText, "테이블 '" + tableLabel
                            + "'의 필수 Access Rule 이 쿼리 쪽 이름(" + String.join(", ", foreign)
                            + ")으로 수식돼 있어 적용할 수 없습니다 - 규칙의 컬럼은 수식 없이 쓰거나 그 "
                            + "테이블명으로만 수식합니다");
                }
                // 다른 사유보다 먼저 짚는다 — 원문만 되돌려주면 그 자체로 정상 SQL 이라 독자가
                // 원인에 도달할 수 없다. 따옴표 두 겹은 sentinel 치환 뒤에야 드러나고 그건 로그에만 있다.
                if (QUOTED_PLACEHOLDER.matcher(expression).find()) {
                    return ruleRejection(tableLabel, ruleText, "테이블 '" + tableLabel
                            + "'의 필수 Access Rule 에서 placeholder 에 따옴표가 붙어 있습니다 - {{변수}} 는 "
                            + "따옴표 없이 씁니다");
                }
                return bad.isEmpty()
                        ? ruleRejection(tableLabel, ruleText, "테이블 '" + tableLabel
                                + "'의 필수 Access Rule 을 파싱할 수 없어 쿼리를 거부합니다")
                        : new Rejection("테이블 '" + tableLabel + "'의 필수 Access Rule 에 없는 컬럼이 있어 쿼리를 "
                                + "거부합니다: " + String.join(", ", bad));
            }

            if (!hidden.isEmpty()) {
                prepared.hidesOnCondition = true;
                Rejection hideRejection = hideColumns(prepared, hidden, model, dialect, columnsCanonical,
                        selfNames, tableLabel);
                if (hideRejection != null) {
                    return hideRejection;
                }
            }

            boolean empty = prepared.predicates().isEmpty() && prepared.viewParams().isEmpty()
                    && prepared.projections().isEmpty();
            // 재작성 후 SQL 은 물리명을 쓰므로 그쪽이 주 매칭점이고, model.name 은 전개되지 않은 SQL 의 매칭점이다.
            preparedByTable.add(model, empty ? null : prepared);
        }
        return null;
    }

    /**
     * 문장의 참조가 색인에서 걸릴 수 있는 규칙 있는 semantic table — 규칙을 준비한 색인과 같은 순서·같은 실행 소스로 찾으므로,
     * 여기서 빠진 것은 어느 조회 결과에도 나오지 않는다. 원소는 manifest 의 그 맵 자체다(동일성으로 가른다).
     */
    @SuppressWarnings("unchecked")
    private static Set<Map<String, Object>> candidateTables(Map<String, Object> manifest, Expression parsed,
                                                            Object targetSourceId) {
        Set<Map<String, Object>> candidates = Collections.newSetFromMap(new IdentityHashMap<>());
        if (!(manifest.get("semantic_tables") instanceof List<?> semanticTableList)) {
            return candidates;
        }
        SemanticTableIndex<Map<String, Object>> index = new SemanticTableIndex<>(targetSourceId);
        for (Object entry : semanticTableList) {
            if (entry instanceof Map<?, ?> raw) {
                Map<String, Object> model = (Map<String, Object>) raw;
                List<?> rules = AccessRuleType.rulesOf(model);
                index.add(model, rules == null || rules.isEmpty() ? null : model);
            }
        }
        for (Table table : parsed.findAll(Table.class)) {
            for (Map<String, Object> model : index.candidates(table)) {
                if (model != null) {
                    candidates.add(model);
                }
            }
        }
        return candidates;
    }

    /**
     * 막을 열을 뷰의 투영에서 뺀다. 보이는 열 목록 규칙이 없으면 투영은 그 Semantic Table 의 열 전부에서 시작한다 —
     * 그래서 막을 열만 적으면 되고, 새로 생긴 열은 그대로 보인다.
     */
    private static Rejection hideColumns(Prepared prepared, Set<String> hidden, Map<String, Object> model,
                                         Dialect dialect, Map<String, String> columnsCanonical,
                                         Set<String> selfNames, String tableLabel) {
        if (prepared.projections().isEmpty()) {
            List<String> rest = new ArrayList<>();
            for (String column : semanticTableColumns(model)) {
                if (!hidden.contains(column.toLowerCase(Locale.ROOT))) {
                    rest.add(column);
                }
            }
            if (rest.isEmpty()) {
                return new Rejection("테이블 '" + tableLabel + "'에서 이 요청자에게 보이는 컬럼이 없어 쿼리를 "
                        + "거부합니다.");
            }
            List<String> bad = new ArrayList<>();
            List<String> foreign = new ArrayList<>();
            List<Projection> projections = parseProjections(String.join(", ", rest), dialect,
                    columnsCanonical, selfNames, bad, foreign);
            if (projections == null || !bad.isEmpty() || !foreign.isEmpty()) {
                return new Rejection("테이블 '" + tableLabel + "'의 열 목록을 만들 수 없어 쿼리를 거부합니다: "
                        + String.join(", ", rest));
            }
            projections.forEach(prepared::addProjection);
            return null;
        }
        if (!prepared.dropProjectionsReading(hidden)) {
            return new Rejection("테이블 '" + tableLabel + "'의 열 제한 규칙 중 보이는 열을 밖에서 받는 것이 있어 "
                    + "막을 열을 함께 적용할 수 없습니다.");
        }
        if (prepared.projections().isEmpty()) {
            return new Rejection("테이블 '" + tableLabel + "'에서 이 요청자에게 보이는 컬럼이 없어 쿼리를 "
                    + "거부합니다.");
        }
        return null;
    }

    /** Semantic Table 의 열 — Semantic Column 순서대로, 물리 이름으로, 한 번씩. */
    @SuppressWarnings("unchecked")
    private static List<String> semanticTableColumns(Map<String, Object> model) {
        Set<String> seen = new LinkedHashSet<>();
        List<String> out = new ArrayList<>();
        if (!(model.get("columns") instanceof List<?> elements)) {
            return out;
        }
        for (Object entry : elements) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> element = (Map<String, Object>) raw;
            String column = text(element.get("column"));
            if (column == null) {
                column = text(element.get("name"));
            }
            if (column != null && seen.add(column.toLowerCase(Locale.ROOT))) {
                out.add(column);
            }
        }
        return out;
    }

    /** {@code lower(물리 컬럼 또는 semantic column 이름)} → semantic column 이름 — 거부 응답이 semantic 이름으로 말하기 위한 역방향 색인. */
    @SuppressWarnings("unchecked")
    private static Map<String, String> semanticColumnNamesByColumn(Map<String, Object> model) {
        Map<String, String> names = new LinkedHashMap<>();
        if (!(model.get("columns") instanceof List<?> elements)) {
            return names;
        }
        for (Object entry : elements) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> element = (Map<String, Object>) raw;
            String name = text(element.get("name"));
            String column = text(element.get("column"));
            if (name == null) {
                continue;
            }
            names.putIfAbsent(name.toLowerCase(Locale.ROOT), name);
            if (column != null) {
                names.putIfAbsent(column.toLowerCase(Locale.ROOT), name);
            }
        }
        return names;
    }

    /** 암호화 표시를 거친 술어. {@code rejection} 이 있으면 그 규칙은 못 건다. */
    private record EncryptedPredicate(Expression predicate, String rejection) {
    }

    /** 암호화 표시를 거친 투영 원소. {@code rejection} 이 있으면 그 규칙은 못 건다. */
    private record EncryptedProjection(Projection projection, String rejection) {
    }

    private record MarkedHolder(Select select, String rejection) {
    }

    private static final String PROCESSING_FAILED = "암호화 컬럼을 처리하지 못했습니다.";

    /** 암호화 토큰 안에 들어간 sentinel — placeholder 자리는 감싸지 않는다(값을 채우는 쪽의 일이다). */
    private static final Pattern SENTINEL_IN_ENC_TOKEN =
            Pattern.compile("'\\{\\{enc\\.[^:}']*:(__RLS_PH_\\d+__)\\}\\}'");

    /**
     * 본문과 같은 암호화 표시를 규칙 조각에 건다 — 암호화 컬럼과 비교한 리터럴은 게이트웨이 토큰이 된다.
     *
     * <p>조각만 따로 감싸는 이유: 꽂은 뒤의 문장은 채우지 않은 placeholder 를 담아 다시 읽을 수 없고, 본문은
     * 이미 감싸져 있어 두 번 감싸면 거부된다. 그래서 조각을 그 semantic table 의 테이블 위에 세운 문장으로 감싼 뒤
     * 조건만 꺼낸다.
     *
     * <p><b>placeholder 자리는 감싸지 않는다.</b> 그 값은 실행 직전에 채우거나 게이트웨이가 채우는데, 여기서
     * sentinel 을 토큰에 넣으면 채울 자리가 사라진다 — 종전처럼 그 자리는 그대로 둔다.
     */
    private static EncryptedPredicate markEncryption(Expression predicate, Dialect dialect,
                                                     EncWrapper.Keys keys, String table) {
        MarkedHolder holder = markHolder("SELECT 1 FROM " + table + " WHERE " + predicate.sql(dialect), dialect, keys);
        if (holder.rejection() != null) {
            return new EncryptedPredicate(null, holder.rejection());
        }
        if (holder.select() == null) {
            return new EncryptedPredicate(predicate, null);
        }
        Where where = holder.select().where();
        Expression wrapped = where == null ? null : where.node("this");
        return wrapped == null
                ? new EncryptedPredicate(null, PROCESSING_FAILED)
                : new EncryptedPredicate(wrapped, null);
    }

    /** 열 규칙 투영 원소의 {@code CASE WHEN} 조건도 본문과 같이 감싼다 — 출력 이름·읽는 열은 그대로다. */
    private static EncryptedProjection markEncryption(Projection projection, Dialect dialect,
                                                      EncWrapper.Keys keys, String table) {
        MarkedHolder holder = markHolder("SELECT " + projection.sql() + " FROM " + table, dialect, keys);
        if (holder.rejection() != null) {
            return new EncryptedProjection(null, holder.rejection());
        }
        if (holder.select() == null) {
            return new EncryptedProjection(projection, null);
        }
        List<Expression> parts = holder.select().projections();
        return parts.size() != 1
                ? new EncryptedProjection(null, PROCESSING_FAILED)
                : new EncryptedProjection(
                        new Projection(parts.get(0).sql(dialect), projection.outputName(), projection.reads()), null);
    }

    /** {@code select} 가 {@code null} 이고 거부도 없으면 감쌀 자리가 없었던 것이다. */
    private static MarkedHolder markHolder(String holder, Dialect dialect, EncWrapper.Keys keys) {
        EncWrapper.Result result;
        try {
            result = EncWrapper.wrap(holder, dialect.token(), keys);
        } catch (RuntimeException e) {
            log.warn("access_shaping 조각 암호화 표시 실패: {}", e.getMessage());
            return new MarkedHolder(null, PROCESSING_FAILED);
        }
        if (result.isRejected()) {
            return new MarkedHolder(null, result.rejection());
        }
        if (!result.applied()) {
            return new MarkedHolder(null, null);
        }
        String marked = SENTINEL_IN_ENC_TOKEN.matcher(result.sql()).replaceAll("'$1'");
        try {
            Expression parsed = SqlAst.parseOne(marked, dialect);
            return parsed instanceof Select select
                    ? new MarkedHolder(select, null)
                    : new MarkedHolder(null, PROCESSING_FAILED);
        } catch (RuntimeException e) {
            log.warn("access_shaping 조각 암호화 표시 재파싱 실패: {}", e.getMessage());
            return new MarkedHolder(null, PROCESSING_FAILED);
        }
    }

    private static Expression parsePredicate(String sentinelized, Dialect dialect) {
        try {
            return AccessDenial.parsePredicate(sentinelized, dialect);
        } catch (RuntimeException e) {
            log.warn("access_shaping where 파싱 실패 ({}): {}", sentinelized, e.getMessage());
            return null;
        }
    }

    /**
     * 투영 목록 규칙을 {@code SELECT <목록>} holder 로 파싱해 원소별 SQL 로 돌려준다 — 컬럼 존재
     * 검사와 대소문자 보정은 WHERE 규칙과 같은 {@link #checkColumns} 를 쓴다. 파싱 실패면
     * {@code null}.
     *
     * <p>목록을 <b>파싱해야 하는</b> 이유는 relation 과 다르다. relation 인자는 물리 주소의 일부라
     * semantic table 컬럼일 필요조차 없지만(그래서 opaque splice 로 충분하다), 투영 원소는 그 테이블의 컬럼이라
     * WHERE 규칙과 같은 오타·표기가 그대로 나올 수 있다. 등록 시점에 안 잡으면 실행 시점에
     * "column does not exist" 로 터지는데, 그 신호는 <b>제한 컬럼을 참조한 본문</b>이 내는 신호와
     * 구분되지 않는다(그쪽은 정상 동작이다).
     *
     * <p>{@code {{변수}}} 는 sentinel(따옴표 리터럴)이라 투영 자리에서도 파싱된다 — {@link Column} 이
     * 아니라 리터럴로 갈라지므로 컬럼 검사를 받지 않고 그대로 통과한다. 리터럴 목록과 섞여도 같다.
     *
     * <p><b>원소를 낱개로 돌려주는 이유는 중복 접기다.</b> 호출자가 여러 규칙의 목록을 합칠 때
     * 이미 담은 투영을 건너뛰는데, 그 판정 키가 여기서 만든 <b>렌더된 문자열</b>이다. 표기 보정이
     * 먼저 걸리므로 {@code asset_code} 와 {@code ASSET_CODE} 는 같은 문자열이 되어 함께 접히고,
     * {@code ASSET_CODE AS code} 는 출력 이름이 달라 접히지 않는다(정당한 별개 투영이다).
     *
     * 자기 이름 수식은 떼고 렌더하므로 {@code assets.ASSET_CODE} 와 무수식 {@code ASSET_CODE} 도 접힌다.
     *
     * <p>접히지 않는 겹침이 하나 남는다 — placeholder 가 펼쳐질 목록과 리터럴의 겹침(quvi-data 는 그 목록을
     * 모른다 — 알면 identity-blind 가 깨진다).
     */
    private static List<Projection> parseProjections(String sentinelized, Dialect dialect,
                                                     Map<String, String> canonical, Set<String> selfNames,
                                                     List<String> bad, List<String> foreign) {
        Select holder;
        try {
            Expression parsed = SqlAst.parseOne("SELECT " + sentinelized, dialect);
            holder = parsed instanceof Select select ? select : null;
        } catch (RuntimeException e) {
            log.warn("access_shaping column 파싱 실패 ({}): {}", sentinelized, e.getMessage());
            return null;
        }
        if (holder == null || holder.projections().isEmpty()) {
            return null;
        }
        List<Projection> rendered = new ArrayList<>();
        for (Expression projection : holder.projections()) {
            // 표기 보정이 먼저다 — 출력 이름은 보정된 뒤의 것이라야 본문 참조와 맞춰볼 수 있다.
            checkColumns(projection, canonical, selfNames, bad, foreign);
            dropSelfQualifiers(projection, holder, selfNames);
            Set<String> reads = new LinkedHashSet<>();
            for (Column column : projection.findAll(Column.class)) {
                AccessRuleFragments.addLower(reads, column.name());
            }
            rendered.add(new Projection(projection.sql(dialect), outputName(projection), reads));
        }
        return rendered;
    }

    /**
     * 목록 최상위의 자기 이름 수식을 뗀다 — 인라인 뷰 안의 테이블은 본문이 그 자리에 쓴 이름 그대로라
     * semantic table 이름({@code assets})도 물리 이름도 거기서 해소된다는 보장이 없다. 뷰 안에는 그 테이블
     * 하나뿐이라 떼어도 모호해지지 않는다. 원소 안 서브쿼리의 컬럼은 건드리지 않는다 — 거기서 떼면 상관참조가
     * 서브쿼리 자기 소스로 바뀐다.
     */
    private static void dropSelfQualifiers(Expression projection, Select holder, Set<String> selfNames) {
        for (Column column : projection.findAll(Column.class)) {
            String qualifier = column.qualifier();
            if (qualifier == null || column.findAncestor(Select.class).orElse(null) != holder
                    || !selfNames.contains(qualifier.toLowerCase(Locale.ROOT))) {
                continue;
            }
            column.set("table", null);
            column.set("db", null);
            column.set("catalog", null);
        }
    }

    /**
     * 투영 원소가 뷰 <b>밖에서</b> 불리게 될 이름 — 별칭이 있으면 그것, 없으면 컬럼 이름이다.
     * 식·리터럴(placeholder sentinel 이 그렇다)은 {@code null} 이라 목록을 불완전으로 만든다.
     */
    private static String outputName(Expression projection) {
        if (projection instanceof Alias alias) {
            return alias.node("alias") instanceof Identifier name ? name.name() : null;
        }
        return projection instanceof Column column ? column.name() : null;
    }

    /**
     * 규칙이 짚은 컬럼을 semantic table 의 실제 표기로 고치고, 적용 불가 사유를 두 갈래로 갈라 담는다 —
     * {@code bad} 는 semantic table 에 <b>없는</b> 컬럼(오타), {@code foreign} 은 <b>쿼리 쪽 이름</b>으로
     * 수식된 컬럼이다. 규칙 안 서브쿼리가 자기 FROM 에 세운 이름으로 수식된 컬럼은 이 semantic table
     * 소속이 아니므로 검사도 보정도 하지 않는다 — 단 그 컬럼이 <b>그 서브쿼리 안</b>에 있을 때만이다.
     * 서브쿼리 밖(규칙 최상위)에서 그 이름은 해소되지 않으므로 쿼리 쪽 이름과 같이 {@code foreign} 이다.
     *
     * <p><b>함정 — {@code foreign} 은 옛 주입 자리에서만 우연히 동작했다.</b> 술어를 쿼리 본문
     * WHERE 에 넣던 시절에는 규칙이 질의의 별칭({@code b.dept_no})을 알고 있으면 그 자리에서
     * 해소됐다. 지금 술어는 인라인 뷰 안으로 들어가고 거기엔 그 이름이 없으므로, 걸러 두지 않으면
     * 등록은 통과하고 <b>실행 시점</b>에 "invalid identifier" 로 터진다.
     */
    private static void checkColumns(Expression predicate, Map<String, String> canonical,
                                     Set<String> selfNames,
                                     List<String> bad, List<String> foreign) {
        for (Column column : predicate.findAll(Column.class)) {
            String name = column.name();
            if (name == null || name.isBlank()) {
                continue;
            }
            String qualifier = column.qualifier();
            if (qualifier != null) {
                String lower = qualifier.toLowerCase(Locale.ROOT);
                if (enclosingSourceNames(column, predicate).contains(lower)) {
                    continue;
                }
                if (!selfNames.contains(lower)) {
                    if (!foreign.contains(qualifier)) {
                        foreign.add(qualifier);
                    }
                    continue;
                }
            }
            String actual = canonical.get(name.toLowerCase(Locale.ROOT));
            if (actual == null) {
                if (!bad.contains(name)) {
                    bad.add(name);
                }
            } else if (!actual.equals(name)) {
                column.identifier().set("this", actual);
            }
        }
    }

    /**
     * {@code column} 을 감싼 서브쿼리들이 <b>자기</b> FROM·JOIN 에 세운 이름 — {@code root} 까지만 올라간다.
     * 형제·하위 서브쿼리의 이름은 넣지 않는다: 그 자리에서는 해소되지 않는다.
     */
    private static Set<String> enclosingSourceNames(Column column, Expression root) {
        Set<String> names = new HashSet<>();
        for (Expression at = column; at != null && at != root.parent(); at = at.parent()) {
            if (!(at instanceof Select select)) {
                continue;
            }
            for (Table table : select.findAll(Table.class)) {
                if (table.findAncestor(Select.class).orElse(null) == select) {
                    AccessRuleFragments.addLower(names, table.name());
                    AccessRuleFragments.addLower(names, table.aliasName());
                }
            }
        }
        return names;
    }

    private static Expression parenthesize(Expression inner) {
        Paren paren = new Paren();
        paren.set("this", inner);
        return paren;
    }

    // -- 열 권한 참조 판정 ----------------------------------------------

    /**
     * 본문이 짚은 컬럼 중 <b>뷰가 내보내지 않는</b> 것 — 실행 전에 잡는 열 권한 위반.
     *
     * <p><b>왜 미리 잡나.</b> 안 잡으면 그 SQL 은 DB 까지 가서 이름 해소 실패로 죽고, 그 신호는
     * 호출자에게 권한이 아니라 <b>도구 실패</b>로 보인다 — 스키마에 버젓이 있는 이름이 없다는 말이라
     * 읽는 쪽이 원인 레이어를 짚지 못하고 같은 SQL 을 고쳐 쓴다.
     *
     * <p><b>거짓 양성이 없는 것이 이 판정의 계약이다.</b> semantic table 컬럼이면서 뷰 출력에 없는 이름만
     * 잡는다 — 오타는 semantic table 컬럼이 아니므로 그대로 DB 로 보내 원래의 문법 오류로 죽게 둔다. 오타를
     * 권한 거부라고 부르면 고칠 수 있는 것을 고칠 수 없는 것으로 바꿔 말하는 셈이다.
     *
     * <p>대신 거짓 음성은 남는다 — 소스가 둘 이상인 블록의 무수식 컬럼은 스키마 없이 소속을 못
     * 정하고, placeholder 형은 목록 자체를 모른다. 둘 다 실행 시점 신호로 넘어간다.
     *
     * <p>돌려주는 이름은 semantic {@code 테이블.컬럼} 이고, 물리 이름이 다르면 괄호로 붙인다.
     */
    private static List<String> deniedColumnReferences(Scope rootScope,
                                                       SemanticTableIndex<Prepared> preparedByTable) {
        List<String> denied = new ArrayList<>();
        for (Scope scope : rootScope.traverse()) {
            for (Column column : scope.columns()) {
                String name = column.name();
                // `t.*` 는 이름이 없다 — 뷰에 대해 전개되므로 위반이 아니다.
                if (name == null || name.isBlank()) {
                    continue;
                }
                // ORDER BY·GROUP BY·HAVING 의 무수식 이름이 같은 SELECT 의 출력 별칭이면, 숨긴 컬럼과
                // 이름이 같아도 DB 는 별칭으로 풀어 숨긴 컬럼을 건드리지 않는다 — 잡으면 거짓 양성이다.
                // 그 절을 별칭으로 풀지 않는 방언이면 DB 가 이름 해소 실패로 죽이고, 실행 시점 신호로
                // 같은 등급이 된다.
                if (column.qualifier() == null && AstNodes.aliasableClauseOf(column) != null
                        && AstNodes.projectionAlias(column.findAncestor(Select.class).orElse(null), name) != null) {
                    continue;
                }
                Table owner = ownerOf(scope, column);
                if (owner == null) {
                    continue;
                }
                Prepared prepared = preparedByTable.find(owner).value();
                if (prepared == null || !prepared.visibleKnown()) {
                    continue;
                }
                String lowered = lower(name);
                // 뷰가 내보내는 이름은 물리 이름이다 — 이름 해소를 못 거친 문장의 semantic 이름도 물리 이름으로 대조한다.
                String physical = prepared.physicalOf(lowered);
                if (physical == null || prepared.visibleNames().contains(physical)
                        || prepared.visibleNames().contains(lowered)) {
                    continue;
                }
                String reference = prepared.reference(lowered);
                if (!denied.contains(reference)) {
                    denied.add(reference);
                }
            }
        }
        return denied;
    }

    /**
     * 그 컬럼 참조가 붙는 실소스. 한정자가 있으면 이름 해소로 찾고(상관 참조가 있어 조상 chain 을
     * 타야 한다), 없으면 소스가 <b>하나뿐일 때만</b> 단정한다.
     */
    private static Table ownerOf(Scope scope, Column column) {
        String qualifier = column.qualifier();
        if (qualifier == null) {
            return scope.soleTable().orElse(null);
        }
        return scope.resolve(qualifier)
                .filter(Table.class::isInstance)
                .map(Table.class::cast)
                .orElse(null);
    }

    // -- 주입 ----------------------------------------------------------

    /**
     * 그 semantic table 의 source 참조를 권한이 적용된 인라인 뷰로 치환한다 —
     * {@code FROM sch.t a} → {@code FROM (SELECT 투영 FROM sch.t WHERE 술어) a}.
     * 술어·투영 어느 쪽이든 하나라도 있으면 감싼다(투영 규칙 단독으로도 뷰가 생긴다).
     *
     * <p><b>왜 쿼리 본문이 아니라 여기인가.</b> 본문 WHERE 에 AND 로 이으면 그 source 가 그 SELECT
     * 에서 맡은 조인 역할이 결과 의미를 바꾼다: outer join 의 null-supplying 측이면 LEFT JOIN 이
     * INNER JOIN 으로 붕괴해 권한과 무관한 부모 행까지 사라지고, anti-join 우변
     * ({@code LEFT JOIN … WHERE key IS NULL})이면 그 관용구가 항상 0행을 낸다. 조인 ON 절로 옮기는
     * 안은 더 나쁘다 — FULL OUTER JOIN 은 양쪽을 보존하므로 ON 에서 탈락한 권한 밖 행이 NULL 패딩된
     * 채 <b>자기 값과 함께</b> 나온다(fail-open). source 를 좁히면 그 이름이 등장하는 모든 문맥에서
     * 권한이 같게 성립하므로 조인 역할을 판별할 필요 자체가 없다.
     *
     * <p><b>별칭이 없으면 테이블 이름을 파생 테이블 별칭으로 단다.</b> 안 달면 PostgreSQL 이 파생
     * 테이블에 이름을 요구해 실행이 깨지고, 본문의 {@code t.col} 참조도 갈 곳이 없다.
     *
     * @param demoted 스키마 수식 참조를 2단으로 떨어뜨려야 하는 {@code 스키마\t테이블} 키가 담긴다
     */
    private static boolean wrapSources(Scope rootScope, Dialect dialect,
                                       SemanticTableIndex<Prepared> preparedByTable, Sentinels sentinels,
                                       SqlRewrite rewrite, List<AppliedRule> appliedRules,
                                       List<KnownColumnList> knownColumnLists,
                                       Set<List<Object>> seenRules, List<String> wrapFailed,
                                       Set<String> demoted, List<Table> shapedTables) {
        boolean applied = false;
        for (Scope scope : rootScope.traverse()) {
            for (Map.Entry<String, Object> source : scope.sources().entrySet()) {
                // 값이 Scope 면 CTE·파생 테이블이다 — 이름만 같을 뿐 그 semantic table 이 아니다.
                if (!(source.getValue() instanceof Table table)) {
                    continue;
                }
                Prepared prepared = preparedByTable.find(table).value();
                if (prepared == null
                        || (prepared.predicates().isEmpty() && prepared.projections().isEmpty())) {
                    continue;
                }
                Identifier name = table.identifier();
                if (name == null || !name.hasSpan()) {
                    // 이름 자리를 못 잡으면 감쌀 수 없다(테이블 함수 형태가 그렇다). mandatory 가
                    // 하나라도 있으면 거부한다 — 못 건 규칙을 넘기면 권한이 안 걸린 행이 나간다.
                    if (hasMandatory(prepared)) {
                        wrapFailed.add(table.name() != null ? table.name() : source.getKey());
                    }
                    continue;
                }
                String tableLabel = table.name() != null ? table.name() : source.getKey();

                List<String> rendered = new ArrayList<>();
                for (int i = 0; i < prepared.predicates().size(); i++) {
                    PreparedPredicate predicate = prepared.predicates().get(i);
                    String predicateSql = sentinels.restore(qualifyCorrelatedColumns(
                            predicate.predicate(), name, prepared.columns()).sql(dialect));
                    rendered.add("(" + predicateSql + ")");
                    record(appliedRules, seenRules, List.of(prepared, "where", i), tableLabel, "where", predicateSql,
                            prepared.model(), predicate.description());
                }

                // 투영 목록은 여기서 찍는 텍스트다 — 본문의 별표를 찾아 고치는 것이 아니므로
                // 사용자 SELECT 목록·COUNT(*)·중첩 SELECT 의 * 는 대상이 될 수가 없다.
                String projection = "*";
                if (!prepared.projections().isEmpty()) {
                    projection = sentinels.restore(String.join(", ", prepared.projections()));
                    AppliedRule columnRule = record(appliedRules, seenRules, List.of(prepared, "column"), tableLabel,
                            "column", projection, prepared.model(), prepared.description("column"));
                    if (columnRule != null && prepared.visibleKnown()) {
                        knownColumnLists.add(new KnownColumnList(columnRule, prepared.hiddenReferences()));
                    }
                }

                boolean aliased = table.node("alias") != null;
                int start = nameStart(table, name);
                rewrite.replaceRange(start, start, "(SELECT " + projection + " FROM ");
                rewrite.replaceRange(name.end(), name.end(),
                        (rendered.isEmpty() ? "" : " WHERE " + String.join(" AND ", rendered)) + ")"
                                + (aliased ? "" : " " + name.sql(dialect)));
                applied = true;
                // 투영 목록만 받은 source 는 행이 하나도 빠지지 않아 결과 의미가 뒤집힐 자리가 아니다 — 왜곡 판정에서 빼야
                // 열 규칙이 걸린 semantic table 의 모든 집계 답에 경고가 붙지 않는다(범위 안내는 그대로 남는다).
                if (!rendered.isEmpty()) {
                    shapedTables.add(table);
                }

                // 별칭이 없던 `sch.t` 는 이제 `t` 로만 불린다 — 파생 테이블 별칭에 스키마를
                // 붙일 수 없기 때문이다. 본문의 3단 참조를 나중에 함께 떨어뜨린다.
                if (!aliased && table.node("db") instanceof Identifier schema) {
                    demoted.add(lower(schema.name()) + "\t" + lower(name.name()));
                }
            }
        }
        return applied;
    }

    /**
     * FROM 에 질의를 둘 수 없는 방언(SOQL) — 행 권한 술어를 그 객체를 읽는 SELECT 의 WHERE 에 AND 로 잇는다. SOQL 의 SELECT 는
     * 객체 하나를 읽고 조인이 없어, 인라인 뷰로 감싸는 까닭(outer join 의 역할이 결과 의미를 바꾼다)이 없다 — semi·anti-join
     * 서브쿼리도 제 SELECT 의 WHERE 를 받으므로 그 객체를 좁힌 뷰와 같은 행을 읽는다.
     *
     * <p>열 권한은 보이는 열 목록을 quvi-data 가 다 알 때만 건다 — 감출 열을 짚은 문장은 앞의 판정이 이미 막았고, 목록 밖을 통째로
     * 읽는 {@code FIELDS(...)} 는 여기서 막는다. 목록이 placeholder·조건부라 모르면 걸 자리가 없어 거부한다. 물리 주소(relation)
     * 규칙도 이 문법에 자리가 없어 거부한다. 관계 경로로 읽는 부모 객체는 FROM 에 서지 않아 어느 규칙이 걸리는지 여기서 모른다 —
     * 이 소스에 규칙이 하나라도 있으면 경로를 쓴 문장을 거부한다. SELECT 목록의 자식 관계 서브쿼리도 같다 — 그 FROM 에는 객체
     * 이름이 아니라 관계 이름({@code Contacts})이 선다.
     */
    private static ShapeResult shapeInPlace(String sql, Expression parsed, Scope rootScope, Dialect dialect,
                                            Map<String, Object> manifest,
                                            SemanticTableIndex<Prepared> preparedByTable, Sentinels sentinels,
                                            List<String> invalidColumns, Object targetSourceId) {
        ShapeResult refused = refuseRelationshipRead(sql, rootScope, manifest, targetSourceId, invalidColumns);
        if (refused != null) {
            return refused;
        }
        SqlRewrite rewrite = SqlRewrite.of(sql);
        List<AppliedRule> appliedRules = new ArrayList<>();
        List<KnownColumnList> knownColumnLists = new ArrayList<>();
        Set<List<Object>> seenRules = new HashSet<>();
        List<Table> shapedTables = new ArrayList<>();
        boolean applied = false;
        for (Scope scope : rootScope.traverse()) {
            if (!(scope.expression() instanceof Select select)) {
                continue;
            }
            for (Map.Entry<String, Object> source : scope.sources().entrySet()) {
                if (!(source.getValue() instanceof Table table)) {
                    continue;
                }
                Prepared prepared = preparedByTable.find(table).value();
                if (prepared == null) {
                    continue;
                }
                String tableLabel = table.name() != null ? table.name() : source.getKey();
                if (!prepared.viewParams().isEmpty()) {
                    return ShapeResult.rejected(sql, "물리 주소(relation) Access Rule 은 " + dialect.token()
                            + " 문법에 넣을 자리가 없어 쿼리를 거부합니다: " + tableLabel, invalidColumns);
                }
                if (!prepared.projections().isEmpty()) {
                    // 조건부 열 권한은 목록을 quvi-data 가 계산해 알 수 있어도 이 방언에는 걸지 않는다.
                    if (!prepared.visibleKnown() || prepared.hidesOnCondition()) {
                        return ShapeResult.rejected(sql, "보이는 열을 미리 알 수 없는 열 권한(조건부·placeholder)은 "
                                + dialect.token() + " 에 걸 수 없어 쿼리를 거부합니다: " + tableLabel, invalidColumns);
                    }
                    if (readsFieldsByScope(select, dialect)) {
                        return ShapeResult.columnDenied(sql, "열 권한이 걸린 객체를 FIELDS(...) 로 읽을 수 없습니다 — "
                                + "읽을 field 를 이름으로 쓰세요: " + tableLabel, List.of(tableLabel), invalidColumns);
                    }
                    String projection = sentinels.restore(String.join(", ", prepared.projections()));
                    AppliedRule columnRule = record(appliedRules, seenRules, List.of(prepared, "column"), tableLabel,
                            "column", projection, prepared.model(), prepared.description("column"));
                    if (columnRule != null) {
                        knownColumnLists.add(new KnownColumnList(columnRule, prepared.hiddenReferences()));
                    }
                    applied = true;
                }
                if (prepared.predicates().isEmpty()) {
                    continue;
                }
                List<String> rendered = new ArrayList<>();
                for (int i = 0; i < prepared.predicates().size(); i++) {
                    PreparedPredicate predicate = prepared.predicates().get(i);
                    String predicateSql = sentinels.restore(predicate.predicate().sql(dialect));
                    rendered.add("(" + predicateSql + ")");
                    record(appliedRules, seenRules, List.of(prepared, "where", i), tableLabel, "where", predicateSql,
                            prepared.model(), predicate.description());
                }
                Expression where = select.node("where") == null ? null : select.node("where").node("this");
                Expression from = select.node("from");
                if (where != null && where.hasSpan()) {
                    rewrite.replaceRange(where.start(), where.start(), "(");
                    rewrite.replaceRange(where.end(), where.end(), ") AND " + String.join(" AND ", rendered));
                } else if (where == null && from != null && from.hasSpan()) {
                    rewrite.replaceRange(from.end(), from.end(), " WHERE " + String.join(" AND ", rendered));
                } else {
                    if (hasMandatory(prepared)) {
                        return ShapeResult.rejected(sql, "필수 Access Rule 을 넣을 자리를 찾지 못해 쿼리를 거부합니다: "
                                + tableLabel, invalidColumns);
                    }
                    continue;
                }
                applied = true;
                shapedTables.add(table);
            }
        }
        if (!applied) {
            return ShapeResult.notApplied(sql, invalidColumns);
        }
        String shaped = rewrite.apply();
        List<Integer> slots = new ArrayList<>();
        for (SqlRewrite.Range range : rewrite.insertedRanges()) {
            slots.addAll(PlaceholderFiller.slots(shaped, range.start(), range.end()));
        }
        return ShapeResult.shaped(shaped, PlaceholderFiller.tokens(shaped, slots), slots,
                columnPlaceholders(appliedRules), appliedRules, knownColumnLists, AccessDistortion.detect(shapedTables));
    }

    private static ShapeResult refuseRelationshipRead(String sql, Scope rootScope, Map<String, Object> manifest,
                                                      Object targetSourceId, List<String> invalidColumns) {
        String path = relationshipPath(sql, rootScope);
        String child = path == null ? childRelationship(rootScope) : null;
        if ((path == null && child == null) || !hasAnyRule(manifest, targetSourceId)) {
            return null;
        }
        if (child != null) {
            return ShapeResult.rejected(sql, "SELECT 안의 자식 관계 서브쿼리(" + child + ")로 읽는 자식 객체에는 Access Rule 을 "
                    + "걸 수 없어 쿼리를 거부합니다 — 자식 객체를 FROM 에 두고 따로 읽으세요.", invalidColumns);
        }
        return ShapeResult.rejected(sql, "관계 경로(" + path + ")로 읽는 부모 객체에는 Access Rule 을 걸 수 없어 쿼리를 "
                + "거부합니다 — 부모 객체를 FROM 에 두고 따로 읽으세요.", invalidColumns);
    }

    /** 한정자가 그 SELECT 의 FROM 이 세운 이름 하나가 아닌 첫 컬럼 참조의 원문 — 관계 경로다. 없으면 {@code null}. */
    private static String relationshipPath(String sql, Scope rootScope) {
        for (Scope scope : rootScope.traverse()) {
            for (Column column : scope.columns()) {
                String qualifier = column.qualifier();
                // 바깥 SELECT 의 이름은 보지 않는다 — SOQL 에는 상관 참조가 없어, 서브쿼리가 바깥과 같은 이름을 써도 제 객체에서 가는 경로다.
                if (qualifier == null
                        || (column.node("db") == null && scope.sources().containsKey(qualifier))) {
                    continue;
                }
                return column.hasSpan() ? sql.substring(column.start(), column.end()) : qualifier + "." + column.name();
            }
        }
        return null;
    }

    /** SELECT 목록 안 첫 서브쿼리가 FROM 에 둔 관계 이름. 그런 서브쿼리가 없으면 {@code null}. */
    private static String childRelationship(Scope rootScope) {
        for (Scope scope : rootScope.traverse()) {
            if (!(scope.expression() instanceof Select select)) {
                continue;
            }
            for (Expression projection : select.projections()) {
                Select child = projection.find(Select.class).orElse(null);
                if (child != null) {
                    return child.find(Table.class).map(Table::name).orElse("SELECT");
                }
            }
        }
        return null;
    }

    private static boolean readsFieldsByScope(Select select, Dialect dialect) {
        for (Expression projection : select.projections()) {
            if (projection instanceof Anonymous call && call.string("this") != null
                    && dialect.wordArgumentFunctions().contains(call.string("this").toUpperCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /** 실행 소스의 semantic table 에 규칙이 하나라도 있는가 — 요청자에게 걸리는지와 enforcement 는 보지 않는다. */
    @SuppressWarnings("unchecked")
    private static boolean hasAnyRule(Map<String, Object> manifest, Object targetSourceId) {
        if (!(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return false;
        }
        for (Object entry : semanticTables) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> model = (Map<String, Object>) raw;
            Object sourceId = model.get("universe_source_id");
            if (targetSourceId != null && sourceId != null
                    && !String.valueOf(sourceId).equals(String.valueOf(targetSourceId))) {
                continue;
            }
            List<?> rules = AccessRuleType.rulesOf(model);
            if (rules != null && !rules.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** {@link #TABLE_READING_FUNCTIONS} 에 든 호출의 원문 이름(괄호 포함) — 없으면 {@code null}. */
    private static String tableReadingCall(Expression parsed, String dialectToken) {
        Set<String> names = TABLE_READING_FUNCTIONS.get(dialectToken);
        if (names == null) {
            return null;
        }
        for (Anonymous call : parsed.findAll(Anonymous.class)) {
            String name = call.string("this");
            if (name == null) {
                continue;
            }
            String upper = name.toUpperCase(Locale.ROOT);
            for (String listed : names) {
                if (listed.endsWith("*") ? upper.startsWith(listed.substring(0, listed.length() - 1))
                        : upper.equals(listed)) {
                    return name + "()";
                }
            }
        }
        return null;
    }

    /**
     * 실행 소스의 semantic table 중 MANDATORY 로 다뤄지는 규칙이 하나라도 있는가. 요청자에게 걸리는지는 보지 않는다 —
     * 이 판정을 부르는 자리는 어느 테이블을 읽는지 모르는 자리라, 넓게 거부하는 쪽이 맞다.
     *
     * @param targetSourceId {@code null} 이면 모든 소스의 규칙을 본다
     */
    @SuppressWarnings("unchecked")
    private static boolean hasMandatoryRule(Map<String, Object> manifest, Object targetSourceId) {
        if (!(manifest.get("semantic_tables") instanceof List<?> semanticTables)) {
            return false;
        }
        for (Object entry : semanticTables) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> model = (Map<String, Object>) raw;
            Object sourceId = model.get("universe_source_id");
            if (targetSourceId != null && sourceId != null
                    && !String.valueOf(sourceId).equals(String.valueOf(targetSourceId))) {
                continue;
            }
            List<?> rules = AccessRuleType.rulesOf(model);
            if (rules == null) {
                continue;
            }
            for (Object ruleEntry : rules) {
                if (!(ruleEntry instanceof Map<?, ?> rule)) {
                    continue;
                }
                // where 만 저장된 enforcement 를 따른다. 나머지(relation·column·deny)는 항상 MANDATORY 다.
                if (ruleType(lower(rule.get("type"), AccessRuleType.WHERE.token())) != AccessRuleType.WHERE
                        || !AccessRuleEnforcement.BEST_EFFORT.token()
                                .equals(lower(rule.get("enforcement"), AccessRuleEnforcement.MANDATORY.token()))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 감쌀 규칙이 있는데 어느 scope 의 FROM 자리에도 없는 참조 중 mandatory 가 걸린 것. best-effort 만이면 건너뛴다. */
    private static List<String> unreachedSources(Expression parsed, Scope rootScope,
                                                 SemanticTableIndex<Prepared> preparedByTable) {
        Set<Table> reached = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Scope scope : rootScope.traverse()) {
            reached.addAll(scope.tables());
        }
        List<String> failed = new ArrayList<>();
        for (Table table : parsed.findAll(Table.class)) {
            if (reached.contains(table)) {
                continue;
            }
            Prepared prepared = preparedByTable.find(table).value();
            if (prepared == null
                    || (prepared.predicates().isEmpty() && prepared.projections().isEmpty())) {
                continue;
            }
            String tableLabel = table.name() != null ? table.name() : "?";
            if (hasMandatory(prepared)) {
                failed.add(tableLabel);
            } else {
                log.info("access_shaping best-effort 규칙 건너뜀 ({}): FROM 소스가 아닌 자리의 참조", tableLabel);
            }
        }
        return failed;
    }

    private static boolean hasMandatory(Prepared prepared) {
        // 투영 규칙은 항상 mandatory — 못 감싸면 제한 컬럼이 그대로 나간다.
        if (!prepared.projections().isEmpty()) {
            return true;
        }
        for (PreparedPredicate predicate : prepared.predicates()) {
            if (predicate.mandatory()) {
                return true;
            }
        }
        return false;
    }

    /** 감쌀 자리의 시작 — 스키마·카탈로그 접두를 포함한다. 별칭은 밖에 남는다. */
    private static int nameStart(Table table, Identifier name) {
        int start = name.start();
        for (String key : List.of("catalog", "db")) {
            Expression part = table.node(key);
            if (part != null && part.hasSpan() && part.start() < start) {
                start = part.start();
            }
        }
        return start;
    }

    /**
     * {@code sch.t} 를 감싸면 그 자리의 이름이 {@code t} 하나가 된다. 본문이 {@code sch.t.col} 로
     * 3단 참조하고 있으면 그 참조만 2단으로 떨어뜨린다 — 셰이핑(권한 모양을 넣는 것)이 아니라
     * <b>이름이 바뀐 자리를 가리키던 참조의 보정</b>이다. 2단 {@code t.col} 은 새 별칭에 그대로
     * 붙으므로 손대지 않는다.
     */
    private static void demoteSchemaQualifiedColumns(Expression parsed, Set<String> demoted,
                                                     SqlRewrite rewrite) {
        if (demoted.isEmpty()) {
            return;
        }
        for (Column column : parsed.findAll(Column.class)) {
            if (!(column.node("table") instanceof Identifier table)
                    || !(column.node("db") instanceof Identifier schema)
                    || !table.hasSpan()) {
                continue;
            }
            if (!demoted.contains(lower(schema.name()) + "\t" + lower(table.name()))) {
                continue;
            }
            Expression leftmost = column.node("catalog") instanceof Identifier catalog
                    && catalog.hasSpan() ? catalog : schema;
            if (leftmost.hasSpan() && leftmost.start() < table.start()) {
                rewrite.replaceRange(leftmost.start(), table.start(), "");
            }
        }
    }

    /**
     * 테이블 참조를 {@code table(p1, p2)} 로 재작성한다 — 이름 바로 뒤에 파라미터를 끼운다.
     * 스키마 접두와 별칭은 그 자리에 그대로 남는다.
     */
    private static boolean rewriteRelations(Expression parsed, Scope rootScope,
                                            SemanticTableIndex<Prepared> preparedByTable,
                                            Sentinels sentinels, SqlRewrite rewrite,
                                            List<AppliedRule> appliedRules, Set<List<Object>> seenRules,
                                            List<String> relationFailed, List<Table> shapedTables) {
        // 인라인 뷰와 같은 자리에만 건다. CTE 참조에 파라미터를 붙이면 DB 는 그것을 파라미터 객체 직접
        // 호출로 읽는데, 인라인 뷰는 CTE 를 건너뛰므로 그 자리에 행·열 권한이 빠진다(fail-open).
        Set<Table> cteReferences = cteReferences(rootScope);
        boolean applied = false;
        for (Table table : parsed.findAll(Table.class)) {
            if (cteReferences.contains(table)) {
                continue;
            }
            Prepared prepared = preparedByTable.find(table).value();
            if (prepared == null || prepared.viewParams().isEmpty()) {
                continue;
            }
            Identifier name = table.identifier();
            if (name == null || !name.hasSpan()) {
                relationFailed.add(table.name() != null ? table.name() : "?");
                continue;
            }
            // 주입되는 것은 원형이다 — sentinel 은 규칙을 파싱하려고 잠깐 쓴 것이지 SQL 에 나갈 값이 아니다.
            String parameters = sentinels.restore(String.join(", ", prepared.viewParams()));
            rewrite.insertAfter(name, "(" + parameters + ")");
            applied = true;
            shapedTables.add(table);
            record(appliedRules, seenRules, List.of(prepared, "relation"),
                    table.name() != null ? table.name() : "?", "relation",
                    table.name() + "(" + parameters + ")", prepared.model(), prepared.description("relation"));
        }
        return applied;
    }

    /** 이름은 테이블 자리에 있지만 CTE 를 가리키는 참조 — 실소스는 scope 의 source 값으로 반드시 등록된다. */
    static Set<Table> cteReferences(Scope rootScope) {
        Set<Table> sources = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<Table> named = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Scope scope : rootScope.traverse()) {
            named.addAll(scope.tables());
            for (Object source : scope.sources().values()) {
                if (source instanceof Table table) {
                    sources.add(table);
                }
            }
        }
        named.removeAll(sources);
        return named;
    }

    /**
     * 술어가 품은 서브쿼리 <b>안</b>의 무수식 semantic table 컬럼에만 인라인 뷰 안쪽 테이블 이름을 붙인 사본.
     *
     * <p>술어 본문은 수식하지 않는다 — 인라인 뷰 안에는 그 테이블 하나뿐이라 모호해질 수가 없다.
     * <b>서브쿼리 안은 다르다</b>: 거기엔 서브쿼리 자신의 source 가 있어서, 수식 없이 두면 상관참조가
     * 조용히 자기참조로 바뀐다({@code z.dept = dept} → {@code z.dept = z.dept}) — 문법은 맞고 필터만
     * 통째로 무력해진다.
     */
    private static Expression qualifyCorrelatedColumns(Expression predicate, Identifier name,
                                                       Set<String> columns) {
        Expression copy = predicate.copy();
        for (Select nested : copy.findAll(Select.class)) {
            for (Column column : nested.findAll(Column.class)) {
                String columnName = column.name();
                if (columnName == null || columnName.isBlank() || column.qualifier() != null) {
                    continue;
                }
                // 서브쿼리 자신의 컬럼이면 이 semantic table 소속이 아니다 — 건드리지 않는다.
                if (!columns.isEmpty() && !columns.contains(columnName.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                column.set("table", name.copy());
            }
        }
        return copy;
    }

    /**
     * 같은 규칙이 서브쿼리마다 주입돼도 한 번만 담는다 — 읽는 쪽이 알아야 하는 건 "무엇이
     * 덧붙었나" 이지 "몇 군데 붙었나" 가 아니다.
     */
    /** 새로 담았으면 그 규칙, 이미 담긴 규칙이면 {@code null}. */
    private static AppliedRule record(List<AppliedRule> appliedRules, Set<List<Object>> seen, List<Object> rule,
                               String table, String type, String expression,
                               String model, String description) {
        // 등록된 규칙으로 가린다 — 자리마다 테이블 표기(emp_info·EMP_INFO)와 상관참조 수식이 달라
        // 찍힌 문자열로 가리면 한 규칙이 여러 건이 된다. Prepared 는 semantic table 당 하나라 identity 다.
        if (!seen.add(rule)) {
            return null;
        }
        AppliedRule applied = new AppliedRule(table, type, expression, model, description);
        appliedRules.add(applied);
        return applied;
    }

    /** 열 권한 투영에 남은 토큰 — 식별자 채우기가 이미 거절한 자리라 값으로 다시 채우면 안 된다. */
    private static List<String> columnPlaceholders(List<AppliedRule> appliedRules) {
        List<String> out = new ArrayList<>();
        for (AppliedRule rule : appliedRules) {
            if (!"column".equals(rule.type())) {
                continue;
            }
            for (String token : remainingPlaceholders(rule.expression())) {
                if (!out.contains(token)) {
                    out.add(token);
                }
            }
        }
        return out;
    }

    /** 규칙 조각에 남은 토큰을 등장 순서로. */
    private static List<String> remainingPlaceholders(String fragment) {
        // 따옴표 안의 {{…}} 는 채울 변수가 아니라 리터럴이다(placeholder 는 따옴표 금지) — 셰이핑 앞에서
        // 심긴 암호화 토큰 '{{enc.정책명:값}}' 이 이 모양과 겹친다.
        return PlaceholderFiller.tokens(fragment, PlaceholderFiller.slots(fragment, 0, fragment.length()));
    }

    // -- sentinel ------------------------------------------------------

    /**
     * {@code {{변수}}} 는 그 자체로 SQL 이 아니다 — <b>규칙을 파싱하기 위해서만</b> 문자열
     * 리터럴로 바꾸고, 주입되는 텍스트에서 원형으로 되돌린다. 고객 SQL 은 이 치환을 거치지 않는다.
     */
    private static final class Sentinels {

        private final Map<String, String> tokenToSentinel = new LinkedHashMap<>();
        private final Map<String, String> sentinelToToken = new LinkedHashMap<>();

        String sentinelize(String value) {
            Matcher matcher = PLACEHOLDER.matcher(value);
            StringBuilder out = new StringBuilder();
            while (matcher.find()) {
                String token = matcher.group();
                String sentinel = tokenToSentinel.computeIfAbsent(token, key -> {
                    String made = "__RLS_PH_" + tokenToSentinel.size() + "__";
                    sentinelToToken.put(made, key);
                    return made;
                });
                matcher.appendReplacement(out, Matcher.quoteReplacement("'" + sentinel + "'"));
            }
            matcher.appendTail(out);
            return out.toString();
        }

        String restore(String text) {
            String out = text;
            for (Map.Entry<String, String> entry : sentinelToToken.entrySet()) {
                out = out.replace("'" + entry.getKey() + "'", entry.getValue());
            }
            return out;
        }
    }

    // -- 낱개 ----------------------------------------------------------

    /**
     * 파싱 건너뛰기 최적화의 진입 게이트 — <b>{@link #shape} 가 읽는 모양을 빠짐없이 인정해야 한다</b>.
     * 게이트가 규칙을 못 알아보면 예외도 경고도 없이 파싱조차 하지 않고 <b>무필터 SQL 이 그대로
     * 실행된다</b>. 규칙 직렬화 모양을 바꾸면서 여기를 같이 넓히지 않으면 그 실패가 그대로 돌아온다.
     */
    private static boolean manifestHasAccessRules(Map<String, Object> manifest) {
        if (manifest == null || !(manifest.get("semantic_tables") instanceof List<?> models)) {
            return false;
        }
        for (Object entry : models) {
            if (entry instanceof Map<?, ?> model) {
                List<?> rules = AccessRuleType.rulesOf(model);
                if (rules != null && !rules.isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String text(Object value) {
        return value == null ? null : value.toString();
    }

    private static String lower(Object value, String fallback) {
        String raw = text(value);
        return raw == null || raw.isBlank() ? fallback : raw.strip().toLowerCase(Locale.ROOT);
    }

    private static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    // -- 결과 ----------------------------------------------------------

    /**
     * SQL 에 주입된 규칙 한 건. {@code type} 은 {@code where}(인라인 뷰의 술어) ·
     * {@code column}(인라인 뷰의 투영 목록) · {@code relation}(테이블 파라미터 함수화) 중 하나이고,
     * {@code expression} 은 <b>주입된 그대로의 문자열</b>이라 화면·에이전트가 그대로 보여줄 수 있다.
     *
     * <p>{@code semanticTable}(Semantic Layer 이름)·{@code description}(운영자가 쓴 사용자용 설명)만이 사용자에게
     * 나가도 되는 값이다 — {@code table}·{@code expression} 은 물리 이름·권한값을 품는다({@link AccessDisclosure}).
     * 둘 다 {@code null} 허용.
     */
    public record AppliedRule(String table, String type, String expression, String semanticTable, String description) {

        public AppliedRule(String table, String type, String expression) {
            this(table, type, expression, null, null);
        }
    }

    /**
     * 보이는 목록을 quvi-data 가 아는 열 규칙과, 본문이 쓸 수 있는 그 semantic table 의 이름(소문자) 중 뷰가 내보내지 않는 것 → 실행 전
     * 판정과 같은 거부 응답 표기. 실행 전 판정이 소속을 정하지 못해 DB 로 보낸 참조(소스가 여럿인 블록의 무수식 이름)는 실행 시점에
     * 이것으로 가른다.
     */
    public record KnownColumnList(AppliedRule rule, Map<String, String> hiddenReferences) {

        public KnownColumnList {
            hiddenReferences = hiddenReferences != null ? Map.copyOf(hiddenReferences) : Map.of();
        }

        public Set<String> hiddenNames() {
            return hiddenReferences.keySet();
        }
    }

    /** 호출부가 {@code null} 을 따로 다루지 않도록 실패도 같은 타입으로 돌려준다. */
    public static final class ShapeResult {

        /** 테이블 거부의 고정 문구 — 무엇이 막혔는지 알리지 않는다. */
        public static final String TABLE_DENIED_REASON =
                "조회 권한이 없는 대상이 포함돼 있어 쿼리를 실행하지 않았습니다.";

        private final boolean success;
        private final boolean applied;
        private final boolean rejected;
        private final String shapedSql;
        private final String reason;
        private final String error;
        private final List<String> placeholders;
        private final List<String> columnPlaceholders;
        private final List<Integer> placeholderSlots;
        private final List<String> invalidColumns;
        private final List<AppliedRule> appliedRules;
        private final List<KnownColumnList> knownColumnLists;
        private final Set<String> distortionContexts;
        private final List<String> deniedColumns;
        private final boolean tableDenied;

        ShapeResult(boolean success, boolean applied, boolean rejected, String shapedSql,
                       String reason, String error, List<String> placeholders,
                       List<String> invalidColumns, List<AppliedRule> appliedRules,
                       Set<String> distortionContexts, List<String> deniedColumns) {
            this(success, applied, rejected, shapedSql, reason, error, placeholders, List.of(), List.of(),
                    invalidColumns, appliedRules, distortionContexts, deniedColumns, false);
        }

        ShapeResult(boolean success, boolean applied, boolean rejected, String shapedSql,
                       String reason, String error, List<String> placeholders,
                       List<String> columnPlaceholders, List<Integer> placeholderSlots,
                       List<String> invalidColumns, List<AppliedRule> appliedRules,
                       Set<String> distortionContexts, List<String> deniedColumns,
                       boolean tableDenied) {
            this(success, applied, rejected, shapedSql, reason, error, placeholders, columnPlaceholders,
                    placeholderSlots, invalidColumns, appliedRules, List.of(), distortionContexts, deniedColumns,
                    tableDenied);
        }

        ShapeResult(boolean success, boolean applied, boolean rejected, String shapedSql,
                       String reason, String error, List<String> placeholders,
                       List<String> columnPlaceholders, List<Integer> placeholderSlots,
                       List<String> invalidColumns, List<AppliedRule> appliedRules,
                       List<KnownColumnList> knownColumnLists,
                       Set<String> distortionContexts, List<String> deniedColumns,
                       boolean tableDenied) {
            this.tableDenied = tableDenied;
            this.success = success;
            this.applied = applied;
            this.rejected = rejected;
            this.shapedSql = shapedSql;
            this.reason = reason;
            this.error = error;
            this.placeholders = placeholders == null ? List.of() : List.copyOf(placeholders);
            this.columnPlaceholders = columnPlaceholders == null ? List.of() : List.copyOf(columnPlaceholders);
            this.placeholderSlots = placeholderSlots == null ? List.of() : List.copyOf(placeholderSlots);
            this.invalidColumns = invalidColumns == null ? List.of() : List.copyOf(invalidColumns);
            this.appliedRules = appliedRules == null ? List.of() : List.copyOf(appliedRules);
            this.knownColumnLists = knownColumnLists == null ? List.of() : List.copyOf(knownColumnLists);
            this.distortionContexts = distortionContexts == null
                    ? Set.of() : Set.copyOf(distortionContexts);
            this.deniedColumns = deniedColumns == null ? List.of() : List.copyOf(deniedColumns);
        }

        /** 규칙이 없거나 이 SQL 이 그 semantic table 을 안 짚었다 — 원본 SQL 그대로. */
        public static ShapeResult notApplied(String sql) {
            return notApplied(sql, List.of());
        }

        public static ShapeResult notApplied(String sql, List<String> invalidColumns) {
            return new ShapeResult(true, false, false, sql, null, null,
                    List.of(), invalidColumns, List.of(), Set.of(), List.of());
        }

        /** mandatory 규칙(또는 relation 형태)을 적용할 수 없다 — fail-closed. */
        public static ShapeResult rejected(String sql, String reason, List<String> invalidColumns) {
            return new ShapeResult(true, false, true, sql, reason, reason,
                    List.of(), invalidColumns, List.of(), Set.of(), List.of());
        }

        /**
         * 규칙은 걸 수 있지만 <b>본문이 가려질 컬럼을 짚었다</b> — 같은 fail-closed 인데 원인이
         * 반대편에 있다. 앞의 거부는 운영자가 규칙을 고쳐야 풀리고 이쪽은 질의를 고치면 풀린다.
         *
         * <p>{@code deniedColumns} 의 빈 문자열은 이름을 밝힐 수 없는 참조다 — 소비자는 걸러서 읽는다.
         */
        public static ShapeResult columnDenied(String sql, String reason,
                                                  List<String> deniedColumns,
                                                  List<String> invalidColumns) {
            return new ShapeResult(true, false, true, sql, reason, reason,
                    List.of(), invalidColumns, List.of(), Set.of(), deniedColumns);
        }

        /**
         * {@code deny} 규칙의 조건이 참이 아니다 — 그 semantic table 을 짚은 질의를 실행하지 않는다.
         *
         * <p><b>사유 문자열에 테이블 이름을 싣지 않는다.</b> 실으면 그 문자열이 LLM 컨텍스트를 거쳐
         * 답변으로 새어 "그런 테이블이 있다" 를 알린다 — 차단의 목적이 거기서 무너진다. 어느
         * 테이블이었는지는 운영 로그까지다.
         */
        public static ShapeResult tableDenied(String sql) {
            return new ShapeResult(true, false, true, sql, TABLE_DENIED_REASON, TABLE_DENIED_REASON,
                    List.of(), List.of(), List.of(), List.of(), List.of(), Set.of(), List.of(), true);
        }

        /** 주입된 결과 — 셰이핑 경로와 테스트가 함께 쓴다. */
        public static ShapeResult shaped(String shapedSql, List<String> placeholders,
                                            List<AppliedRule> appliedRules) {
            return shaped(shapedSql, placeholders, appliedRules, Set.of());
        }

        public static ShapeResult shaped(String shapedSql, List<String> placeholders,
                                            List<AppliedRule> appliedRules,
                                            Set<String> distortionContexts) {
            return shaped(shapedSql, placeholders, List.of(), appliedRules, distortionContexts);
        }

        /** 자리를 모르는 손 조립 결과 — 따옴표 밖의 토큰을 모두 자리로 본다. */
        public static ShapeResult shaped(String shapedSql, List<String> placeholders,
                                            List<String> columnPlaceholders,
                                            List<AppliedRule> appliedRules,
                                            Set<String> distortionContexts) {
            return shaped(shapedSql, placeholders,
                    shapedSql == null ? List.of() : PlaceholderFiller.slots(shapedSql, 0, shapedSql.length()),
                    columnPlaceholders, appliedRules, distortionContexts);
        }

        static ShapeResult shaped(String shapedSql, List<String> placeholders, List<Integer> placeholderSlots,
                                  List<String> columnPlaceholders, List<AppliedRule> appliedRules,
                                  Set<String> distortionContexts) {
            return shaped(shapedSql, placeholders, placeholderSlots, columnPlaceholders, appliedRules, List.of(),
                    distortionContexts);
        }

        static ShapeResult shaped(String shapedSql, List<String> placeholders, List<Integer> placeholderSlots,
                                  List<String> columnPlaceholders, List<AppliedRule> appliedRules,
                                  List<KnownColumnList> knownColumnLists, Set<String> distortionContexts) {
            return new ShapeResult(true, true, false, shapedSql, null, null, placeholders,
                    columnPlaceholders, placeholderSlots, List.of(), appliedRules, knownColumnLists,
                    distortionContexts, List.of(), false);
        }

        public static ShapeResult failed(String error) {
            return new ShapeResult(false, false, false, null, null, error,
                    List.of(), List.of(), List.of(), Set.of(), List.of());
        }

        public boolean isSuccess() {
            return success;
        }

        /** 하나라도 술어·관계형 형태가 주입됐으면 true. false 면 원본 SQL 그대로다. */
        public boolean isApplied() {
            return applied;
        }

        /** mandatory 규칙을 적용할 수 없어 쿼리를 거부해야 하면 true. */
        public boolean isRejected() {
            return rejected;
        }

        /**
         * 거부이되 원인이 {@code deny} 규칙이다 — 소비자가 응답 등급을 열 권한 거부와 맞추는 표식.
         * {@link #getDeniedColumns()} 가 비어 있다는 점에서 열 권한 거부와 다르므로 따로 둔다.
         */
        public boolean isTableDenied() {
            return tableDenied;
        }

        /** 거부 사유 — 에이전트 가시성용 메시지. */
        public String getReason() {
            return reason;
        }

        /** 셰이핑된 SQL. {@code applied=false} 면 원본과 같다. */
        public String getShapedSql() {
            return shapedSql;
        }

        /** 최종 SQL 에 남은 {@code {{…}}} 토큰(등장 순서). 리터럴만이면 빈 목록. */
        public List<String> getPlaceholders() {
            return placeholders;
        }

        /**
         * 셰이핑이 넣은 placeholder 의 시작 위치({@link #getShapedSql()} 기준, 오름차순). 본문의 리터럴·주석에 적힌
         * {@code {{…}}} 는 여기 없다 — 값 치환은 이 자리에만 한다. SQL 을 고친 뒤에는 위치가 맞지 않는다.
         */
        public List<Integer> getPlaceholderSlots() {
            return placeholderSlots;
        }

        /**
         * {@link #getPlaceholders()} 중 열 권한 투영 자리의 토큰. 이 자리는 값 치환
         * ({@link PlaceholderFiller})의 대상이 아니다 — 채우면 투영이 컬럼 대신 문자열 상수가 된다.
         */
        public List<String> getColumnPlaceholders() {
            return columnPlaceholders;
        }

        public String getError() {
            return error;
        }

        /**
         * semantic table 에 없는 컬럼명 — 규칙 미리보기 화면이 규칙 자체의 결함으로 읽는다.
         *
         * <p>⚠️ <b>주입이 성공한 결과에서는 비어 있다</b>(건너뛴 best-effort 규칙이 있어도).
         * 취향이 아니라 계약이다: {@code SemanticAccessRuleService} 가 이 목록이 비어 있지 않으면
         * 후보 규칙 전체를 {@code valid=false} 로 판정한다. 여기를 채우면 <b>일부만 못 건
         * 규칙 때문에 멀쩡한 규칙 등록이 막힌다</b>.
         */
        public List<String> getInvalidColumns() {
            return invalidColumns;
        }

        /**
         * 이번 셰이핑에서 <b>실제로 주입된</b> 규칙들 — 등록된 규칙 목록이 아니다(건너뛴
         * best-effort 제외, 대소문자 보정·괄호·placeholder 복원 반영).
         */
        public List<AppliedRule> getAppliedRules() {
            return appliedRules;
        }

        /** {@link #getAppliedRules()} 의 열 규칙 중 보이는 목록을 quvi-data 가 알아 실행 전 판정을 받은 것. */
        public List<KnownColumnList> getKnownColumnLists() {
            return knownColumnLists;
        }

        /**
         * 셰이핑된 source 가 결과의 <b>의미</b>를 뒤집는 자리에 있었으면 그 종류
         * ({@code negation}·{@code set_difference}·{@code anti_join}·{@code aggregate}).
         *
         * <p>비어 있음이 정상값이다 — 좁아지기만 한 셰이핑에는 아무것도 담기지 않는다.
         */
        public Set<String> getDistortionContexts() {
            return distortionContexts;
        }

        /**
         * 열람 권한 밖이라 거부를 부른 참조들({@code 테이블.컬럼}). 비어 있지 않으면 거부 사유가
         * 규칙 결함이 아니라 <b>질의</b>라는 뜻이다 — 소비자가 응답 등급을 그것으로 가른다.
         */
        public List<String> getDeniedColumns() {
            return deniedColumns;
        }
    }
}
