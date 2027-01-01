package com.daquv.quvi.migration.boot;

import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 대체 Gold 로 통과한 Eval Run 결과의 {번호, 이유} 칸(text_store EVAL_RUN_RESULT)을 번호는 결과 행의 컬럼으로, 이유는 text_store 의
 * 제 칸으로 한 번 나눠 옮기고 옛 칸을 지운다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 번호가 있으면 덮지 않고 이유도 옮기지 않는다 — 새 코드가 이 변환보다 먼저 둘 다 쓴 결과다. 주인 행이 없거나 번호를
 * 읽지 못하는 칸은 옮기지 않고 지운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalRunResultMatchedGoldMigration implements ApplicationRunner {

    static final String MARKER_ID = "test-run-result-matched-gold-column";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String MATCHED_GOLD_FIELD = "matched_gold";

    private final TextStoreService textStoreService;
    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final EvalRunResultRepository evalRunResultRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[EvalRunResultMatchedGold] 대체 Gold 번호 {}개를 Eval Run 결과 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값과 지운 칸도 함께 물러났다.
            log.error("[EvalRunResultMatchedGold] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e : textStoreService.readAllByField(
                TextStoreEntityType.EVAL_RUN_RESULT, MATCHED_GOLD_FIELD).entrySet()) {
            Long resultId = parseLong(e.getKey());
            JsonNode n = readObject(e.getValue());
            if (resultId == null || n == null || !n.path("variant").isIntegralNumber()) continue;
            if (evalRunResultRepository.fillMatchedGoldVariant(resultId, n.path("variant").asInt()) == 0) continue;
            moved++;
            JsonNode reason = n.path("reason");
            if (reason.isTextual() && !reason.asText().isBlank()) {
                textStoreService.write(TextStoreEntityType.EVAL_RUN_RESULT, e.getKey(),
                        EvalRunService.FIELD_MATCHED_GOLD_REASON, reason.asText());
            }
        }
        textStoreRepository.deleteByEntityTypeAndFieldName(TextStoreEntityType.EVAL_RUN_RESULT.code(), MATCHED_GOLD_FIELD);
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static JsonNode readObject(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            JsonNode n = JsonMappers.DEFAULT.readTree(raw);
            return n != null && n.isObject() ? n : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static Long parseLong(String s) {
        try {
            return s == null || s.isBlank() ? null : Long.valueOf(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
