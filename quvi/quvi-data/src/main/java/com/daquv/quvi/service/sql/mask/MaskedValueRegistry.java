package com.daquv.quvi.service.sql.mask;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.util.Hashes;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 한 turn 이 가린 것 — "무엇을 가려야 하는가"(계획)와 "무엇을 가렸는가"(원본→가린 값).
 *
 * <p><b>왜 registry 인가.</b> 결과를 만드는 자리(ExecuteSql)와 그것을 기록하는 자리들이 시간상
 * 떨어져 있다. generation 행(prompt·output)은 turn <b>진행 중</b>에 쓰이고 결과 저장분은 turn 이
 * <b>끝난 뒤</b>에 쓰인다 — 값 집합을 결과 저장 시점에 처음 구하면, 그 전에 이미 쓰인 generation
 * 행에는 원본이 남는다. 그래서 값은 ExecuteSql 시점에 걷어 여기 모아 둔다.
 *
 * <p>수명은 turn 과 같다: {@code Nl2sqlWorkflowRegistry} 가 workflow 를 접을 때 {@link #clear}
 * 한다. 남겨 두면 끝난 turn 의 값으로 다음 turn 의 문장을 치환하게 된다.
 *
 * <p>인스턴스-로컬이다 — 한 turn 의 ExecuteSql·generation·결과 저장은 같은 JVM 에서 일어난다.
 */
@Slf4j
@Component
public class MaskedValueRegistry {

    /**
     * 한 문장의 결과 컬럼 판정 — 체크포인트에 실려 재개 turn 으로 넘어간다.
     *
     * @param columns      판정을 내린 결과의 컬럼 이름(순서 포함). 이어받은 쪽이 같은 결과인지 대조한다.
     * @param plan         결과 컬럼 위치 → Masking Format. 빈 맵은 "가릴 것 없음" 이다.
     * @param catalogPrint 판정에 쓴 사전의 지문
     */
    public record StatementJudgement(List<String> columns, Map<Integer, MaskFormat> plan, String catalogPrint) {

        public StatementJudgement {
            columns = columns == null ? List.of() : List.copyOf(columns);
            plan = plan == null ? Map.of() : Map.copyOf(plan);
            catalogPrint = catalogPrint == null ? "" : catalogPrint;
        }
    }

    private record Redaction(int size, Pattern pattern) {
    }

    /** 이어받은 판정을 이 문장에 쓸 수 있는가. {@code UNKNOWN} 은 이어받은 판정이 있는데 쓸 수 없는 경우다. */
    private record Inherited(Kind kind, Map<Integer, MaskFormat> plan) {
        enum Kind { NONE, UNKNOWN, KNOWN }

        static final Inherited NONE = new Inherited(Kind.NONE, Map.of());
        static final Inherited UNKNOWN = new Inherited(Kind.UNKNOWN, Map.of());

        static Inherited known(Map<Integer, MaskFormat> plan) {
            return new Inherited(Kind.KNOWN, plan);
        }
    }

    /**
     * 그 turn 의 Masking 계획 — {@code catalog} 는 SL version 이 정하고 {@code aliasTrace} 는 실행한 문장이
     * 쌓는다. 결과 저장분의 행을 가릴 때 이 둘로 masker 를 다시 세운다.
     */
    private static final class Plan {
        /**
         * 재개 turn 은 ExecuteSql 보다 먼저 계획이 선다(승계 복원) — 그때는 카탈로그가 없고,
         * 첫 실행이 들고 온다. 그래서 final 이 아니다.
         */
        private volatile SensitiveMasker.Catalog catalog;
        /** {@link #catalog} 의 지문 — 문장별 판정이 어느 사전으로 내려졌는지를 대조하는 데 쓴다. */
        private volatile String catalogPrint;
        /**
         * 이 turn 이 실행한 문장별 판정(체크포인트에 실려 가는 것). 승계한 것을 포함한다.
         * 삽입 순서를 지키고, 쓰는 스레드가 갈릴 수 있어 읽고 쓸 때 잠근다.
         */
        private final Map<String, StatementJudgement> recorded = new LinkedHashMap<>();
        /**
         * 체크포인트에서 이어받은 문장별 판정 — 재개 turn 에 사전이 없는 동안 이것이 그 문장의 판정이다.
         * 그 문장을 이 turn 이 다시 실행하면 새 판정이 이 항목을 대신한다.
         */
        private final ConcurrentMap<String, StatementJudgement> inherited = new ConcurrentHashMap<>();
        /** 이 turn 이 실행해 직접 판정한 문장. */
        private final Set<String> judgedHere = ConcurrentHashMap.newKeySet();
        /**
         * 체크포인트에서 되살린 계획이다 — 이 turn 이 실행하지 않았고 쓸 수 있는 이어받은 판정도 없는 문장은 앞선 실행의 것이라
         * 사전이 온 뒤에도 "모른다" 다. 지금 사전과 빈 라인리지로 새로 판정하면 앞선 실행의 별칭을 놓치고, 확정이 그 판정을 적는다.
         */
        private volatile boolean resumed;
        /**
         * 앞선 실행에 사전이 없었다(그 Universe 에 Masking 이 없었다) — 그 실행의 문장은 판정이 실리지 않았어도 "가릴 것 없음" 이다.
         * 이 turn 에 사전이 오면 그 빈 사전과 다른 것이라 그 문장은 다시 "모른다" 다.
         */
        private volatile boolean inheritedNoCatalog;
        /** alias(소문자) → 원천 컬럼. 문장이 여럿이면 누적하되 <b>민감한 쪽이 이긴다</b>. */
        private final Map<String, String> aliasTrace = new LinkedHashMap<>();
        /**
         * 실행한 문장 → 그 문장의 라인리지. 병합본({@link #aliasTrace})과 따로 둔다 — 결과는 문장마다
         * <b>그 문장의 것</b>으로 가리고 남겨야 한다. 병합본을 쓰면 다른 문장의 평문 대응(x→dept)이 이 문장의
         * 파생 컬럼(x=SUBSTR(ssn..))을 "되짚은 평문" 으로 보이게 해, 다음 turn 이 그 표본을 가리지 않는다.
         */
        private final Map<String, Map<String, String>> traceBySql = new LinkedHashMap<>();
        /** 조립 문장 → 그 조립이 읽은 적재의 추출 문장들. 조립 문장은 물리 컬럼을 짚지 않아 닿음을 이것으로 판정한다. */
        private final Map<String, String> reachBySql = new LinkedHashMap<>();
        /**
         * 원본 → 가린 값. 순서를 지키지 않는다 — 치환은 어차피 길이순으로 다시 정렬한다
         * ({@link SensitiveMasker#redact}). 결과를 만드는 스레드와 trace 를 쓰는 스레드가 갈릴 수
         * 있어 concurrent 맵이다.
         */
        private final ConcurrentMap<String, String> maskedValues = new ConcurrentHashMap<>();
        /**
         * {@link #maskedValues} 로 컴파일한 치환 패턴과 그때의 값 개수. 값은 더해지기만 해서 개수가 같으면 같은 집합이다 —
         * 값을 빼는 길을 내면 이 비교가 틀린다. 문장(WebSocket 으로 나가는 문자열 하나)마다 수천 개 대안을 다시 컴파일하지 않으려고 둔다.
         */
        private volatile Redaction redaction;
        /**
         * 이 turn 의 문장 하나라도 민감 컬럼에 닿았는가 — 저장물 at-rest 암호화의 스위치.
         * 여러 스레드가 세우므로 {@code true} 만 쓴다 — {@code |=} 는 읽고 쓰는 사이에 다른 스레드가 세운 {@code true} 를 덮어 지운다.
         */
        private volatile boolean touchedSensitive;

        /**
         * 체크포인트에서 값 집합을 되살리지 못했다 — 이 turn 이 무엇을 가려야 하는지 모른다.
         * 그러면 그 turn 의 저장분은 통째로 가린다(부분만 아는 채로 치환하면 나머지가 샌다).
         */
        private volatile boolean restoreFailed;

        Plan(SensitiveMasker.Catalog catalog) {
            this.catalog = catalog;
            this.catalogPrint = printOf(catalog);
        }

        /** 먼저 선 계획에 카탈로그를 붙인다. 이미 있으면 그대로 둔다(첫 것이 이 turn 의 것이다). */
        void adoptCatalog(SensitiveMasker.Catalog incoming) {
            if (catalog == null) {
                catalogPrint = printOf(incoming);
                catalog = incoming;
            }
        }

        void record(String sql, StatementJudgement judgement) {
            synchronized (recorded) {
                recorded.remove(sql);
                recorded.put(sql, judgement);
            }
            judgedHere.add(sql);
            inherited.remove(sql);
        }

        /** 이어받은 판정이 없는 문장을 판정할 수 없는가 — {@link #inheritedFor} 가 NONE 일 때 묻는다. */
        boolean cannotJudge(String sql) {
            return catalog == null || (resumed && (sql == null || !judgedHere.contains(sql)));
        }

        /** 이어받은 판정도 없고 이 turn 이 판정할 수도 없는 문장인가 — 체크포인트가 옛 형식이었거나 상한을 넘어 판정이 실리지 않았다. */
        boolean judgesNothingFor(String sql) {
            return sql != null && !inherited.containsKey(sql) && cannotJudge(sql) && !judgedWithoutCatalog();
        }

        /** 앞선 실행도 이 turn 도 사전이 없다 — 판정이 없는 문장은 가릴 것이 없다. */
        boolean judgedWithoutCatalog() {
            return inheritedNoCatalog && catalog == null;
        }

        void inherit(Map<String, StatementJudgement> judgements) {
            if (judgements == null) {
                return;
            }
            judgements.forEach((sql, judgement) -> {
                if (sql != null && judgement != null && judgement.columns() != null && judgement.plan() != null) {
                    inherited.put(sql, judgement);
                    synchronized (recorded) {
                        recorded.putIfAbsent(sql, judgement);
                    }
                }
            });
        }

        /**
         * 이어받은 판정으로 이 문장·이 결과를 가리는 계획 — {@link Inherited.Kind} 가 이어받은 것이 없는지,
         * 있는데 쓸 수 없는지, 쓸 수 있는지를 가른다.
         */
        Inherited inheritedFor(String sql, List<String> columnNames) {
            StatementJudgement judgement = sql == null ? null : inherited.get(sql);
            if (judgement == null) {
                return Inherited.NONE;
            }
            // 컬럼 이름이 다르면 이 판정이 본 결과가 아니다. 사전이 이미 와 있으면 그 사전이 판정 때의 것과 같아야 한다 —
            // 다르면 SL 이 바뀐 것이라 옛 판정이 지금 가려야 할 것을 놓칠 수 있다. 사전이 아직 없으면 대조할 수 없다.
            if (!judgement.columns().equals(columnNames)
                    || (catalog != null && !judgement.catalogPrint().equals(catalogPrint))) {
                return Inherited.UNKNOWN;
            }
            return Inherited.known(judgement.plan());
        }

        /** 이어받은 판정 중 지금 사전과 다른 사전으로 내려진 것이 있는가 — 그 문장은 {@link Inherited.Kind#UNKNOWN} 이다. */
        boolean inheritsStaleJudgement() {
            for (StatementJudgement judgement : inherited.values()) {
                if (isStale(judgement)) {
                    return true;
                }
            }
            return false;
        }

        /** 지금 사전과 다른 사전으로 내려진 판정인가. 사전이 아직 없으면 대조할 수 없어 false. */
        boolean isStale(StatementJudgement judgement) {
            return catalog != null && !judgement.catalogPrint().equals(catalogPrint);
        }

        /**
         * 같은 alias 를 두 문장이 서로 다른 원천에서 냈으면 민감한 쪽을 남긴다. 평문 쪽을 남기면
         * 대표 문장의 민감 컬럼이 판정에서 빠져 <b>가리지 못한 채</b> 적재된다.
         */
        synchronized void recordTrace(String sql, Map<String, String> trace) {
            if (sql != null && trace != null && !trace.isEmpty()) {
                traceBySql.put(sql, Map.copyOf(trace));
            }
            mergeTrace(trace);
        }

        synchronized Map<String, String> traceOf(String sql) {
            return sql == null ? null : traceBySql.get(sql);
        }

        synchronized void recordReach(String sql, String reach) {
            if (sql != null && reach != null) {
                reachBySql.put(sql, reach);
            }
        }

        synchronized String reachOf(String sql) {
            return sql == null ? null : reachBySql.get(sql);
        }

        synchronized void mergeTrace(Map<String, String> trace) {
            if (trace == null) {
                return;
            }
            trace.forEach((alias, source) -> {
                if (alias == null || source == null) {
                    return;
                }
                String existing = aliasTrace.get(alias);
                if (existing != null && catalog != null
                        && catalog.sensitive().containsKey(existing.toLowerCase(Locale.ROOT))) {
                    return;
                }
                aliasTrace.put(alias, source);
            });
        }

        void addValues(Map<String, String> values) {
            if (values != null) {
                values.forEach(maskedValues::putIfAbsent);
            }
        }

        Map<String, String> snapshotValues() {
            return Map.copyOf(maskedValues);
        }

        String redact(String text) {
            return SensitiveMasker.redact(text, maskedValues, this::redactionPattern);
        }

        private Pattern redactionPattern() {
            Redaction current = redaction;
            // 개수를 컴파일보다 먼저 잰다 — 그 사이 값이 더해져 패턴이 그것까지 담아도, 적힌 개수가 작아 다음 호출이 다시 짓는다.
            int size = maskedValues.size();
            if (current == null || current.size() != size) {
                current = new Redaction(size, SensitiveMasker.redactionPattern(maskedValues));
                redaction = current;
            }
            return current.pattern();
        }
    }

    private final ConcurrentMap<String, Plan> byWorkflow = new ConcurrentHashMap<>();

    /**
     * 일반 사용자에게 나가는 출구용 기록 — 같은 장치를 사전만 바꿔 한 벌 더 돌린다({@code userCatalog}).
     * 이 본체는 <b>남는 기록</b>(at-rest 암호화·trace 치환)의 것이라 섞으면 안 된다: 일반 사용자에게만 가리는 컬럼의
     * 값은 trace 에 원본으로 남아야 운영자가 본다. 회수({@link #clear})는 함께 한다.
     */
    private final MaskedValueRegistry forUsers;

    /**
     * 운영자에게 나가는 화면용 기록 — 본체의 컬럼에 화면에서만 가리는 컬럼을 더한 사전({@code operatorCatalog})으로 돈다.
     * 일반 사용자용과 같은 이유로 본체와 섞지 않는다: 화면에서만 가리는 컬럼의 값은 trace·저장분에 원본으로 남아야 한다.
     */
    private final MaskedValueRegistry forOperators;

    public MaskedValueRegistry() {
        this(true);
    }

    private MaskedValueRegistry(boolean withDisplayBooks) {
        this.forUsers = withDisplayBooks ? new MaskedValueRegistry(false) : null;
        this.forOperators = withDisplayBooks ? new MaskedValueRegistry(false) : null;
    }

    /** 일반 사용자용 기록. <b>계약</b>: 여기에 넘기는 사전은 {@code AccessShaper.userCatalog()} 다. */
    public MaskedValueRegistry forUsers() {
        return forUsers;
    }

    /** 운영자 화면용 기록. <b>계약</b>: 여기에 넘기는 사전은 {@code AccessShaper.operatorCatalog()} 다. */
    public MaskedValueRegistry forOperators() {
        return forOperators;
    }

    /**
     * 이 실행이 남긴 것을 걷는다 — 계획을 누적하고, 가려질 원본 값을 모은다.
     *
     * <p><b>캐리어를 바꾸지 않는다.</b> 결과 행은 at-rest 암호화로 저장되고 agent 는 원본을 보므로, 여기서
     * 만들 사본이 없다. 걷는 것은 LLM 입출력 기록을 별표로 굳힐 때 쓸 <b>치환 재료</b>뿐이다.
     *
     * @param catalog null 이면 no-op — 이 배포가 Masking 을 쓰지 않는다.
     */
    public void collect(String workflowId, SensitiveMasker.Catalog catalog, String sql,
                        Map<String, String> selectAliasTrace, SqlResult result) {
        collect(workflowId, catalog, sql, selectAliasTrace, null, result);
    }

    /** @param reach 조립 문장이 읽은 적재의 추출 문장들 — 이 문장의 판정이 끝까지 함께 쓴다. null 허용 */
    public void collect(String workflowId, SensitiveMasker.Catalog catalog, String sql,
                        Map<String, String> selectAliasTrace, String reach, SqlResult result) {
        if (workflowId == null || catalog == null || catalog.isEmpty() || result == null) {
            return;
        }
        Plan plan = planFor(workflowId, catalog);
        plan.recordTrace(sql, selectAliasTrace);
        plan.recordReach(sql, reach);
        if (SensitiveMasker.touchesSensitive(catalog, sql, selectAliasTrace)
                || SensitiveMasker.touchesSensitive(catalog, reach, null)) {
            plan.touchedSensitive = true;
        }
        SensitiveMasker.BatchMasker masker =
                SensitiveMasker.newBatchMasker(catalog, sql, selectAliasTrace, reach);
        if (masker != null) {
            masker.harvest(result.columns(), result.rows());
            plan.addValues(masker.maskedValues());
        }
        recordStatement(workflowId, sql, result.columns());
    }

    /**
     * 문장의 조건 리터럴 중 민감 컬럼과 비교되는 것을 치환 재료로 걷는다 — 결과 값과 같은 집합에 들어가
     * trace·도구 이력·답변의 같은 값을 함께 가린다. 실행 <b>전</b>에 부른다: 결과가 없어도 조건값은 이미 문장에 있다.
     *
     * @param catalog null 이면 no-op
     * @return 이 호출이 새로 걷은 값이 있는가
     */
    public boolean collectLiterals(String workflowId, SensitiveMasker.Catalog catalog,
                                   List<SqlAnalysisService.ComparisonSite> sites) {
        return collectLiterals(workflowId, catalog, sites, true);
    }

    /**
     * {@link #collectLiterals} 와 같되 turn 을 닿은 것({@link #holdsSensitive})으로 세우지 않는다 — 이 turn 이 실행하지 않고
     * 앞 turn 의 재생으로 대화에 실었을 뿐인 문장용. 닿음은 이 turn 의 문장이 민감 컬럼을 쓴 사실이라, 앞 turn 의 조건이
     * 이 turn 의 at-rest 암호화·token stream 을 정하지 않는다.
     */
    public boolean collectReplayedLiterals(String workflowId, SensitiveMasker.Catalog catalog,
                                           List<SqlAnalysisService.ComparisonSite> sites) {
        return collectLiterals(workflowId, catalog, sites, false);
    }

    private boolean collectLiterals(String workflowId, SensitiveMasker.Catalog catalog,
                                    List<SqlAnalysisService.ComparisonSite> sites, boolean touches) {
        if (workflowId == null || catalog == null || catalog.isEmpty()) {
            return false;
        }
        Map<String, String> values = SensitiveMasker.literalValues(catalog, sites);
        if (values.isEmpty()) {
            return false;
        }
        Plan plan = planFor(workflowId, catalog);
        if (touches) {
            plan.touchedSensitive = true;
        }
        plan.addValues(values);
        return true;
    }

    /**
     * 이 문장의 결과 컬럼 판정을 굳혀 체크포인트가 싣게 한다({@link #judgementsOf}). 결과의 컬럼 이름이 정해진 뒤에 부른다 —
     * streaming 경로는 흐름이 끝난 뒤, 힙 경로는 {@link #collect} 가 직접 부른다.
     *
     * <p>사전이 아직 없는 계획(재개 복원)에서는 기록하지 않는다 — 판정을 내릴 수 없다.
     */
    public void recordStatement(String workflowId, String sql, List<ColumnHeader> columns) {
        Plan plan = workflowId == null || sql == null || columns == null ? null : byWorkflow.get(workflowId);
        if (plan == null || plan.catalog == null) {
            return;
        }
        SensitiveMasker.BatchMasker masker = judge(plan, sql);
        Map<Integer, MaskFormat> columnPlan = masker == null ? Map.of() : masker.columnPlan(columns);
        // 헤더가 가린 컬럼도 닿음이다 — 실테이블의 SELECT * 는 본문·라인리지에 그 이름이 없다.
        if (!columnPlan.isEmpty()) {
            plan.touchedSensitive = true;
        }
        plan.record(sql, new StatementJudgement(columnNames(columns), columnPlan, plan.catalogPrint));
    }

    /** 재개 turn 에 쓸 수 있는 문장 수 상한 — 넘는 문장은 담지 않는다(그 문장은 재개 때 "모른다" 로 가려진다). */
    static final int MAX_JUDGED_STATEMENTS = 64;

    /** 체크포인트에 싣는 판정 전체의 크기 상한(문자). 문장 본문이 키라 문장이 길면 먼저 닿는다. */
    static final int MAX_JUDGEMENT_CHARS = 64_000;

    /**
     * 체크포인트에 실을 문장별 판정. 상한을 넘는 문장과 지금 사전과 다른 사전으로 내려진 이어받은 판정은 담지 않는다 — 담지 않은
     * 문장은 재개 turn 이 "모른다" 로 보고 가린다.
     */
    public Map<String, StatementJudgement> judgementsOf(String workflowId) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        if (plan == null) {
            return Map.of();
        }
        Map<String, StatementJudgement> out = new LinkedHashMap<>();
        int chars = 0;
        synchronized (plan.recorded) {
            for (Map.Entry<String, StatementJudgement> e : plan.recorded.entrySet()) {
                // 이 실행이 "모른다" 로 본 판정을 실으면 사전 없이 재개한 다음 실행이 그것을 믿고 덜 가린다 — "모른다" 가 풀린다.
                if (plan.isStale(e.getValue())) {
                    continue;
                }
                int size = e.getKey().length() + e.getValue().columns().stream().mapToInt(String::length).sum()
                        + e.getValue().plan().size() * 12 + e.getValue().catalogPrint().length();
                if (out.size() >= MAX_JUDGED_STATEMENTS || chars + size > MAX_JUDGEMENT_CHARS) {
                    continue;
                }
                chars += size;
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private static List<String> columnNames(List<ColumnHeader> columns) {
        List<String> names = new ArrayList<>(columns.size());
        for (ColumnHeader column : columns) {
            names.add(column == null || column.name() == null ? "" : column.name());
        }
        return names;
    }

    /** 사전이 어느 컬럼을 민감·평문으로 아는지의 지문. 사전이 없으면 빈 문자열. */
    private static String printOf(SensitiveMasker.Catalog catalog) {
        if (catalog == null) {
            return "";
        }
        StringBuilder canonical = new StringBuilder();
        new TreeMap<>(catalog.sensitive()).forEach((name, format) ->
                canonical.append(name).append('=').append(format.token()).append('\n'));
        canonical.append('|');
        List<String> known = new ArrayList<>(catalog.known());
        Collections.sort(known);
        known.forEach(name -> canonical.append(name).append('\n'));
        return Hashes.sha256Hex(canonical.toString());
    }

    /** streaming spill 처럼 batch 로 흐르는 경로가 자기 masker 를 만들 때. 가릴 것이 없으면 null. */
    public SensitiveMasker.BatchMasker newBatchMasker(String workflowId,
                                                      SensitiveMasker.Catalog catalog, String sql,
                                                      Map<String, String> selectAliasTrace) {
        return newBatchMasker(workflowId, catalog, sql, selectAliasTrace, null);
    }

    /** @param reach {@link #collect(String, SensitiveMasker.Catalog, String, Map, String, SqlResult)} 의 것 */
    public SensitiveMasker.BatchMasker newBatchMasker(String workflowId,
                                                      SensitiveMasker.Catalog catalog, String sql,
                                                      Map<String, String> selectAliasTrace, String reach) {
        if (workflowId == null || catalog == null || catalog.isEmpty()) {
            return null;
        }
        Plan plan = planFor(workflowId, catalog);
        plan.recordTrace(sql, selectAliasTrace);
        plan.recordReach(sql, reach);
        // 첫 batch 가 store 로 나가기 전에 at-rest 암호화 여부가 정해져 있어야 한다 — 그래서 헤더를 보기 전에 정한다.
        if (SensitiveMasker.touchesSensitive(catalog, sql, selectAliasTrace)
                || SensitiveMasker.touchesSensitive(catalog, reach, null)) {
            plan.touchedSensitive = true;
        }
        // 본문·라인리지가 못 짚는 닿음(실테이블의 SELECT *)은 헤더에서 드러난다 — 첫 batch 를 걷을 때라 아직 store 전이다.
        SensitiveMasker.BatchMasker masker = SensitiveMasker.newBatchMasker(catalog, sql, selectAliasTrace, reach);
        return masker == null ? null : masker.whenMasking(() -> plan.touchedSensitive = true);
    }

    // 재개 복원이 사전 없이 먼저 세운 계획이면 여기서 사전을 붙인다 — 안 붙이면 라벨 표본 Masking 이 no-op 이 된다.
    private Plan planFor(String workflowId, SensitiveMasker.Catalog catalog) {
        Plan plan = byWorkflow.computeIfAbsent(workflowId, key -> new Plan(catalog));
        plan.adoptCatalog(catalog);
        return plan;
    }

    /** batch 경로가 다 흐른 뒤 그 masker 가 걷은 값을 turn 에 합친다. */
    public void collectFrom(String workflowId, SensitiveMasker.BatchMasker masker) {
        if (workflowId == null || masker == null) {
            return;
        }
        Plan plan = byWorkflow.get(workflowId);
        if (plan != null) {
            plan.addValues(masker.maskedValues());
        }
    }

    /**
     * 이 turn 의 저장물(결과 행·답변 문장)을 at-rest 암호화해야 하는가.
     *
     * <p>"가린 값이 실제로 나왔는가" 가 아니라 "문장이 민감 컬럼에 닿았는가" 다. 0행이거나 그 컬럼이
     * 전부 null 이어도 at-rest 암호화한다 — 값이 없다는 것과 값이 없어도 되는 것은 다르고, 같은 저장 자리에
     * 다음에 값이 실린다. 반대로 민감 컬럼과 무관한 turn 은 at-rest 암호화하지 않는다: 이 배포의 모든 이력을
     * 키 하나에 묶으면 키를 잃었을 때 민감하지도 않은 결과까지 통째로 못 읽게 된다.
     */
    public boolean holdsSensitive(String workflowId) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        return plan != null && plan.touchedSensitive;
    }

    /**
     * 그 turn 의 계획으로 캐리어를 가린 사본. 가릴 것이 없으면 입력을 그대로 돌려준다.
     *
     * <p>부르는 곳은 사람에게 나가는 응답 항목과 라벨 LLM 에 보내는 표본이다. 결과 저장분은 별표가 아니라
     * at-rest 암호화로 가므로 여기를 쓰지 않는다.
     */
    public SqlResult masked(String workflowId, String sql, SqlResult result) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        if (plan == null || result == null) {
            return result;
        }
        Inherited inherited = plan.inheritedFor(sql, result.columns() == null ? null : columnNames(result.columns()));
        if (inherited.kind() == Inherited.Kind.KNOWN) {
            return SensitiveMasker.applyPlan(result, inherited.plan());
        }
        if (inherited.kind() == Inherited.Kind.UNKNOWN) {
            return SensitiveMasker.applyPlan(result, maskAll(result.columns()));
        }
        if (plan.cannotJudge(sql)) {
            // 재개 복원이 세운 계획에 이 문장의 쓸 수 있는 판정이 없다(사전이 아직 없거나, 이 turn 이 실행하지 않은 앞선 실행의
            // 문장) — 판정할 수 없으니 전부 가린다. 평문 컬럼까지 가려지는 과마스킹은 의도다(fail-closed). 앞선 실행이 닿지 않았어도
            // 그렇다: 대기하는 사이 그 문장의 컬럼에 Masking 이 켜졌을 수 있다. 앞선 실행에 사전이 없었고 지금도 없으면 가릴 것이 없다.
            return plan.judgedWithoutCatalog() ? result : SensitiveMasker.applyPlan(result, maskAll(result.columns()));
        }
        SensitiveMasker.Masked masked =
                SensitiveMasker.mask(plan.catalog, sql, traceFor(plan, sql), plan.reachOf(sql), result);
        plan.addValues(masked.maskedValues());
        return masked.result();
    }

    /**
     * 이 문장의 라인리지(결과 별칭 → 원천 컬럼). 결과 저장분에 함께 남겨, 다음 turn 이 지난 표본을 이번
     * turn 과 같은 판정으로 가리게 한다. 이 turn 이 그 문장을 실행하지 않았거나 라인리지가 비었으면 null —
     * 저장하지 않는다(다음 turn 은 빈 라인리지로 fail-closed 가린다).
     */
    public Map<String, String> lineageOf(String workflowId, String sql) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        return plan == null ? null : plan.traceOf(sql);
    }

    /**
     * 이 조립 문장이 읽은 적재의 추출 문장들 — 라인리지와 함께 결과 저장분에 남긴다. 조립 문장은 물리 컬럼을 짚지 않아, 이것
     * 없이 다시 판정하면 되짚지 못한 컬럼이 원본으로 나간다. 조립이 아니거나 이 turn 이 실행하지 않았으면 null.
     */
    public String reachOf(String workflowId, String sql) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        return plan == null ? null : plan.reachOf(sql);
    }

    /**
     * 이 문장의 결과 컬럼 중 사람에게 가려 보여야 하는 것(위치 → 형식). 결과 저장분에 함께 남긴다 —
     * 읽는 자리에는 이 turn 의 사전이 없다. 가릴 것이 없으면 빈 맵.
     *
     * @return <b>null = 판정할 수 없다</b>(재개 복원이 세운 계획에서 이 turn 이 실행하지 않았고 쓸 수 있는 이어받은 판정도 없는
     *         문장 — 사전이 왔어도 그렇다). 빈 맵("가릴 것
     *         없음")과 다르다 — 호출자는 판정을 적지 않는다. 앞서 적힌 판정이 있으면 그것이 남고, 없으면 읽는 쪽이 전부 가린다.
     */
    public Map<Integer, MaskFormat> columnPlanOf(String workflowId, String sql, List<ColumnHeader> columns) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        if (plan != null) {
            Inherited inherited = plan.inheritedFor(sql, columns == null ? null : columnNames(columns));
            if (inherited.kind() == Inherited.Kind.KNOWN) {
                return inherited.plan();
            }
            if (inherited.kind() == Inherited.Kind.UNKNOWN) {
                return null;
            }
        }
        if (plan != null && plan.cannotJudge(sql)) {
            // 빈 맵을 돌려주면 확정이 "가릴 것 없음" 을 적어 앞선 판정을 덮는다 — 모른다고 알려야 읽는 쪽이 전부 가린다.
            return null;
        }
        if (plan == null || columns == null) {
            return Map.of();
        }
        SensitiveMasker.BatchMasker masker = judge(plan, sql);
        return masker == null ? Map.of() : masker.columnPlan(columns);
    }

    private static Map<Integer, MaskFormat> maskAll(List<ColumnHeader> columns) {
        Map<Integer, MaskFormat> all = new LinkedHashMap<>();
        for (int c = 0; c < (columns == null ? 0 : columns.size()); c++) {
            all.put(c, MaskFormat.FULL);
        }
        return all;
    }

    // 그 문장의 라인리지로 판정한다 — 병합본을 쓰면 다른 문장의 평문 대응이 이 문장의 파생 컬럼을 되짚은
    // 평문으로 보이게 한다. 문장마다 저장되는 라인리지와 같은 것을 써야 읽는 쪽 판정과 어긋나지 않는다.
    private static Map<String, String> traceFor(Plan plan, String sql) {
        Map<String, String> own = plan.traceOf(sql);
        return own != null ? own : Map.of();
    }

    private static SensitiveMasker.BatchMasker judge(Plan plan, String sql) {
        return SensitiveMasker.newBatchMasker(plan.catalog, sql, traceFor(plan, sql), plan.reachOf(sql));
    }

    /** 이 turn 이 가린 원본 → 가린 값. 없으면 빈 맵. */
    public Map<String, String> maskedValues(String workflowId) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        return plan == null ? Map.of() : plan.snapshotValues();
    }

    /** 이 turn 이 승계한 Masking 기록을 되살리지 못했는가 — 값 집합이 전부가 아니다. */
    public boolean restoreFailed(String workflowId) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        return plan != null && plan.restoreFailed;
    }

    /**
     * 이 turn 이 가린 것이 하나도 없는가 — 민감 컬럼에 닿지 않았고, 가린 값이 없고, 승계한 기록도 온전하고, 이어받은 판정이 모두
     * 지금 사전의 것이다. 그러면 가린 사본이 보낸 것과 같아, 가릴 수 없는 provider 의 원본(암호화된 추론·서명된 생각)을 사본에
     * 그대로 둘 수 있다.
     */
    public boolean masksNothing(String workflowId) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        return plan == null || (!plan.touchedSensitive && !plan.restoreFailed && plan.snapshotValues().isEmpty()
                && !plan.inheritsStaleJudgement());
    }

    /**
     * 이 turn 에 판정을 쓸 수 없는 문장이 있는가 — 앞선 실행이 "가릴 것 없음" 으로 본 문장도 그 사이 SL 이 바뀌었으면, 또 판정이
     * 체크포인트에 실리지 않은 앞선 실행의 문장은(앞선 실행에 사전이 없었던 것이 아니면) 표 전체를 가려야 한다. 닿음
     * ({@link #holdsSensitive})과 따로 둔다: 닿음은 at-rest 암호화의 스위치라 이것으로 세우지 않는다.
     *
     * @param sqls 응답·저장분에 실리는 실행문들. 판정이 실리지 않은 문장은 이 기록이 모르므로 호출자가 넘겨야 한다 — 문서 함수의
     *             결과처럼 가리지 않는 항목은 빼고 넘긴다.
     */
    public boolean holdsUnknownJudgement(String workflowId, Collection<String> sqls) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        if (plan == null) {
            return false;
        }
        if (plan.inheritsStaleJudgement()) {
            return true;
        }
        for (String sql : sqls == null ? List.<String>of() : sqls) {
            if (plan.judgesNothingFor(sql)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 이 turn 이 사전 없이 끝나는가 — Masking 이 없는 Universe 의 turn 이라 문장마다 판정을 적지 않았다. 체크포인트가 실어, 재개
     * turn 이 판정이 없는 문장을 옛 체크포인트·상한 초과("모른다")와 가르게 한다.
     */
    public boolean judgesWithoutCatalog(String workflowId) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        return plan == null || plan.judgedWithoutCatalog();
    }

    /**
     * 문장에서 이 turn 이 가린 값을 치환한다. 가린 것이 없으면 입력 그대로.
     *
     * <p>체크포인트 복원에 실패한 turn 은 <b>본문을 통째로 버린다</b> — 무엇을 가려야 하는지 모르는
     * 채로 일부만 치환하면 나머지가 그대로 남는다.
     */
    public String redact(String workflowId, String text) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        if (plan == null) {
            return text;
        }
        if (plan.restoreFailed) {
            return text == null || text.isEmpty() ? text : SensitiveMasker.RESTORE_FAILED_MARKER;
        }
        return plan.redact(text);
    }

    /**
     * 지금의 {@link #redact} 를 굳힌 것 — turn 이 접혀 기록이 회수({@link #clear})된 뒤에 그 turn 의 글을 가리는 쪽이 쓴다. 굳힌 뒤
     * 더해진 값은 가리지 않는다.
     */
    public UnaryOperator<String> redactorOf(String workflowId) {
        Plan plan = workflowId == null ? null : byWorkflow.get(workflowId);
        if (plan == null) {
            return UnaryOperator.identity();
        }
        if (plan.restoreFailed) {
            return text -> text == null || text.isEmpty() ? text : SensitiveMasker.RESTORE_FAILED_MARKER;
        }
        Map<String, String> values = plan.snapshotValues();
        // 패턴은 한 번만 짓는다 — 넘친 집합은 redact 가 패턴을 부르지 않고 본문을 버린다
        Pattern pattern = values.isEmpty() || values.size() > SensitiveMasker.MAX_REDACT_VALUES ? null
                : SensitiveMasker.redactionPattern(values);
        return text -> SensitiveMasker.redact(text, values, () -> pattern);
    }

    /**
     * 승계한 turn 의 Masking 값 집합을 되살린다 — 재개된 turn 은 앞선 실행이 본 결과를 다시 보지 않으므로
     * 값 집합이 메모리에 없다. 체크포인트(암호화된 node state)에 실려 온 것을 여기로 돌려놓는다.
     *
     * @param values null 이면 <b>복원 실패</b>로 본다 — 이 필드가 생기기 전의 체크포인트라 무엇을
     *               가렸는지 모른다. <b>빈 맵은 실패가 아니다</b>: 가릴 것이 없었던 turn(ExecuteSql
     *               전에 실패) 이다. 민감 컬럼을 쓰지 않는 배포는 catalog 가 비어 이 경로를 타지 않는다.
     */
    public void restore(String workflowId, SensitiveMasker.Catalog catalog,
                        Map<String, String> values) {
        if (workflowId == null || catalog == null || catalog.isEmpty()) {
            return;
        }
        restore(workflowId, true, values);
        byWorkflow.get(workflowId).adoptCatalog(catalog);
    }

    /**
     * 사전 없이 되살린다 — ReQuestion 대기 turn 을 DB 체크포인트에서 복원하는 자리는 아직 SL manifest 를
     * 읽지 않았다. 사전은 그 turn 의 첫 ExecuteSql 이 들고 와 붙인다({@code Plan#adoptCatalog}).
     *
     * @param deploymentMasks 이 배포가 Masking 을 쓰는가. false 면 no-op — 가릴 것이 애초에 없다.
     * @param values          null = 복원 실패(무엇을 가렸는지 모른다), 빈 맵 = 가릴 것이 없었다.
     */
    public void restore(String workflowId, boolean deploymentMasks, Map<String, String> values) {
        restore(workflowId, deploymentMasks, values, null);
    }

    /**
     * @param judgements 앞선 실행이 문장마다 내린 판정({@link #judgementsOf}). null 이거나 비면 이어받은 판정이 없다 —
     *                   그 문장은 사전이 올 때까지 "모른다" 로 가려진다. {@code values} 가 null(복원 실패)이면 쓰지 않는다.
     */
    public void restore(String workflowId, boolean deploymentMasks, Map<String, String> values,
                        Map<String, StatementJudgement> judgements) {
        restore(workflowId, deploymentMasks, values, judgements, false);
    }

    /**
     * @param touched 앞선 실행이 민감 컬럼에 닿았는가({@link #holdsSensitive}) — 체크포인트가 값·판정과 따로 싣는다.
     *                false 는 "닿지 않았다" 가 아니라 "따로 실린 사실이 없다" 다: 그때는 값·판정으로만 짐작한다.
     */
    public void restore(String workflowId, boolean deploymentMasks, Map<String, String> values,
                        Map<String, StatementJudgement> judgements, boolean touched) {
        restore(workflowId, deploymentMasks, values, judgements, touched, false);
    }

    /**
     * @param withoutCatalog 앞선 실행에 사전이 없었는가({@link #judgesWithoutCatalog}). false 는 "따로 실린 사실이 없다" 다 —
     *                       판정이 없는 문장은 "모른다" 로 가려진다.
     */
    public void restore(String workflowId, boolean deploymentMasks, Map<String, String> values,
                        Map<String, StatementJudgement> judgements, boolean touched, boolean withoutCatalog) {
        if (workflowId == null || !deploymentMasks) {
            return;
        }
        Plan plan = byWorkflow.computeIfAbsent(workflowId, key -> new Plan(null));
        plan.resumed = true;
        if (values == null) {
            // 모르면 닫힌 쪽으로 — at-rest 암호화 스위치도 올리고 LLM 입출력 본문도 버린다.
            plan.touchedSensitive = true;
            plan.restoreFailed = true;
            log.warn("[mask] 승계 turn 의 Masking 값 복원 실패 — 저장분을 통째로 가린다. workflowId={}", workflowId);
            return;
        }
        // 앞선 실행이 가린 turn 만 at-rest 암호화 스위치를 올린다. 가릴 것 없던 turn 까지 올리면 이 turn 이
        // 민감 컬럼에 닿지 않아도 결과를 at-rest 암호화한다 — 닿으면 그때 collect 가 올린다.
        // 값 집합만 보면 안 된다: 짧은 값·null·0행은 값 집합에 들지 않는다. 그런 컬럼을 가린 판정이 있으면 닿은 것이다 —
        // 놓치면 첫 응답이 이어받은 판정을 쓰지 않고 그 문장의 표를 원본으로 내보낸다.
        // 둘 다 남기지 않는 닿음도 있다 — 조건에만 쓴 민감 컬럼(IS NOT NULL·짧은 LIKE 접두·수 비교)이다. 그래서 닿음을
        // 따로 받는다. 놓치면 재개한 turn 의 답변이 평문으로 적힌다.
        if (touched || !values.isEmpty() || masksAnyColumn(judgements)) {
            plan.touchedSensitive = true;
        }
        plan.addValues(values);
        plan.inherit(judgements);
        plan.inheritedNoCatalog = withoutCatalog;
    }

    private static boolean masksAnyColumn(Map<String, StatementJudgement> judgements) {
        if (judgements == null) {
            return false;
        }
        for (StatementJudgement judgement : judgements.values()) {
            if (judgement != null && !judgement.plan().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 지금 이 인스턴스에 Masking 을 쓰는 turn 이 하나도 없는가. Masking 을 안 쓰는 배포에서 호출자가
     * workflowId 해석(lazy 연관 로딩) 비용조차 물지 않게 하는 빠른 관문이다.
     */
    public boolean isEmpty() {
        return byWorkflow.isEmpty();
    }

    /** turn 종료 — 남겨 두면 다음 turn 의 문장을 남의 값으로 치환한다. */
    public void clear(String workflowId) {
        if (workflowId != null && byWorkflow.remove(workflowId) != null) {
            log.debug("[mask] turn Masking 기록 회수 - workflowId={}", workflowId);
        }
        if (forUsers != null) {
            forUsers.clear(workflowId);
        }
        if (forOperators != null) {
            forOperators.clear(workflowId);
        }
    }
}
