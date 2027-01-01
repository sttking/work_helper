package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.entity.EvalSplit;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalCaseToolLimit;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.federation.federationsql.FederationSqlRunner;
import com.daquv.quvi.service.sl.expr.ExpressionCallGraph;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.util.InListChunks;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Semantic Layer export/import 의 {@code evalCases} block — 한 version 의 Eval Case 전체 선언이다.
 *
 * <p>gold 의 실행 좌표(binding id)는 배포마다 다르므로 파일에는 export 의 소스 손잡이({@code sourceRef})로 싣고,
 * 읽을 때 들여오는 Universe 의 binding 으로 되돌린다. 손잡이가 없는 좌표는 비운다 — 엉뚱한 소스로 채점하느니
 * 좌표 없이(=SL resolve 가 정하는 소스로) 도는 편이 낫다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalCasePortabilityService {

    public static final String PAYLOAD_KEY = "evalCases";
    /** Agent Test 시절의 block 이름 — 그때 반출한 파일이 쓴다. 읽기만 한다. */
    public static final String FORMER_PAYLOAD_KEY = "testCases";

    static final String KEY_CASE_KEY = "caseKey";
    static final String KEY_GOLD_SOURCE_REF = "goldSourceRef";
    static final String KEY_TOOL_LIMITS = EvalCaseVersionService.FIELD_TOOL_LIMITS;
    static final String KEY_EVAL_SPLIT = "evalSplit";
    // 후속 턴 객체 안의 좌표 칸 — FollowUpTurn 의 필드 이름이다.
    private static final String TURN_SOURCE_ID = "goldSourceId";

    /**
     * text_store 칸 중 파일에 그대로 싣는 것 — 원 발화는 승급 근거와 같이 파일로 오가지 않는다(요청 본문에서 받지 않는 값이라
     * import 가 그 문을 열면 안 된다).
     */
    private static final List<String> PLAIN_TEXT_FIELDS = EvalCaseVersionService.TEXT_FIELDS.stream()
            .filter(f -> !EvalCrudService.FIELD_SOURCE_UTTERANCE.equals(f))
            .toList();

    // 값이 JSON 인 text 칸 — 파일에 JSON 문자열로도, JSON 값 그대로도 온다.
    private static final Set<String> JSON_TEXT_FIELDS = Set.of(EvalCrudService.FIELD_ALT_GOLD_SQLS,
            EvalCrudService.FIELD_FOLLOW_UP_TURNS, EvalCrudService.FIELD_TURN0_TRAJECTORY);

    private final EvalCaseRepository evalCaseRepository;
    private final EvalCaseToolLimitRepository toolLimitRepository;
    private final TextStoreService textStoreService;
    private final EvalCaseVersionService evalCaseVersionService;
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    private final ObjectProvider<FederationSqlRunner> federationSqlRunner;
    private final ObjectMapper objectMapper;

    /** 읽은 Eval Case 와 그것이 쓰는 binding — binding 은 export 가 소스 손잡이를 매기는 데 쓴다. */
    public record Snapshot(List<Case> cases, Set<Long> bindings) {}

    record Case(EvalCase row, Map<String, String> texts, Map<String, Integer> toolLimits) {}

    @Transactional(readOnly = true)
    public Snapshot read(Long versionId) {
        List<EvalCase> rows = new ArrayList<>(evalCaseRepository.findByVersionIdOrderByIdAsc(versionId));
        rows.sort(Comparator.comparing(EvalCase::getDisplayNo));
        Map<String, Map<String, String>> texts =
                evalCaseVersionService.readTexts(rows.stream().map(r -> String.valueOf(r.getId())).toList());
        Map<Integer, Map<String, Integer>> limits = readLimits(rows);
        List<Case> cases = new ArrayList<>(rows.size());
        Set<Long> bindings = new LinkedHashSet<>();
        for (EvalCase row : rows) {
            Map<String, String> text = texts.getOrDefault(String.valueOf(row.getId()), Map.of());
            cases.add(new Case(row, text, limits.getOrDefault(row.getId(), Map.of())));
            if (row.getTurn0GoldSourceId() != null) bindings.add(row.getTurn0GoldSourceId());
            for (Map<String, Object> turn : parseTurns(text.get(EvalCrudService.FIELD_FOLLOW_UP_TURNS))) {
                Long id = toLong(turn.get(TURN_SOURCE_ID));
                if (id != null) bindings.add(id);
            }
        }
        return new Snapshot(cases, bindings);
    }

    /** @param refByBinding export 가 매긴 binding → 소스 손잡이. 없는 binding 의 좌표는 비운다. */
    public List<Map<String, Object>> toPayload(Snapshot snapshot, Map<Long, String> refByBinding) {
        List<Map<String, Object>> out = new ArrayList<>(snapshot.cases().size());
        for (Case c : snapshot.cases()) {
            EvalCase row = c.row();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put(KEY_CASE_KEY, row.getCaseKey());
            for (String field : PLAIN_TEXT_FIELDS) {
                String value = emptyToNull(c.texts().get(field));
                if (EvalCrudService.FIELD_FOLLOW_UP_TURNS.equals(field)) {
                    value = translateTurns(value, id -> refByBinding.get(id), TURN_SOURCE_ID, KEY_GOLD_SOURCE_REF, null);
                }
                m.put(field, JSON_TEXT_FIELDS.contains(field) ? jsonValue(field, value) : value);
            }
            Long turn0 = row.getTurn0GoldSourceId();
            m.put(KEY_GOLD_SOURCE_REF, turn0 == null ? null : refByBinding.get(turn0));
            m.putAll(EvalCaseVersionService.scalarValues(row));
            m.remove(EvalCrudService.FIELD_TURN0_GOLD_SOURCE_ID);
            // enum 이름이 아니라 도구·화면·시트와 같은 철자로 — 가져오기는 둘 다 읽는다.
            m.put(KEY_EVAL_SPLIT, row.getEvalSplit() == null ? null : row.getEvalSplit().wire());
            List<Map<String, Object>> limits = new ArrayList<>();
            c.toolLimits().forEach((tool, max) -> {
                Map<String, Object> lm = new LinkedHashMap<>();
                lm.put("toolName", tool);
                lm.put("maxCount", max);
                limits.add(lm);
            });
            m.put(KEY_TOOL_LIMITS, limits);
            out.add(m);
        }
        return out;
    }

    /**
     * 가져오기 결과 — 화면 요약과 경고에 그대로 실린다. {@code keptAbsent} 는 파일에 짝이 없지만 {@code deleteMissing}
     * 이 꺼져 남은 Eval Case 의 번호와 질문이다.
     */
    public record ImportResult(int added, int updated, int deleted, List<String> warnings, List<String> keptAbsent) {}

    /**
     * {@code entries} 를 이 version 의 Eval Case 전체 선언으로 덮어쓴다. 짝은 {@code caseKey} 가 먼저, 없으면 질문
     * 문장이다. 짝이 없는 파일 항목은 새 Eval Case 가 되고, 파일에 짝이 없는 기존 Eval Case 는 {@code deleteMissing}
     * 일 때 지운다.
     *
     * <p>계약: 호출자가 이 version 이 쓰기 가능한지(Branch 이고 PR 이 열리지 않았는지)를 이미 확인했다.
     *
     * @param bindingByRef 파일의 소스 손잡이 → 들여오는 Universe 의 binding. 짝이 없는 손잡이의 좌표는 비운다.
     */
    @Transactional
    public ImportResult importCases(Long universeId, Long versionId, List<Map<String, Object>> entries,
                                    Map<String, Long> bindingByRef, boolean deleteMissing) {
        List<String> warnings = new ArrayList<>();
        evalCaseVersionService.lockForDisplayNo(universeId);

        List<EvalCase> existing = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        Map<String, Map<String, String>> existingTexts =
                evalCaseVersionService.readTexts(existing.stream().map(r -> String.valueOf(r.getId())).toList());
        Map<Integer, Map<String, Integer>> existingLimits = readLimits(existing);
        Map<String, EvalCase> byCaseKey = new HashMap<>();
        Map<String, List<EvalCase>> byQuestion = new HashMap<>();
        for (EvalCase row : existing) {
            if (row.getCaseKey() != null) byCaseKey.put(row.getCaseKey(), row);
            String q = EvalCrudService.canonicalQuestion(existingTexts
                    .getOrDefault(String.valueOf(row.getId()), Map.of()).get(EvalCrudService.FIELD_INPUT_QUESTION));
            if (q != null && !q.isEmpty()) byQuestion.computeIfAbsent(q, k -> new ArrayList<>()).add(row);
        }

        Set<Integer> kept = new HashSet<>();
        // kept 와 따로 둔다 — kept 에 넣으면 같은 caseKey 를 든 뒤의 읽히는 항목이 "앞의 항목과 같은 Eval Case" 로 건너뛰어진다.
        Set<Integer> unreadable = new HashSet<>();
        Set<String> seenQuestions = new HashSet<>();
        List<Incoming> toAdd = new ArrayList<>();
        int updated = 0;
        // caseKey 짝을 파일 전체에서 먼저 정한다 — 같은 질문 검사가 앞서면 merge 로 같은 질문이 둘 선 Branch 에서 하나를
        // 건너뛰어 지우고, 질문으로 짝짓는 앞 항목이 뒤 항목의 caseKey 짝을 가져간다.
        Map<Integer, Incoming> byQuestionOnly = new LinkedHashMap<>();
        GoldCallExpander expander = new GoldCallExpander(versionId, evalCaseSqlAnalyzer, federationSqlRunner);
        int position = 0;
        for (Map<String, Object> entry : entries) {
            position++;
            Incoming in = parse(entry, bindingByRef, warnings, position, expander);
            if (in == null) {
                // 읽지 못해 건너뛴 항목이 caseKey 로 짝 Eval Case 를 가리키면 그것은 지우지 않는다 — 건너뛴다고 알리고 지우면 알림이 거짓이다.
                EvalCase named = entry == null ? null : byCaseKey.get(stringOf(entry.get(KEY_CASE_KEY)));
                if (named != null) unreadable.add(named.getId());
                continue;
            }
            EvalCase match = in.caseKey() == null ? null : byCaseKey.get(in.caseKey());
            if (match == null) {
                byQuestionOnly.put(position, in);
                continue;
            }
            seenQuestions.add(in.question());
            if (!kept.add(match.getId())) {
                warnings.add("Eval Case " + position + "번째 항목: 앞의 항목과 같은 Eval Case 를 가리켜 건너뛰었다 — "
                        + abbreviate(in.question()));
                continue;
            }
            if (in.refusal() != null) {
                warnings.add(refusalWarning(position, in));
                continue;
            }
            Map<String, String> matchTexts = existingTexts.getOrDefault(String.valueOf(match.getId()), Map.of());
            if (addsAlternativeWithoutReason(in, matchTexts)) {
                warnings.add(reasonlessAlternativeWarning(position, in));
                continue;
            }
            if (overwrite(match, matchTexts, existingLimits.getOrDefault(match.getId(), Map.of()), in)) {
                updated++;
            }
        }
        for (Map.Entry<Integer, Incoming> e : byQuestionOnly.entrySet()) {
            position = e.getKey();
            Incoming in = e.getValue();
            if (!seenQuestions.add(in.question())) {
                warnings.add("Eval Case " + position + "번째 항목: 같은 질문이 파일에 이미 있어 건너뛰었다 — " + abbreviate(in.question()));
                continue;
            }
            List<EvalCase> same = byQuestion.get(in.question());
            if (same != null && same.size() > 1) {
                // 같은 질문이 이미 둘 이상이면 어느 것이 정답인지 시스템이 모른다 — 고르지도 지우지도 않는다.
                same.forEach(r -> kept.add(r.getId()));
                warnings.add("Eval Case '" + abbreviate(in.question()) + "': 이 Branch 에 같은 질문이 "
                        + same.size() + "건 있어 고르지 않고 건너뛰었다");
                continue;
            }
            EvalCase match = same == null ? null : same.get(0);
            if (match != null && kept.contains(match.getId())) {
                warnings.add("Eval Case " + position + "번째 항목: 앞의 항목과 같은 Eval Case 를 가리켜 건너뛰었다 — "
                        + abbreviate(in.question()));
                continue;
            }
            if (in.refusal() != null) {
                // 짝이 있는 Eval Case 는 지금 값 그대로 남긴다 — 건너뛴 항목 때문에 지워지면 안 된다.
                if (match != null) kept.add(match.getId());
                warnings.add(refusalWarning(position, in));
                continue;
            }
            if (addsAlternativeWithoutReason(in, match == null ? Map.of()
                    : existingTexts.getOrDefault(String.valueOf(match.getId()), Map.of()))) {
                if (match != null) kept.add(match.getId());
                warnings.add(reasonlessAlternativeWarning(position, in));
                continue;
            }
            if (match == null) {
                toAdd.add(in);
                continue;
            }
            kept.add(match.getId());
            if (overwrite(match, existingTexts.getOrDefault(String.valueOf(match.getId()), Map.of()),
                    existingLimits.getOrDefault(match.getId(), Map.of()), in)) {
                updated++;
            }
        }

        int deleted = 0;
        List<String> keptAbsent = new ArrayList<>();
        if (!deleteMissing) {
            for (EvalCase row : existing) {
                if (kept.contains(row.getId()) || unreadable.contains(row.getId())) continue;
                String q = existingTexts.getOrDefault(String.valueOf(row.getId()), Map.of())
                        .get(EvalCrudService.FIELD_INPUT_QUESTION);
                keptAbsent.add("#" + row.getDisplayNo() + (q == null || q.isBlank() ? "" : " " + abbreviate(q)));
            }
        } else {
            List<Integer> gone = existing.stream().map(EvalCase::getId).filter(id -> !kept.contains(id) && !unreadable.contains(id)).toList();
            if (!gone.isEmpty()) {
                evalCaseVersionService.purgeRows(gone);
                evalCaseVersionService.deleteRows(gone);
                deleted = gone.size();
            }
        }
        if (deleted > 0) evalCaseVersionService.renumberDense(universeId, versionId);

        if (!toAdd.isEmpty()) insert(universeId, versionId, toAdd);

        if (toAdd.size() + updated + deleted > 0) evalCaseVersionService.invalidateCachesAfterCommit(versionId);
        return new ImportResult(toAdd.size(), updated, deleted, warnings, keptAbsent);
    }

    // ===== 파일 항목 =====

    /** @param refusal Gold SQL 의 호출을 펴지 못한 까닭 — 있으면 이 항목은 들이지 않는다. */
    private record Incoming(String caseKey, String question, Map<String, String> texts, EvalCase scalars,
                            Map<String, Integer> toolLimits, String refusal) {}

    private static String refusalWarning(int position, Incoming in) {
        return "Eval Case " + position + "번째 항목: " + in.refusal() + " — 들이지 않았다: "
                + abbreviate(in.question());
    }

    // 화면·JSON·시트와 같은 잣대 — 짝 Eval Case 에 이미 저장된 대체 Gold 는 이유가 없어도 새것이 아니다. 새 Eval Case 의 것은 모두 새것이다.
    private static boolean addsAlternativeWithoutReason(Incoming in, Map<String, String> currentTexts) {
        return EvalCrudService.addsAlternativeWithoutReason(
                EvalCrudService.parseAltGoldSqls(null, in.texts().get(EvalCrudService.FIELD_ALT_GOLD_SQLS)),
                EvalCrudService.parseAltGoldSqls(null, currentTexts.get(EvalCrudService.FIELD_ALT_GOLD_SQLS)));
    }

    private static String reasonlessAlternativeWarning(int position, Incoming in) {
        return "Eval Case " + position + "번째 항목: 이유 없는 대체 Gold 를 새로 등록하려 해 들이지 않았다 — 대체 Gold 마다"
                + " 이유(그 SQL 이 나타내는 정의 선택)를 적을 것: " + abbreviate(in.question());
    }

    private Incoming parse(Map<String, Object> entry, Map<String, Long> bindingByRef, List<String> warnings, int position,
                           GoldCallExpander expander) {
        if (entry == null) return null;
        String question = EvalCrudService.canonicalQuestion(stringOf(entry.get(EvalCrudService.FIELD_INPUT_QUESTION)));
        if (question == null || question.isEmpty()) {
            warnings.add("Eval Case " + position + "번째 항목: 질문이 없어 건너뛰었다");
            return null;
        }
        Map<String, String> texts = new LinkedHashMap<>();
        for (String field : PLAIN_TEXT_FIELDS) {
            String value;
            if (JSON_TEXT_FIELDS.contains(field)) {
                Object raw = entry.get(field);
                value = jsonText(field, raw);
                if (value == null && raw != null && !"".equals(raw)) {
                    // 칸을 빼면 짝이 있는 Eval Case 는 지금 값을 지킨다 — 읽히지 않는 값은 화면·채점에서 소리 없이 사라진다.
                    warnings.add("Eval Case " + position + "번째 항목: " + field + " 값을 읽지 못해 들이지 않았다 — "
                            + abbreviate(question));
                    continue;
                }
            } else {
                value = emptyToNull(stringOf(entry.get(field)));
            }
            if (EvalCrudService.FIELD_FOLLOW_UP_TURNS.equals(field)) {
                // 파일이 든 binding id 는 그 배포에서만 뜻이 있다 — 읽지 않고, 손잡이(ref)를 풀어 얻은 id 만 싣는다(turn 0 의 gold 소스와 같다).
                List<Map<String, Object>> turns = parseTurns(value);
                for (int i = 0; i < turns.size(); i++) {
                    String turnRef = stringOf(turns.get(i).get(KEY_GOLD_SOURCE_REF));
                    if (turnRef != null && bindingByRef.get(turnRef) == null) {
                        // 비운 turn 은 채점 때 turn 0 의 소스로 돈다 — 만든 소스와 다른 데서 돌 수 있어 turn 0 처럼 알린다.
                        warnings.add("Eval Case '" + abbreviate(question) + "': turn " + (i + 1) + " 의 소스 '" + turnRef
                                + "' 가 이 Universe 에 없어 그 turn 의 gold 실행 소스를 비웠다");
                    }
                }
                value = translateTurns(value, ref -> bindingByRef.get(String.valueOf(ref)), KEY_GOLD_SOURCE_REF, TURN_SOURCE_ID,
                        TURN_SOURCE_ID);
            }
            texts.put(field, value);
        }
        texts.put(EvalCrudService.FIELD_INPUT_QUESTION, question);
        String ref = stringOf(entry.get(KEY_GOLD_SOURCE_REF));
        Long binding = ref == null ? null : bindingByRef.get(ref);
        if (ref != null && binding == null) {
            warnings.add("Eval Case '" + abbreviate(question) + "': 소스 '" + ref + "' 가 이 Universe 에 없어 gold 실행 소스를 비웠다");
        }

        EvalCase scalars = EvalCase.builder()
                .ignoreRowOrder(toBoolean(entry.get("ignoreRowOrder")))
                .ignoreColumnOrder(toBoolean(entry.get("ignoreColumnOrder")))
                .allowExtraColumn(toBoolean(entry.get("allowExtraColumn")))
                .allowWiderRange(toBoolean(entry.get("allowWiderRange")))
                .codeLabelEquivalent(toBoolean(entry.get("codeLabelEquivalent")))
                .tolerance(toDouble(entry.get("tolerance")))
                .conditionCols(stringOf(entry.get("conditionCols")))
                .maxNl2sqlTimeMs(toLong(entry.get("maxNl2sqlTimeMs")))
                .maxSqlExecTimeMs(toLong(entry.get("maxSqlExecTimeMs")))
                .maxTotalToolCalls(toInteger(entry.get("maxTotalToolCalls")))
                // 네 단계가 아닌 이름은 비운다 — 다른 배포·옛 파일의 값이 단계 판정에 끼지 않게.
                .passLevel(EvalCrudService.passLevelOf(stringOf(entry.get("passLevel"))))
                .evalProfile(EvalProfileService.caseProfileOrNull(stringOf(profileOf(entry))))
                .evalSplit(EvalSplit.parse(stringOf(entry.get(KEY_EVAL_SPLIT))))
                // 옛 파일은 text 칸이던 때의 "false" 를 싣는다.
                .starterDraw(EvalCrudService.starterDrawColumn(toBoolean(entry.get("starterDraw"))))
                .turn0OutcomeType(turn0DeclarationText(stringOf(entry.get(EvalCrudService.FIELD_TURN0_OUTCOME_TYPE))))
                .turn0GoldSourceId(binding)
                .build();
        String rawProfile = emptyToNull(stringOf(profileOf(entry)));
        if (rawProfile != null && !rawProfile.isBlank() && scalars.getEvalProfile() == null) {
            warnings.add("Eval Case " + position + "번째 항목: Eval Profile '" + abbreviate(rawProfile)
                    + "' 은 Eval Profile 이름이 될 수 없어 비웠다 — " + abbreviate(question));
        }
        String rawSplit = emptyToNull(stringOf(entry.get(KEY_EVAL_SPLIT)));
        if (rawSplit != null && !rawSplit.isBlank() && scalars.getEvalSplit() == null) {
            warnings.add("Eval Case " + position + "번째 항목: evalSplit '" + abbreviate(rawSplit)
                    + "' 은 train·heldOut 이 아니어서 자동으로 두었다 — " + abbreviate(question));
        }

        Map<String, Integer> limits = new LinkedHashMap<>();
        if (entry.get(KEY_TOOL_LIMITS) instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> lm)) continue;
                String tool = stringOf(lm.get("toolName"));
                Integer max = toInteger(lm.get("maxCount"));
                if (tool != null && !tool.isBlank() && max != null) limits.put(tool, max);
            }
        }
        String refusal = null;
        try {
            expandCalls(texts, expander);
        } catch (BusinessException e) {
            refusal = e.getMessage();
        }
        return new Incoming(stringOf(entry.get(KEY_CASE_KEY)), question, texts, scalars, limits, refusal);
    }

    // ===== Gold SQL 의 호출 펴기 =====

    /**
     * 파일의 Gold SQL(turn 0·후속 턴·대체 Gold)을 손으로 쓴 저장과 같이 들일 때의 정의로 편다 — 파일을 손본 쪽이 넣은
     * {@code EXPRESSION('…')} 이 그대로 남으면 채점 때마다 그때의 정의로 펴져 정답이 정의를 따라 움직인다.
     *
     * @throws BusinessException 펴지 못했을 때 — {@code texts} 는 일부만 편 채일 수 있다
     */
    private void expandCalls(Map<String, String> texts, GoldCallExpander expander) {
        String gold = texts.get(EvalCrudService.FIELD_GOLD_SQL);
        if (gold != null) texts.put(EvalCrudService.FIELD_GOLD_SQL, expander.expand(gold));
        expandJsonField(texts, EvalCrudService.FIELD_FOLLOW_UP_TURNS, "goldSql", expander);
        expandJsonField(texts, EvalCrudService.FIELD_ALT_GOLD_SQLS, "sql", expander);
    }

    private void expandJsonField(Map<String, String> texts, String field, String sqlKey, GoldCallExpander expander) {
        String json = texts.get(field);
        // 호출이 없으면 원문을 둔다 — 다시 직렬화하면 공백·순서가 달라져 가져오기마다 '고침' 으로 잡힌다.
        if (json == null || !ExpressionCallGraph.mayCall(json)) return;
        JsonNode node;
        try {
            node = objectMapper.readTree(json);
        } catch (JsonProcessingException e) {
            return;
        }
        if (!(node instanceof ArrayNode array)) return;
        for (int i = 0; i < array.size(); i++) {
            JsonNode el = array.get(i);
            // 옛 대체 Gold 모양은 문자열 원소다.
            JsonNode sql = el.isTextual() ? el : el.path(sqlKey);
            if (!sql.isTextual() || sql.asText().isBlank()) continue;
            String expanded = expander.expand(sql.asText());
            if (el.isTextual()) {
                array.set(i, expanded);
            } else if (el instanceof ObjectNode obj) {
                obj.put(sqlKey, expanded);
            }
        }
        try {
            texts.put(field, objectMapper.writeValueAsString(array));
        } catch (JsonProcessingException e) {
            // 읽은 원문을 그대로 둔다.
        }
    }

    /** @return 무엇이든 바뀌었는가 */
    private boolean overwrite(EvalCase row, Map<String, String> currentTexts, Map<String, Integer> currentLimits,
                              Incoming in) {
        boolean changed = false;
        EvalCase s = in.scalars();
        if (EvalCaseVersionService.scalarsDiffer(row, s)) {
            EvalCaseVersionService.copyScalars(s, row);
            evalCaseRepository.save(row);
            changed = true;
        }

        Map<String, String> textChanges = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : in.texts().entrySet()) {
            String current = emptyToNull(currentTexts.get(e.getKey()));
            if (!Objects.equals(current, e.getValue()) && !sameJson(e.getKey(), current, e.getValue())) {
                textChanges.put(e.getKey(), e.getValue());
            }
        }
        if (!textChanges.isEmpty()) {
            // null 값은 지우기만 하고 다시 쓰지 않는다 — writeBatchFields 가 빈 값의 조각을 만들지 않는다.
            textStoreService.writeBatchFields(TextStoreEntityType.EVAL_CASE, String.valueOf(row.getId()), textChanges);
            changed = true;
        }

        if (!currentLimits.equals(in.toolLimits())) {
            toolLimitRepository.deleteByEvalCaseId(row.getId());
            toolLimitRepository.flush();
            if (!in.toolLimits().isEmpty()) toolLimitRepository.saveAll(limitRows(row.getId(), in.toolLimits()));
            changed = true;
        }
        return changed;
    }

    private void insert(Long universeId, Long versionId, List<Incoming> toAdd) {
        int next = evalCaseVersionService.nextDisplayNo(versionId);
        List<EvalCase> rows = new ArrayList<>(toAdd.size());
        for (Incoming in : toAdd) {
            EvalCase s = in.scalars();
            EvalCase row = EvalCase.builder()
                    .universeId(universeId)
                    .versionId(versionId)
                    // 파일의 caseKey 를 잇지 않는다 — 다른 Universe 에서 온 key 가 같은 key 로 묶이는 자리(run 사이 결과 비교·케이스 이력)에 섞인다.
                    .caseKey(EvalCaseVersionService.newCaseKey())
                    .displayNo(next++)
                    .build();
            EvalCaseVersionService.copyScalars(s, row);
            rows.add(row);
        }
        List<EvalCase> saved = evalCaseRepository.saveAll(rows);
        evalCaseRepository.flush();
        List<EvalCaseToolLimit> limits = new ArrayList<>();
        for (int i = 0; i < saved.size(); i++) {
            Integer id = saved.get(i).getId();
            Map<String, String> texts = new LinkedHashMap<>();
            toAdd.get(i).texts().forEach((k, v) -> {
                if (v != null) texts.put(k, v);
            });
            textStoreService.insertBatchFields(TextStoreEntityType.EVAL_CASE, String.valueOf(id), texts);
            List<EvalCaseToolLimit> rowLimits = limitRows(id, toAdd.get(i).toolLimits());
            // 새 행의 컬렉션은 빈 채로 적재돼 있다 — 같은 트랜잭션의 뒤 읽기가 상한 없음으로 보지 않게 붙여 둔다.
            saved.get(i).getToolLimits().addAll(rowLimits);
            limits.addAll(rowLimits);
        }
        if (!limits.isEmpty()) toolLimitRepository.saveAll(limits);
    }

    // ===== 도우미 =====

    private static List<EvalCaseToolLimit> limitRows(Integer evalCaseId, Map<String, Integer> limits) {
        List<EvalCaseToolLimit> out = new ArrayList<>(limits.size());
        limits.forEach((tool, max) -> out.add(EvalCaseToolLimit.builder().evalCaseId(evalCaseId).toolName(tool).maxCount(max).build()));
        return out;
    }

    /**
     * 도구 상한은 행의 컬렉션이 아니라 테이블에서 읽는다 — 같은 트랜잭션에서 저장소로 쓴 상한(fork 사본 등)은 이미 적재된
     * 컬렉션에 보이지 않는다.
     */
    private Map<Integer, Map<String, Integer>> readLimits(List<EvalCase> rows) {
        List<Integer> ids = rows.stream().map(EvalCase::getId).toList();
        Map<Integer, Map<String, Integer>> out = new HashMap<>();
        for (EvalCaseToolLimit l : InListChunks.query(ids, toolLimitRepository::findByEvalCaseIdIn)) {
            out.computeIfAbsent(l.getEvalCaseId(), k -> new TreeMap<>()).put(l.getToolName(), l.getMaxCount());
        }
        return out;
    }

    private List<Map<String, Object>> parseTurns(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            List<Map<String, Object>> turns = objectMapper.readValue(json, new TypeReference<List<Map<String, Object>>>() {});
            return turns == null ? List.of() : turns;
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    /**
     * 후속 턴들의 좌표 칸을 {@code fromKey} 에서 {@code toKey} 로 옮기며 값을 바꾼다. 바꿀 좌표가 없으면 원문을 그대로
     * 돌려준다 — 다시 직렬화하면 공백·순서가 달라져 가져오기마다 '고침' 으로 잡힌다.
     *
     * @param dropKey 있으면 그 칸은 어느 턴에서도 옮기지 않고 버린다 — 들일 때 파일이 든 {@code goldSourceId} 가 손잡이 없이 남지 않게 한다
     */
    private String translateTurns(String json, Function<Object, Object> translate, String fromKey, String toKey,
                                  String dropKey) {
        if (json == null || (!json.contains("\"" + fromKey + "\"") && (dropKey == null || !json.contains("\"" + dropKey + "\"")))) {
            return json;
        }
        List<Map<String, Object>> turns = parseTurns(json);
        if (turns.isEmpty()) return json;
        List<Map<String, Object>> out = new ArrayList<>(turns.size());
        for (Map<String, Object> turn : turns) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Map.Entry<String, Object> e : turn.entrySet()) {
                if (fromKey.equals(e.getKey())) {
                    Object v = e.getValue() == null ? null : translate.apply(
                            TURN_SOURCE_ID.equals(fromKey) ? toLong(e.getValue()) : e.getValue());
                    if (v != null) copy.put(toKey, v);
                } else if (e.getKey().equals(dropKey)) {
                    continue;
                } else {
                    copy.put(e.getKey(), e.getValue());
                }
            }
            out.add(copy);
        }
        try {
            return objectMapper.writeValueAsString(out);
        } catch (JsonProcessingException e) {
            return json;
        }
    }

    /**
     * JSON 칸은 파일에 JSON 값으로 싣는다 — 문자열 안의 JSON 은 파일을 손보는 쪽(사람·스크립트)이 배열로 알고 다루다
     * 깨뜨린다(글자 하나씩 돈 배열이 대체 Gold 로 들어온 사고). import 가 값으로 받지 않는 모양(옛 대체 Gold 의 문자열
     * 원소 등)은 그대로 문자열로 둔다 — 값으로 실으면 다시 들일 때 거부된다.
     */
    private Object jsonValue(String field, String text) {
        if (text == null) return null;
        try {
            JsonNode node = objectMapper.readTree(text);
            return hasShape(field, node, false) ? objectMapper.treeToValue(node, Object.class) : text;
        } catch (JsonProcessingException e) {
            return text;
        }
    }

    // 값으로 온 JSON 칸은 다시 직렬화돼 저장된 원문과 공백·escape 가 다를 수 있다 — 같은 값을 '고침' 으로 잡지 않는다.
    private boolean sameJson(String field, String a, String b) {
        if (!JSON_TEXT_FIELDS.contains(field) || a == null || b == null) return false;
        try {
            return objectMapper.readTree(a).equals(objectMapper.readTree(b));
        } catch (JsonProcessingException e) {
            return false;
        }
    }

    /**
     * @return 저장할 JSON 문자열. 값이 없으면, 또는 그 칸의 모양으로 읽히지 않으면 null — 둘은 호출자가 원값으로 가른다.
     */
    private String jsonText(String field, Object raw) {
        try {
            if (raw instanceof String s) {
                if (s.isEmpty()) return null;
                return hasShape(field, objectMapper.readTree(s), true) ? s : null;
            }
            if (raw instanceof List<?> || raw instanceof Map<?, ?>) {
                return hasShape(field, objectMapper.valueToTree(raw), false) ? objectMapper.writeValueAsString(raw) : null;
            }
        } catch (JsonProcessingException | IllegalArgumentException e) {
            return null;
        }
        return null;
    }

    /**
     * {@code asText} 면 옛 대체 Gold 모양(문자열 원소)도 받는다. 값으로 온 문자열 배열은 받지 않는다 — JSON 문자열이 글자
     * 배열로 쪼개져 온 것과 모양으로 가를 수 없다.
     */
    private static boolean hasShape(String field, JsonNode node, boolean asText) {
        if (node == null) return false;
        if (EvalCrudService.FIELD_TURN0_TRAJECTORY.equals(field)) return node.isObject();
        if (!node.isArray()) return false;
        for (JsonNode e : node) {
            boolean ok = EvalCrudService.FIELD_ALT_GOLD_SQLS.equals(field)
                    ? (asText && e.isTextual()) || (e.isObject() && e.path("sql").isTextual())
                    : e.isObject();
            if (!ok) return false;
        }
        return true;
    }

    private static String abbreviate(String s) {
        return s.length() <= 60 ? s : s.substring(0, 59) + "…";
    }

    // 저작 경로와 같은 저장 형태 — SQL·선언할 수 없는 이름·알 수 없는 값은 행을 남기지 않는다(sessionless 경로).
    private static String turn0DeclarationText(String raw) {
        OutcomeType kind = OutcomeType.storedDeclaration(OutcomeType.parse(raw));
        return kind == null || kind == OutcomeType.PRODUCES_SQL ? null : kind.name();
    }

    private static String emptyToNull(String s) {
        return s == null || s.isEmpty() ? null : s;
    }

    private static String stringOf(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    /** "testProfile" 은 Agent Test 시절에 반출한 파일의 키 — 고객이 쥔 파일이라 계속 읽는다(반출은 evalProfile 만 쓴다). */
    private static Object profileOf(Map<String, Object> entry) {
        Object now = entry.get("evalProfile");
        return now != null ? now : entry.get("testProfile");
    }

    private static Boolean toBoolean(Object o) {
        if (o == null) return null;
        if (o instanceof Boolean b) return b;
        return Boolean.valueOf(String.valueOf(o));
    }

    private static Double toDouble(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.doubleValue();
        try {
            return Double.valueOf(String.valueOf(o));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long toLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        try {
            return Long.valueOf(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer toInteger(Object o) {
        Long l = toLong(o);
        return l == null ? null : l.intValue();
    }
}
