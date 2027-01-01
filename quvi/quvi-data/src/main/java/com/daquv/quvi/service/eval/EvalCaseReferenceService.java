package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService;
import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.AnalyzeSqlResult;
import com.daquv.quvi.service.sql.analyze.SqlReferences;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.EvalCaseSlReferencesResponse;
import com.daquv.quvi.dto.eval.EvalCaseSlReferencesResponse.ColumnRef;
import com.daquv.quvi.dto.eval.EvalCaseSlReferencesResponse.EvalRefs;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.agent.AgentExceptions;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.EvalCaseSqlAnalyzer;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

// per-test SL references on-demand 계산 — 영속 cache 없음, 호출 lifetime 내에서만 dedup.
//
// references = (tables, columns). eval UI 가 Gold/Pred SQL 에 inline 색으로 표시하는 표시 전용
// 추출이다. gold 는 저장소에서 읽고, pred 는 실행 산물이라 호출자가 요청에 실어 보낸다.
//
// ⛔ evalCaseId 마다 새 SqlAnalysisService 를 만들지 말 것 — manifest 로드가 케이스 수만큼 반복된다.
@Slf4j
@Service
@RequiredArgsConstructor
public class EvalCaseReferenceService {

    private final TextStoreService textStoreService;
    private final EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;

    private static final ObjectMapper JSON = JsonMappers.DEFAULT;
    private static final String FIELD_GOLD_SQL = "goldSql";
    private static final String FIELD_FOLLOW_UP_TURNS = "followUpTurns";

    public EvalCaseSlReferencesResponse extractReferences(Long versionId, List<Integer> evalCaseIds) {
        return extractReferences(versionId, evalCaseIds, null);
    }

