package com.daquv.quvi.service.nl2sql;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.trace.AnalysisEvidenceFilter;
import com.daquv.quvi.dto.trace.AnalysisEvidenceFilter.UserMatch;
import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.AnalysisEvidenceQueryRepository;
import com.daquv.quvi.repository.AnalysisEvidenceQueryRepository.Condition;
import com.daquv.quvi.repository.TraceQueryRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.ListSort;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Semantic Layer 항목 기준으로 분석 근거 기록을 모아 읽는다 — "이 Semantic Table·Expression·Join 을 누가 언제 후보로
 * 받고 썼나". 기록은 {@link AnalysisEvidenceRecorder} 가 적은 그 turn 의 모습이고 여기서 다시 계산하지 않는다.
 *
 * <p>읽을 수 있는 범위는 Trace 와 같다({@link TraceReadService#readScope}) — 질문은 사용자의 발화다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisEvidenceReadService {

    /** 집계가 한 번에 읽는 turn 상한 — 그 너머는 {@code truncated} 로 알린다. */
    public static final int MAX_SCAN = 2000;
    public static final String STAGE_USED = "used";
    public static final String STAGE_CANDIDATE = "candidate";

    private final AnalysisEvidenceQueryRepository repository;
    private final TextStoreService textStoreService;
    private final TraceReadService traceReadService;

    /** Semantic Table 하나와, 같은 turn 에 함께 오른 Expression·Join 의 단계별 건수. */
    @Transactional(readOnly = true)
    public Map<String, Object> summary(String requesterId, Set<QuviRole> roles, String modelName,
                                       AnalysisEvidenceFilter filter) {
        Optional<TraceScope> scope = traceReadService.readScope(requesterId, roles);
        Map<String, Object> out = new LinkedHashMap<>();
        TableAgg model = new TableAgg(modelName);
        Map<String, FragmentAgg> fragments = new LinkedHashMap<>();
        long total = 0;
        int scanned = 0;
        if (scope.isPresent()) {
            Condition condition = new Condition(
                    tags(AnalysisEvidenceRecorder.modelTag(modelName), null),
                    null, filter.userId(), filter.userMatch() == UserMatch.EXACT, filter.channel(), scope.get(),
                    filter.from(), filter.to());
            total = repository.count(condition);
            List<Workflow> recent = repository.findRecent(condition, MAX_SCAN);
            scanned = recent.size();
            Map<String, JsonNode> records = readRecords(recent);
            String key = fold(modelName);
            for (Workflow w : recent) {
                JsonNode record = records.get(w.getWorkflowId());
                if (record == null) {
                    continue;
                }
                boolean seenTable = false;
                Set<String> seenFragments = new LinkedHashSet<>();
                for (JsonNode item : record.path("items")) {
                    JsonNode evidence = item.path("evidence");
                    JsonNode m = findTable(evidence, key);
                    if (m != null) {
                        model.add(w, m, !seenTable);
                        seenTable = true;
                    }
                    addFragments(evidence.path("expressions"), AnalysisEvidenceRecorder.KIND_EXPRESSION,
                            w, fragments, seenFragments);
                    addFragments(evidence.path("joins"), AnalysisEvidenceRecorder.KIND_JOIN,
                            w, fragments, seenFragments);
                }
            }
        }
        out.put("table", model.toMap());
        List<Map<String, Object>> fragmentRows = new ArrayList<>();
        fragments.values().stream()
                .sorted((a, b) -> Integer.compare(b.candidates, a.candidates))
                .forEach(f -> fragmentRows.add(f.toMap()));
        out.put("fragments", fragmentRows);
        out.put("totalElements", total);
        out.put("scanned", scanned);
        out.put("truncated", total > scanned);
        return out;
    }

    /**
     * 항목 하나의 기록 — 한 줄은 답변 SQL 하나다. 쪽 나눔과 {@code totalElements} 는 답변(turn) 단위다 — 한 답변의
     * SQL 여럿이 여러 줄이 되므로 한 쪽의 줄 수는 {@code size} 를 넘을 수 있다.
     *
     * @param kind  {@code M}·{@code E}·{@code J}
     * @param key   Semantic Table 은 이름, Expression·Join 은 본문(expr) — 등록 본문이든 기록된 괄호 벗긴 글이든 같다
     * @param stage {@code used}(SQL 이 쓴 것만) · {@code candidate}(후보로만 남은 것 — 사용을 모르는 줄은 빠진다) · 그 밖은 전체
     * @param sort  요청에 실려 온 {@code 열,방향} 그대로 — 모르는 값은 최신순
     */
    @Transactional(readOnly = true)
    public Map<String, Object> records(String requesterId, Set<QuviRole> roles, String kind, String key,
                                       AnalysisEvidenceFilter filter, String stage, String sort, int page, int size) {
        ListSort.Resolved<ListSort.Property> resolved = AnalysisEvidenceQueryRepository.RECORD_SORT.resolve(sort);
        Optional<TraceScope> scope = traceReadService.readScope(requesterId, roles);
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> rows = new ArrayList<>();
        long total = 0;
        if (scope.isPresent()) {
            String tag = AnalysisEvidenceRecorder.KIND_TABLE.equals(kind)
                    ? AnalysisEvidenceRecorder.modelTag(key)
                    : AnalysisEvidenceRecorder.fragmentTag(kind, key);
            String usedTag = tag + ":" + AnalysisEvidenceRecorder.FLAG_USED;
            // 단계는 행(답 SQL 하나)마다 건다(SLR-C29) — 답 단위 태그는 고를 답을 미리 추릴 뿐이다. "후보로만" 을 답 단위로
            // 빼면, 한 SQL 이 쓰고 다른 SQL 은 후보로만 둔 답의 그 행까지 사라진다 — 그 행은 아래 행 판정이 가른다.
            Condition condition = new Condition(
                    tags(tag, STAGE_USED.equals(stage) ? usedTag : null),
                    null, filter.userId(), filter.userMatch() == UserMatch.EXACT, filter.channel(), scope.get(),
                    filter.from(), filter.to());
            TraceQueryRepository.Paged<Workflow> found = repository.findWorkflows(condition, resolved, page, size);
            total = found.total();
            Map<String, JsonNode> records = readRecords(found.content());
            for (Workflow w : found.content()) {
                JsonNode record = records.get(w.getWorkflowId());
                if (record == null) {
                    continue;
                }
                for (JsonNode item : record.path("items")) {
                    Map<String, Object> row = AnalysisEvidenceRecorder.KIND_TABLE.equals(kind)
                            ? tableRow(item.path("evidence"), fold(key))
                            : fragmentRow(item.path("evidence"), kind, key);
                    if (row == null || !stageMatches(stage, row)) {
                        continue;
                    }
                    row.put("workflow_id", w.getWorkflowId());
                    row.put("at", w.getWorkflowStart());
                    row.put("user_id", w.getUserId());
                    row.put("channel", AnalysisEvidenceQueryRepository.channelOf(w));
                    row.put("question", record.path("question").asText(null));
                    row.put("version_id", record.hasNonNull("version_id") ? record.get("version_id").asLong() : null);
                    row.put("index", item.path("index").asInt());
                    rows.add(row);
                }
            }
        }
        out.put("rows", rows);
        out.put("page", page);
        out.put("size", size);
        out.put("totalElements", total);
        out.put("totalPages", (int) ((total + size - 1) / size));
        out.put("sort", resolved.param());
        return out;
    }

    // tag 는 turn 단위라 "그 turn 의 어느 SQL 이 썼다" 까지만 거른다. 같은 turn 의 다른 SQL 줄은 여기서 거른다.
    private static boolean stageMatches(String stage, Map<String, Object> row) {
        Object rowStage = row.get("stage");
        if (STAGE_USED.equals(stage)) {
            return STAGE_USED.equals(rowStage);
        }
        if (STAGE_CANDIDATE.equals(stage)) {
            // 사용을 모르는 줄(분석·대조하지 못한 SQL)은 "후보로만" 이 아니다 — 안 썼다는 것은 아무도 확인하지 않았다.
            return !STAGE_USED.equals(rowStage) && !Boolean.FALSE.equals(row.get("used_known"));
        }
        return true;
    }

    static List<String> tags(String itemTag, String stageTag) {
        List<String> tags = new ArrayList<>();
        if (itemTag != null) {
            tags.add(itemTag);
        }
        if (stageTag != null) {
            tags.add(stageTag);
        }
        return tags;
    }

    private Map<String, JsonNode> readRecords(List<Workflow> workflows) {
        return readRecords(textStoreService, workflows);
    }

    static Map<String, JsonNode> readRecords(TextStoreService textStoreService, List<Workflow> workflows) {
        List<String> ids = workflows.stream().map(Workflow::getWorkflowId).toList();
        Map<String, String> raw = textStoreService.readBatch(TextStoreEntityType.WORKFLOW, ids,
                AnalysisEvidenceRecorder.FIELD);
        Map<String, JsonNode> out = new LinkedHashMap<>();
        raw.forEach((id, json) -> {
            try {
                out.put(id, JsonMappers.DEFAULT.readTree(json));
            } catch (JsonProcessingException e) {
                log.warn("분석 근거 기록을 읽지 못함 - workflowId={}, msg={}", id, e.toString());
            }
        });
        return out;
    }

    private static JsonNode findTable(JsonNode evidence, String key) {
        for (JsonNode m : evidence.path("tables")) {
            if (key.equals(fold(m.path("name").asText()))) {
                return m;
            }
        }
        return null;
    }

    /** 단계는 가장 멀리 간 것 하나 — 사용 › 선택 › 조회 › 후보. */
    static String modelStage(JsonNode m) {
        if (m.path(AnalysisEvidenceRecorder.FLAG_USED).asBoolean(false)) {
            return "used";
        }
        if (m.path(AnalysisEvidenceRecorder.FLAG_SELECTED).asBoolean(false)) {
            return "selected";
        }
        if (m.path(AnalysisEvidenceRecorder.FLAG_LOOKED_UP).asBoolean(false)) {
            return "looked_up";
        }
        return "offered";
    }

    /**
     * 그 turn 에 후보였나 — 목록·schema 로 받았거나 직접 찾아 읽은 것. SQL 이 후보 밖에서 쓴 Semantic Table 은 사용으로만
     * 기록에 남으므로(offered·looked_up 둘 다 없음) 후보로 세면 안 된다.
     */
    static boolean isCandidate(JsonNode m) {
        return m.path("offered").asBoolean(false)
                || m.path(AnalysisEvidenceRecorder.FLAG_LOOKED_UP).asBoolean(false);
    }

    /** 후보가 된 이유 — 분석 근거가 사실로 단 것 그대로다(§4.7). 점수는 어디에도 없다. */
    static String tableReason(JsonNode evidence, JsonNode m) {
        boolean offered = m.path("offered").asBoolean(false);
        if (m.hasNonNull("joined_from")) {
            return "joined_from";
        }
        if (m.hasNonNull("rank")) {
            return "rank";
        }
        if (!offered && m.path(AnalysisEvidenceRecorder.FLAG_LOOKED_UP).asBoolean(false)) {
            return "looked_up";
        }
        if (!offered) {
            return "outside";
        }
        return evidence.path("narrowed").asBoolean(false) ? "offered" : "all";
    }

    private static Map<String, Object> tableRow(JsonNode evidence, String key) {
        JsonNode m = findTable(evidence, key);
        if (m == null) {
            return null;
        }
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("stage", modelStage(m));
        // 분석하지 못한 SQL 의 근거에는 used 가 없다 — Expression·Join 줄과 같이 모른다고 싣는다.
        row.put("used_known", m.has(AnalysisEvidenceRecorder.FLAG_USED));
        row.put("rank", m.hasNonNull("rank") ? m.get("rank").asInt() : null);
        row.put("reason", tableReason(evidence, m));
        row.put("joined_from", m.path("joined_from").asText(null));
        return row;
    }

    private static Map<String, Object> fragmentRow(JsonNode evidence, String kind, String key) {
        JsonNode list = AnalysisEvidenceRecorder.KIND_EXPRESSION.equals(kind)
                ? evidence.path("expressions") : evidence.path("joins");
        String wanted = AnalysisEvidenceRecorder.fragmentKey(key);
        for (JsonNode f : list) {
            if (wanted.equals(AnalysisEvidenceRecorder.fragmentKey(f.path("expr").asText()))) {
                Map<String, Object> row = new LinkedHashMap<>();
                boolean known = f.has(AnalysisEvidenceRecorder.FLAG_USED);
                row.put("stage", known && f.get(AnalysisEvidenceRecorder.FLAG_USED).asBoolean() ? "used" : "offered");
                row.put("used_known", known);
                row.put("rank", f.hasNonNull("rank") ? f.get("rank").asInt() : null);
                row.put("reason", f.hasNonNull("rank") ? "rank"
                        : f.path("linked").asBoolean(false) ? "linked"
                        : f.path("not_narrowed").asBoolean(false) ? "all_expressions" : "offered");
                return row;
            }
        }
        return null;
    }

    private static void addFragments(JsonNode list, String kind, Workflow w, Map<String, FragmentAgg> into,
                                     Set<String> seenInTurn) {
        for (JsonNode f : list) {
            String expr = f.path("expr").asText();
            String id = kind + "\u0000" + expr.trim();
            FragmentAgg agg = into.computeIfAbsent(id, k -> new FragmentAgg(kind, expr, f.path("description").asText(null)));
            agg.add(w, f, seenInTurn.add(id));
        }
    }

    static String fold(String name) {
        return name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
    }

    /** 건수는 turn 단위다 — 한 turn 의 SQL 여럿이 같은 Semantic Table 을 써도 사용 1. */
    private static final class TableAgg {
        private final String name;
        private int candidates;
        private int lookedUp;
        private int selected;
        private final UsageTally usage = new UsageTally();
        private boolean candidateInTurn;

        TableAgg(String name) {
            this.name = name;
        }

        void add(Workflow w, JsonNode m, boolean firstInTurn) {
            if (firstInTurn) {
                candidateInTurn = false;
                if (m.path(AnalysisEvidenceRecorder.FLAG_LOOKED_UP).asBoolean(false)) {
                    lookedUp++;
                }
                if (m.path(AnalysisEvidenceRecorder.FLAG_SELECTED).asBoolean(false)) {
                    selected++;
                }
            }
            if (isCandidate(m) && !candidateInTurn) {
                candidateInTurn = true;
                candidates++;
            }
            if (m.path(AnalysisEvidenceRecorder.FLAG_USED).asBoolean(false)) {
                usage.use(w);
            }
        }

        Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", name);
            out.put("candidates", candidates);
            out.put("looked_up", lookedUp);
            out.put("selected", selected);
            out.put("used", usage.turns());
            out.put("users", usage.accounts());
            out.put("last_used", usage.lastUsed());
            return out;
        }
    }

    private static final class FragmentAgg {
        private final String kind;
        private final String expr;
        private final String description;
        private int candidates;
        private final UsageTally usage = new UsageTally();

        FragmentAgg(String kind, String expr, String description) {
            this.kind = kind;
            this.expr = expr;
            this.description = description;
        }

        void add(Workflow w, JsonNode f, boolean firstInTurn) {
            if (firstInTurn) {
                candidates++;
            }
            if (f.path(AnalysisEvidenceRecorder.FLAG_USED).asBoolean(false)) {
                usage.use(w);
            }
        }

        Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("kind", kind);
            out.put("expr", expr);
            out.put("description", description);
            out.put("candidates", candidates);
            out.put("used", usage.turns());
            out.put("users", usage.accounts());
            out.put("last_used", usage.lastUsed());
            return out;
        }
    }
}
