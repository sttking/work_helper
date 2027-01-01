package com.daquv.quvi.service.nl2sql;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.entity.StarterQuestion;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.AnalysisEvidenceQueryRepository;
import com.daquv.quvi.repository.AnalysisEvidenceQueryRepository.Condition;
import com.daquv.quvi.repository.AnalysisEvidenceQueryRepository.QuestionCount;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.GoldEvalCaseLookupService;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.WorkflowService;
import com.daquv.quvi.service.workflow.WorkflowSpawnRecorder;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 분석 근거 전체 모아 보기 — 한 기간에 들어온 답변을 질문 묶음·질의 유형·Semantic Table 로 센다. 읽기뿐이고, 원천은
 * {@link AnalysisEvidenceRecorder} 가 남긴 turn 기록이다. 그래서 분석 근거가 남은 답변(SQL 로 답한 turn)만 센다 —
 * SQL 없이 끝났거나 실행이 실패한 turn 은 기록이 없다.
 *
 * <p>계정별 질문 수는 따로 발화 행으로 센다({@link AnalysisEvidenceQueryRepository#countQuestions}) — 계정이 얼마나
 * 물었나는 SQL 로 답했는지와 상관없다. 질의 유형·Starter Question 조건은 답변의 것이라 질문 수에는 걸리지 않는다.
 *
 * <p>읽을 수 있는 범위는 Trace 와 같고, 한 번에 읽는 turn 은 {@link AnalysisEvidenceReadService#MAX_SCAN} 까지다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnalysisEvidenceOverviewService {

    static final int MAX_QUESTIONS = 50;
    static final int MAX_MODELS = 100;
    static final int MAX_SIMILAR = 3;
    static final int TOP_MODELS = 2;
    /** 기록에 모양이 적히기 전의 turn — 유형을 모르고 질문 문장으로 묶인다. */
    static final String TYPE_UNRECORDED = "UNRECORDED";

    private final AnalysisEvidenceQueryRepository repository;
    private final TextStoreService textStoreService;
    private final TraceReadService traceReadService;
    private final StarterQuestionService starterQuestionService;
    private final GoldEvalCaseLookupService goldEvalCaseLookupService;
    private final WorkflowSpawnRecorder workflowSpawnRecorder;

    /**
     * @param userId         행위자 id 하나(정확히 같은 것만). 비우면 전체
     * @param type           {@link QuestionShape.Type} 이름. 비우면 전체
     * @param excludeStarter 지금의 Starter Question 과 문장이 같은 질문을 뺀다 — 눌린 Starter Question 은 친 질문과
     *                       같은 기록이라 문장으로만 가를 수 있다
     */
    // 트랜잭션을 걸지 않는다 — gold case·Starter Question 조회는 자기 트랜잭션(readOnly)으로 도는데, 바깥에 하나를 걸면
    // 거기 합류해 조회 하나의 예외가 전체를 rollback-only 로 만든다. 그러면 catch 로 칸만 비워도 끝에서 커밋이
    // UnexpectedRollbackException 으로 터져 화면 전체가 오류가 된다.
    public Map<String, Object> overview(String requesterId, Set<QuviRole> roles, Long universeId, LocalDate from,
                                        LocalDate to, String userId, String channel, String type,
                                        boolean excludeStarter) {
        Map<String, Object> out = new LinkedHashMap<>();
        Optional<TraceScope> scope = traceReadService.readScope(requesterId, roles);
        List<Turn> turns = new ArrayList<>();
        List<QuestionCount> questionCounts = List.of();
        List<QuestionCount> accountCounts = List.of();
        long total = 0;
        int scanned = 0;
        if (scope.isPresent()) {
            // channel 을 고르지 않으면 사용자가 친 질문(대화·API)만 — 질문 수와 답변 집계가 같은 값으로 건다
            String questionChannel = channel == null || channel.isBlank()
                    ? AnalysisEvidenceQueryRepository.CHANNEL_QUESTIONS : channel;
            // 계정 목록은 계정을 고르기 전의 것 — 고른 계정 하나만 돌려주면 드롭다운이 다른 계정을 잃는다
            accountCounts = repository.countQuestions(scope.get(), from, to, null, questionChannel);
            String chosen = userId == null || userId.isBlank() ? null : userId.trim();
            questionCounts = chosen == null ? accountCounts
                    : accountCounts.stream().filter(c -> c.userId().equals(chosen)).toList();
            String typeTag = type == null || type.isBlank()
                    ? null : AnalysisEvidenceRecorder.typeTag(type.trim().toUpperCase(Locale.ROOT));
            Condition condition = new Condition(
                    AnalysisEvidenceReadService.tags(typeTag, null),
                    null, userId, true, questionChannel, scope.get(), from, to);
            total = repository.count(condition);
            List<Workflow> recent = repository.findRecent(condition, AnalysisEvidenceReadService.MAX_SCAN);
            scanned = recent.size();
            Map<String, JsonNode> records = AnalysisEvidenceReadService.readRecords(textStoreService, recent);
            Map<String, String> typed = typedQuestions(records.keySet());
            for (Workflow w : recent) {
                JsonNode record = records.get(w.getWorkflowId());
                if (record != null) {
                    turns.add(new Turn(w, record, typed.get(w.getWorkflowId())));
                }
            }
        }

        Map<Long, Set<String>> starters = starterTexts(turns);
        boolean starterExcluded = false;
        if (excludeStarter) {
            int before = turns.size();
            turns.removeIf(t -> t.isStarter(starters));
            starterExcluded = turns.size() < before;
        }

        List<QuestionAgg> questions = questions(turns, starters);
        Gold gold = gold(questions);
        List<Map<String, Object>> questionRows = new ArrayList<>();
        for (QuestionAgg q : questions.subList(0, Math.min(MAX_QUESTIONS, questions.size()))) {
            questionRows.add(q.toMap(gold));
        }
        List<TableAgg> models = models(turns);

        out.put("totalElements", total);
        out.put("scanned", scanned);
        out.put("truncated", total > scanned);
        out.put("answers", turns.size());
        out.put("starter_excluded", starterExcluded);
        out.put("asked", questionCounts.stream().mapToLong(QuestionCount::questions).sum());
        out.put("asked_answered", questionCounts.stream().mapToLong(QuestionCount::answered).sum());
        out.put("asked_errors", questionCounts.stream().mapToLong(QuestionCount::errors).sum());
        out.put("accounts", accounts(accountCounts));
        // 답변 수 곁의 계정 수는 그 답변(Starter Question 제외·질의 유형 뒤)에서 센다 — 계정 목록의 answered 는 질문 수라
        // 이 조건이 걸리지 않는다
        out.put("answer_accounts", turns.stream().map(t -> t.workflow.getUserId()).filter(Objects::nonNull)
                .distinct().count());
        out.put("groups", questions.size());
        out.put("top10_answers", questions.stream().limit(10).mapToInt(q -> q.answers).sum());
        out.put("questions", questionRows);
        out.put("gold_unavailable", gold.unavailable);
        out.put("types", types(turns));
        int candidates = 0;
        int selected = 0;
        for (TableAgg m : models) {
            candidates += m.candidates;
            selected += m.selected;
        }
        out.put("table_candidates", candidates);
        out.put("table_selected", selected);
        List<Map<String, Object>> tableRows = new ArrayList<>();
        models.stream().limit(MAX_MODELS).forEach(m -> tableRows.add(m.toMap()));
        out.put("tables", tableRows);
        return out;
    }

    // ── 한 turn ──

    private static final class Turn {
        final Workflow workflow;
        final JsonNode record;
        final Long universeId;
        final String question;
        final String type;
        final String key;
        /** 이 turn 의 어느 SQL 이 쓴 Semantic Table — turn 단위로 한 번. */
        final Set<String> usedTables = new LinkedHashSet<>();
        /** 접은 Semantic Table 이름 → 그 turn 에서 간 단계(조회·선택·사용·후보). 건수는 turn 단위라 SQL 여럿이어도 한 벌. */
        final Map<String, StageFlags> tableFlags = new LinkedHashMap<>();
        final Map<String, String> tableDisplay = new HashMap<>();

        /** @param typed 하위 실행이면 부모 turn 에서 사용자가 친 문장. 아니면 null */
        Turn(Workflow workflow, JsonNode record, String typed) {
            this.workflow = workflow;
            this.record = record;
            this.universeId = record.hasNonNull("universe_id") ? record.get("universe_id").asLong() : null;
            this.question = typed != null ? typed : record.path("question").asText("").trim();
            JsonNode shape = record.path("shape");
            this.type = shape.isObject() ? shape.path("type").asText(QuestionShape.Type.UNKNOWN.name())
                    : TYPE_UNRECORDED;
            this.key = shape.hasNonNull("key") ? shape.get("key").asText() : QuestionShape.textKey(question);
            // 기록은 한 번만 훑는다 — 묶음·유형·Semantic Table 집계가 모두 이 값을 쓴다
            for (JsonNode item : record.path("items")) {
                for (JsonNode m : item.path("evidence").path("tables")) {
                    String name = m.path("name").asText();
                    String folded = AnalysisEvidenceReadService.fold(name);
                    tableDisplay.putIfAbsent(folded, name);
                    StageFlags flags = StageFlags.of(m);
                    tableFlags.merge(folded, flags, StageFlags::or);
                    if (flags.used()) {
                        usedTables.add(name);
                    }
                }
            }
        }

        boolean isStarter(Map<Long, Set<String>> starters) {
            return universeId != null && starters.getOrDefault(universeId, Set.of()).contains(question);
        }
    }

    /** 한 turn 에서 한 Semantic Table 이 간 단계. */
    private record StageFlags(boolean lookedUp, boolean selected, boolean used, boolean candidate) {

        static StageFlags of(JsonNode m) {
            return new StageFlags(
                    m.path(AnalysisEvidenceRecorder.FLAG_LOOKED_UP).asBoolean(false),
                    m.path(AnalysisEvidenceRecorder.FLAG_SELECTED).asBoolean(false),
                    m.path(AnalysisEvidenceRecorder.FLAG_USED).asBoolean(false),
                    AnalysisEvidenceReadService.isCandidate(m));
        }

        StageFlags or(StageFlags o) {
            return new StageFlags(lookedUp || o.lookedUp, selected || o.selected, used || o.used,
                    candidate || o.candidate);
        }
    }

    /**
     * 하위 실행의 기록 → 부모 turn 에서 사용자가 친 문장. 하위 실행의 질문은 Orchestrator 가 고쳐 쓴 문장이라 그대로 두면
     * Starter Question·gold case 와 문장으로 맞지 않고 묶음이 사용자가 치지 않은 문장으로 보인다.
     */
    private Map<String, String> typedQuestions(Set<String> workflowIds) {
        Map<String, String> parents = workflowSpawnRecorder.parentsOf(workflowIds);
        if (parents.isEmpty()) {
            return Map.of();
        }
        Map<String, String> texts = textStoreService.readBatch(TextStoreEntityType.WORKFLOW,
                parents.values().stream().distinct().toList(),
                WorkflowService.INPUT_QUESTION_FIELD);
        Map<String, String> out = new HashMap<>();
        parents.forEach((child, parentId) -> {
            String text = texts.get(parentId);
            if (text != null && !text.isBlank()) {
                out.put(child, text.trim());
            }
        });
        return out;
    }

    // ── 많이 나온 질문 ──

    private static List<QuestionAgg> questions(List<Turn> turns, Map<Long, Set<String>> starters) {
        Map<String, QuestionAgg> byKey = new LinkedHashMap<>();
        for (Turn t : turns) {
            byKey.computeIfAbsent(t.key, QuestionAgg::new).add(t, t.isStarter(starters));
        }
        List<QuestionAgg> list = new ArrayList<>(byKey.values());
        list.sort(Comparator.comparingInt((QuestionAgg q) -> q.answers).reversed());
        return list;
    }

    private static final class QuestionAgg {
        final String key;
        int answers;
        final Map<String, Integer> texts = new LinkedHashMap<>();
        final Map<String, Integer> types = new HashMap<>();
        final Map<String, Integer> models = new LinkedHashMap<>();
        final Set<String> accounts = new HashSet<>();
        final Map<Long, Set<String>> textsByUniverse = new HashMap<>();
        boolean starter;
        String latestWorkflowId;
        LocalDateTime latestAt;

        QuestionAgg(String key) {
            this.key = key;
        }

        void add(Turn t, boolean isStarter) {
            answers++;
            if (!t.question.isEmpty()) {
                texts.merge(t.question, 1, Integer::sum);
                if (t.universeId != null) {
                    textsByUniverse.computeIfAbsent(t.universeId, k -> new LinkedHashSet<>()).add(t.question);
                }
            }
            types.merge(t.type, 1, Integer::sum);
            t.usedTables.forEach(m -> models.merge(m, 1, Integer::sum));
            if (t.workflow.getUserId() != null) {
                accounts.add(t.workflow.getUserId());
            }
            starter |= isStarter;
            LocalDateTime at = t.workflow.getWorkflowStart();
            if (latestAt == null || (at != null && at.isAfter(latestAt))) {
                latestAt = at;
                latestWorkflowId = t.workflow.getWorkflowId();
            }
        }

        Map<String, Object> toMap(Gold gold) {
            List<String> ordered = byCount(texts, texts.size());
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("key", key);
            out.put("question", ordered.isEmpty() ? "" : ordered.get(0));
            out.put("similar", ordered.subList(Math.min(1, ordered.size()), Math.min(1 + MAX_SIMILAR, ordered.size())));
            out.put("variants", ordered.size());
            out.put("answers", answers);
            out.put("accounts", accounts.size());
            out.put("type", byCount(types, 1).stream().findFirst().orElse(QuestionShape.Type.UNKNOWN.name()));
            out.put("tables", byCount(models, TOP_MODELS));
            out.put("starter", starter);
            out.put("gold", gold.unavailable ? null : gold.matches(textsByUniverse));
            out.put("latest_workflow_id", latestWorkflowId);
            return out;
        }
    }

    // ── 질의 유형 ──

    private static List<Map<String, Object>> types(List<Turn> turns) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> tablesByType = new HashMap<>();
        for (Turn t : turns) {
            counts.merge(t.type, 1, Integer::sum);
            Map<String, Integer> models = tablesByType.computeIfAbsent(t.type, k -> new LinkedHashMap<>());
            t.usedTables.forEach(m -> models.merge(m, 1, Integer::sum));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        // 순서는 유형의 정의 순서 — 건수 순으로 섞으면 기간을 바꿀 때마다 줄이 자리를 바꾼다.
        List<String> order = new ArrayList<>();
        for (QuestionShape.Type type : QuestionShape.Type.values()) {
            order.add(type.name());
        }
        order.add(TYPE_UNRECORDED);
        for (String type : order) {
            Integer n = counts.get(type);
            if (n == null) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("type", type);
            row.put("answers", n);
            row.put("tables", byCount(tablesByType.getOrDefault(type, Map.of()), TOP_MODELS));
            rows.add(row);
        }
        return rows;
    }

    // ── Table selection 비율 ──

    private static List<TableAgg> models(List<Turn> turns) {
        Map<String, TableAgg> byName = new LinkedHashMap<>();
        for (Turn t : turns) {
            // 건수는 turn 단위 — 한 turn 의 SQL 여럿이 같은 Semantic Table 을 받아도 1. 단계는 그 turn 에서 가장 멀리 간 것.
            t.tableFlags.forEach((folded, flags) -> byName
                    .computeIfAbsent(folded, k -> new TableAgg(t.tableDisplay.get(folded)))
                    .add(t.workflow, flags));
        }
        List<TableAgg> list = new ArrayList<>(byName.values());
        list.sort(Comparator.comparingInt((TableAgg m) -> m.candidates).reversed());
        return list;
    }

    private static final class TableAgg {
        final String name;
        int candidates;
        int lookedUp;
        int selected;
        final UsageTally usage = new UsageTally();

        TableAgg(String name) {
            this.name = name;
        }

        void add(Workflow w, StageFlags flags) {
            if (flags.candidate()) {
                candidates++;
            }
            if (flags.lookedUp()) {
                lookedUp++;
            }
            if (flags.selected()) {
                selected++;
            }
            if (flags.used()) {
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
            out.put("accounts", usage.accounts());
            out.put("last_used", usage.lastUsed());
            return out;
        }
    }

    // ── 계정 ──

    /** SQL 로 답하지 못한 질문만 한 계정도 목록에 있어야 한다 — 그래서 답변이 아니라 질문으로 센다. */
    private static List<Map<String, Object>> accounts(List<QuestionCount> counts) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (QuestionCount c : counts) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("user_id", c.userId());
            row.put("asked", c.questions());
            row.put("answered", c.answered());
            row.put("errors", c.errors());
            rows.add(row);
        }
        return rows;
    }

    // ── Starter Question · gold case — 둘 다 Universe 의 것이고 문장이 같은지로만 맞춘다 ──

    private Map<Long, Set<String>> starterTexts(List<Turn> turns) {
        Map<Long, Set<String>> out = new HashMap<>();
        for (Turn t : turns) {
            if (t.universeId == null || out.containsKey(t.universeId)) {
                continue;
            }
            Set<String> texts = new HashSet<>();
            try {
                for (StarterQuestion q : starterQuestionService.listAll(t.universeId)) {
                    if (q.getQuestion() != null) {
                        texts.add(q.getQuestion().trim());
                    }
                }
            } catch (Exception e) {
                log.warn("[AnalysisEvidence] Starter Question 을 읽지 못함 — 표시 없이 센다: universeId={}, msg={}",
                        t.universeId, e.toString());
            }
            out.put(t.universeId, texts);
        }
        return out;
    }

    private Gold gold(List<QuestionAgg> questions) {
        Map<Long, Set<String>> wanted = new HashMap<>();
        for (QuestionAgg q : questions.subList(0, Math.min(MAX_QUESTIONS, questions.size()))) {
            q.textsByUniverse.forEach((u, texts) -> wanted.computeIfAbsent(u, k -> new LinkedHashSet<>()).addAll(texts));
        }
        Map<Long, Set<String>> found = new HashMap<>();
        try {
            for (Map.Entry<Long, Set<String>> e : wanted.entrySet()) {
                found.put(e.getKey(), goldEvalCaseLookupService.byQuestion(e.getKey(), e.getValue()).keySet());
            }
        } catch (Exception e) {
            // gold 는 곁다리다 — 못 읽으면 칸을 비우고 그 사실을 알린다. 빈 칸을 "없음" 으로 그리면 거짓이 된다.
            log.warn("[AnalysisEvidence] gold case 를 읽지 못함 — 칸을 비운다: msg={}", e.toString());
            return new Gold(Map.of(), true);
        }
        return new Gold(found, false);
    }

    private record Gold(Map<Long, Set<String>> found, boolean unavailable) {
        boolean matches(Map<Long, Set<String>> textsByUniverse) {
            for (Map.Entry<Long, Set<String>> e : textsByUniverse.entrySet()) {
                Set<String> hits = found.getOrDefault(e.getKey(), Set.of());
                for (String text : e.getValue()) {
                    if (hits.contains(text)) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    private static List<String> byCount(Map<String, Integer> counts, int limit) {
        return counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .limit(limit)
                .map(Map.Entry::getKey)
                .toList();
    }
}
