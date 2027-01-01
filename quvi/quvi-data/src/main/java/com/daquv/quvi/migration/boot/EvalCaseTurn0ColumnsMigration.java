package com.daquv.quvi.migration.boot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Eval Case 의 turn 0 기대 종류와 Gold 실행 좌표를 text_store(EVAL_CASE) 칸에서 그 행의 컬럼으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면
 * 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 읽지 못하는 값은 옮기지 않는다.
 * 선언할 수 없는 기대 종류와 {@code PRODUCES_SQL} 은 읽는 쪽이 미선언으로 읽었으므로 옮기지 않는다.
 *
 * <p>함정: version 축 이관({@link EvalCaseVersionAxisMigration})보다 먼저 돌아야 한다 — 그 이관이 옛 행을 version 마다 복사할 때
 * 컬럼만 옮기므로, 늦게 돌면 사본은 이 값을 잃는다.
 *
 * <p>함정: 새 값은 컬럼이 비었는지로만 가린다 — 끝 표시가 서기 전(기동 중이거나, 실패해 다음 기동을 기다리는 동안)에 사람이 비운
 * 값은 이 보정이 옛 칸에서 되살린다.
 */
@Slf4j
@Component
@Order(50)
@RequiredArgsConstructor
public class EvalCaseTurn0ColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "test-case-turn0-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String OUTCOME_TYPE_FIELD = "turn0OutcomeType";
    static final String GOLD_SOURCE_FIELD = "turn0GoldSourceId";

    private final TextStoreService textStoreService;
    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final EvalCaseRepository evalCaseRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[EvalCaseTurn0Columns] text_store 값 {}개를 Eval Case 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값과 지운 칸도 함께 물러났다.
            log.error("[EvalCaseTurn0Columns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        Map<String, List<Integer>> byKind = new HashMap<>();
        for (Map.Entry<String, String> e : read(OUTCOME_TYPE_FIELD).entrySet()) {
            OutcomeType kind = OutcomeType.storedDeclaration(OutcomeType.parse(e.getValue()));
            Integer evalCaseId = parseInt(e.getKey());
            if (kind == null || kind == OutcomeType.PRODUCES_SQL || evalCaseId == null) continue;
            byKind.computeIfAbsent(kind.name(), k -> new ArrayList<>()).add(evalCaseId);
        }
        Map<Long, List<Integer>> bySource = new HashMap<>();
        for (Map.Entry<String, String> e : read(GOLD_SOURCE_FIELD).entrySet()) {
            Long sourceId = parseLong(e.getValue());
            Integer evalCaseId = parseInt(e.getKey());
            if (sourceId == null || evalCaseId == null) continue;
            bySource.computeIfAbsent(sourceId, k -> new ArrayList<>()).add(evalCaseId);
        }
        int moved = 0;
        for (Map.Entry<String, List<Integer>> e : byKind.entrySet()) {
            for (List<Integer> chunk : InListChunks.split(e.getValue())) {
                moved += evalCaseRepository.fillTurn0OutcomeType(chunk, e.getKey());
            }
        }
        for (Map.Entry<Long, List<Integer>> e : bySource.entrySet()) {
            for (List<Integer> chunk : InListChunks.split(e.getValue())) {
                moved += evalCaseRepository.fillTurn0GoldSourceId(chunk, e.getKey());
            }
        }
        String type = TextStoreEntityType.EVAL_CASE.code();
        textStoreRepository.deleteByEntityTypeAndFieldName(type, OUTCOME_TYPE_FIELD);
        textStoreRepository.deleteByEntityTypeAndFieldName(type, GOLD_SOURCE_FIELD);
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private Map<String, String> read(String field) {
        return textStoreService.readAllByField(TextStoreEntityType.EVAL_CASE, field);
    }

    private static Integer parseInt(String s) {
        try {
            return s == null ? null : Integer.valueOf(s.strip());
        } catch (NumberFormatException e) {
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
