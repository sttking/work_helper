package com.daquv.quvi.migration.boot;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalProfileService;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Eval Run 결과의 Eval Profile 이름과 Masking 재료 필요 표시를 text_store(EVAL_RUN_RESULT) 칸에서 그 결과 행의 컬럼으로 한 번
 * 옮긴다. 다 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 칸은 지우지 않는다 — 결과를 지울 때 함께
 * 지워진다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 이름 규칙에 맞지 않는 Profile
 * 이름은 옮기지 않는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 값이 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalRunResultOwnedColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "test-run-result-owned-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String FORMER_PROFILE_FIELD = "test_profile";
    static final String MASKING_MATERIAL_REQUIRED_FIELD = "maskDisplayRequired";

    private final TextStoreService textStoreService;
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
            log.info("[EvalRunResultOwnedColumns] text_store 값 {}개를 Eval Run 결과 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[EvalRunResultOwnedColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        Map<String, List<Long>> byProfile = new HashMap<>();
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.EVAL_RUN_RESULT, FORMER_PROFILE_FIELD).entrySet()) {
            String name = EvalProfileService.caseProfileOrNull(e.getValue());
            Long resultId = parseLong(e.getKey());
            if (name == null || resultId == null) continue;
            byProfile.computeIfAbsent(name, k -> new ArrayList<>()).add(resultId);
        }
        List<Long> required = new ArrayList<>();
        for (Map.Entry<String, String> e : textStoreService.readAllByField(
                TextStoreEntityType.EVAL_RUN_RESULT, MASKING_MATERIAL_REQUIRED_FIELD).entrySet()) {
            // 옛 칸은 필요할 때만 "1" 로 있었다.
            Long resultId = parseLong(e.getKey());
            if (resultId == null || e.getValue() == null || !"1".equals(e.getValue().strip())) continue;
            required.add(resultId);
        }
        int moved = 0;
        for (Map.Entry<String, List<Long>> e : byProfile.entrySet()) {
            for (List<Long> chunk : InListChunks.split(e.getValue())) {
                moved += evalRunResultRepository.fillEvalProfile(chunk, e.getKey());
            }
        }
        for (List<Long> chunk : InListChunks.split(required)) {
            moved += evalRunResultRepository.markMaskingMaterialRequired(chunk);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static Long parseLong(String s) {
        try {
            return s == null ? null : Long.valueOf(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