    /**
     * @param predSqls evalCaseId → pred SQL 들(index 0 = turn-0). null 이면 gold refs 만 계산한다.
     *                 pred 는 실행 산물이라 저장소에 없어 호출자가 실어 보낸다 — 그래서 <b>표시 중인
     *                 그 텍스트</b>가 분석 대상이고, 색이 붙는 자리와 분석한 자리가 어긋나지 않는다.
     */
    public EvalCaseSlReferencesResponse extractReferences(Long versionId, List<Integer> evalCaseIds,
            Map<Integer, List<String>> predSqls) {
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "versionId가 필요합니다.");
        }
        if (evalCaseIds == null || evalCaseIds.isEmpty()) {
            return EvalCaseSlReferencesResponse.builder()
                    .versionId(versionId)
                    .references(Map.of())
                    .build();
        }

        List<String> evalCaseIdStrs = new ArrayList<>(evalCaseIds.size());
        for (Integer id : evalCaseIds) {
            if (id != null) evalCaseIdStrs.add(String.valueOf(id));
        }

        Map<String, Map<String, String>> textMap = textStoreService.readBatchMultiField(
                TextStoreEntityType.EVAL_CASE, evalCaseIdStrs,
                List.of(FIELD_GOLD_SQL, FIELD_FOLLOW_UP_TURNS));

        // analyze 는 단일 shared client 로 — 첫 호출 때 manifest 1회 로드 후 재사용. 분석할 SQL 이
        // 처음 나올 때 lazy 생성 (하나도 없으면 분석기 자체를 만들지 않는다).
        SqlAnalysisService shared = null;

        Map<Integer, EvalRefs> result = new LinkedHashMap<>();
        for (Integer evalCaseId : evalCaseIds) {
            if (evalCaseId == null) continue;
            Map<String, String> fields = textMap.get(String.valueOf(evalCaseId));
            String goldSql = fields == null ? null : fields.get(FIELD_GOLD_SQL);
            String followUpJson = fields == null ? null : fields.get(FIELD_FOLLOW_UP_TURNS);
            List<String> preds = predSqls == null ? null : predSqls.get(evalCaseId);
            // gold 없음은 실패가 아니다 — gold 를 요구하지 않는 기대 종류(되묻기·거절·DirectAnswer)는
            // 애초에 gold 없이 저작된다. 색칠할 것이 없을 뿐이라 error 를 달지 않는다(달면 화면에
            // "분석 실패" 칩이 뜬다). 다만 pred 는 그런 케이스에서도 나올 수 있으므로 계속 분석한다.
            boolean hasGold = isPresent(goldSql);
            if (!hasGold && !isPresent(followUpJson) && !hasAny(preds)) {
                result.put(evalCaseId, emptyRefs(null));
                continue;
            }
            // 케이스 전체를 실패로 덮는 것은 분석기를 만들지 못했을 때뿐 — 그 뒤의 SQL 별 실패는
            // 그 SQL 자리에만 error 로 붙는다(turn-0 gold 가 던져도 pred·후속 턴 색은 남는다).
            if (shared == null) {
                try {
                    shared = evalCaseSqlAnalyzer.createShared(versionId);
                } catch (Exception e) {
                    result.put(evalCaseId, failedRefs(e, versionId, evalCaseId));
                    continue;
                }
            }
            EvalRefs turn0 = hasGold
                    ? analyzeOrFailed(shared, goldSql, versionId, evalCaseId) : emptyRefs(null);
            // 후속 턴 gold 도 각각 analyze — 없으면 null 유지(단일 턴). turn-0 성공/실패와
            // 무관하게 시도하되 per-턴 error 로 격리(best-effort).
            turn0.setTurns(analyzeFollowUpTurns(shared, followUpJson, versionId, evalCaseId));
            // pred refs — 같은 shared client 라 manifest 재로드 없이 analyze 만 한 번 더.
            attachPredRefs(shared, turn0, preds, versionId, evalCaseId);
            result.put(evalCaseId, turn0);
        }

        return EvalCaseSlReferencesResponse.builder()
                .versionId(versionId)
                .references(result)
                .build();
    }

    /**
     * 저장 전 Gold SQL 들을 저장된 gold 와 같은 분석기로 읽는다 — 편집 화면이 상세의 「SQL 을 읽지 못함」을 저장 전에
     * 보이게. 결과는 입력과 같은 순서이고 빈 SQL 은 error 없는 빈 refs 다.
     */
    public List<EvalRefs> analyzeDrafts(Long versionId, List<String> sqls) {
        if (versionId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "versionId가 필요합니다.");
        }
        if (sqls == null || sqls.isEmpty()) return List.of();
        SqlAnalysisService shared = null;
        EvalRefs createFailed = null;
        List<EvalRefs> out = new ArrayList<>(sqls.size());
        for (String sql : sqls) {
            if (!isPresent(sql)) {
                out.add(emptyRefs(null));
                continue;
            }
            if (shared == null && createFailed == null) {
                try {
                    shared = evalCaseSqlAnalyzer.createShared(versionId);
                } catch (Exception e) {
                    createFailed = failedRefs(e, versionId, null);
                }
            }
            out.add(createFailed != null ? createFailed : analyzeOrFailed(shared, sql, versionId, null));
        }
        return out;
    }

    /**
     * SQL 한 벌을 analyze 해 references(tables/columns) 로 변환. 파싱 실패는 error 를 채운 빈
     * refs 로, 분석기 자체의 실패는 예외로 나간다(호출자가 격리).
     * gold·pred 를 가리지 않는다 — references 는 <b>SQL 파싱 산출</b>(그 SQL 이 참조하는 테이블·컬럼)
     * 이고 SL 카탈로그 소속 판정이 아니다. {@code rewrite=false} 라 SL wrapping 도 타지 않는다.
     */
    private EvalRefs analyzeSql(SqlAnalysisService shared, String sql) {
        AnalyzeSqlResult analysis = shared.analyze(sql, false);
        // 파싱 실패는 예외가 아니라 valid=false 로 온다 — 안 보면 "참조 없음" 과 구분이 사라져
        // 화면에는 색만 안 붙고 error 는 비어 나간다(같은 실패를 classify 화면은 정직하게 센다).
        if (!analysis.isValid()) {
            String reason = String.join("; ", analysis.getErrors());
            return emptyRefs(reason.isBlank() ? "SQL 파싱 실패" : reason);
        }
        return EvalRefs.builder()
                .tables(extractTables(analysis))
                .columns(extractColumns(analysis))
                .build();
    }

    /**
     * turn-0 및 후속 턴 refs 에 그 턴 pred SQL 의 refs 를 붙인다. {@code predSqls} index 0 = turn-0,
     * n = 후속 턴 n. 개별 실패는 그 자리만 error 로 격리(gold 색을 잃지 않는다).
     */
    private void attachPredRefs(SqlAnalysisService shared, EvalRefs turn0,
            List<String> predSqls, Long versionId, Integer evalCaseId) {
        if (predSqls == null || predSqls.isEmpty()) return;
        turn0.setPredRefs(analyzePredOrNull(shared, predSqls.get(0), versionId, evalCaseId));
        List<EvalRefs> turns = turn0.getTurns();
        if (turns == null) return;
        for (int n = 0; n < turns.size(); n++) {
            EvalRefs turn = turns.get(n);
            if (turn == null || n + 1 >= predSqls.size()) continue;
            turn.setPredRefs(analyzePredOrNull(shared, predSqls.get(n + 1), versionId, evalCaseId));
        }
    }

    private EvalRefs analyzePredOrNull(SqlAnalysisService shared, String predSql, Long versionId,
            Integer evalCaseId) {
        if (predSql == null || predSql.isBlank()) return null;
        return analyzeOrFailed(shared, predSql, versionId, evalCaseId);
    }

    private EvalRefs analyzeOrFailed(SqlAnalysisService shared, String sql, Long versionId,
            Integer evalCaseId) {
        try {
            return analyzeSql(shared, sql);
        } catch (Exception e) {
            return failedRefs(e, versionId, evalCaseId);
        }
    }

    /**
     * followUpTurns JSON → 후속 턴별 references. null/blank/파싱 실패면 null(단일 턴). 각 턴 gold 를
     * 동일 shared client 로 analyze 하되, per-턴 실패는 그 턴 error 로 격리(다른 턴/케이스 차단 안 함).
     */
    private List<EvalRefs> analyzeFollowUpTurns(SqlAnalysisService shared, String followUpJson,
            Long versionId, Integer evalCaseId) {
        if (followUpJson == null || followUpJson.isBlank()) return null;
        List<FollowUpTurn> turns;
        try {
            turns = JSON.readValue(followUpJson, new TypeReference<List<FollowUpTurn>>() {});
        } catch (Exception e) {
            log.warn("[EvalCaseReferenceService] followUpTurns 파싱 실패 (후속 턴 references 생략): {}",
                    e.getMessage());
            return null;
        }
        if (turns == null || turns.isEmpty()) return null;

        List<EvalRefs> out = new ArrayList<>(turns.size());
        for (FollowUpTurn turn : turns) {
            String gold = turn == null ? null : turn.getGoldSql();
            // turn-0 과 같은 이유로 gold 없음은 실패가 아니다.
            if (!isPresent(gold)) {
                out.add(emptyRefs(null));
                continue;
            }
            out.add(analyzeOrFailed(shared, gold, versionId, evalCaseId));
        }
        return out;
    }

    private static boolean isPresent(String s) {
        return s != null && !s.isBlank();
    }

    private static boolean hasAny(List<String> sqls) {
        if (sqls == null) return false;
        for (String sql : sqls) {
            if (isPresent(sql)) return true;
        }
        return false;
    }

    // 분석기가 던진 예외의 원문은 DB driver·내부 주소·manifest 내용을 싣는다 — error 칸(화면의 "분석 실패" 칩)에는
    // 정해진 문구와 오류 ID 만 두고 원문은 그 ID 가 찍힌 로그 줄에 남긴다. 사람이 쓴 SQL 의 파싱 실패 사유는 예외가
    // 아니라 valid=false 로 오므로(analyzeSql) 여기를 지나지 않고 그대로 보인다.
    private static EvalRefs failedRefs(Exception e, Long versionId, Integer evalCaseId) {
        String errorId = Optional.ofNullable(AgentExceptions.currentReferenceId())
                .orElseGet(AgentExceptions::newReferenceId);
        if (AgentExceptions.isWrittenForUser(e)) {
            log.warn("[EvalCaseReferenceService] references 추출 거절 [오류 ID: {}] — versionId={}, evalCaseId={}: {}",
                    errorId, versionId, evalCaseId, e.getMessage());
        } else {
            log.error("[EvalCaseReferenceService] references 추출 실패 [오류 ID: {}] — versionId={}, evalCaseId={}: {}",
                    errorId, versionId, evalCaseId, e.toString(), e);
        }
        return emptyRefs(AgentExceptions.userMessage(e, errorId));
    }

    private static EvalRefs emptyRefs(String error) {
        return EvalRefs.builder()
                .tables(List.of())
                .columns(List.of())
                .error(error)
                .build();
    }

    private static List<String> extractTables(AnalyzeSqlResult result) {
        return result == null || result.getReferences() == null
                ? List.of() : List.copyOf(result.getReferences().tables());
    }

    private static List<ColumnRef> extractColumns(AnalyzeSqlResult result) {
        if (result == null || result.getReferences() == null) return List.of();
        List<ColumnRef> out = new ArrayList<>();
        for (SqlReferences.ColumnRef c : result.getReferences().columns()) {
            if (c.column() == null || c.column().isBlank()) continue;
            out.add(ColumnRef.builder().table(c.table()).column(c.column()).build());
        }
        return out;
    }
}
