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
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.TextStoreRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.InListChunks;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Eval Run 이 가리키는 설정 version 을 text_store(EVAL_RUN) 칸에서 그 run 행의 컬럼으로 한 번 옮기고 옛 칸을 지운다. 다 옮기면 끝
 * 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 읽지 못하는 값은 옮기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalRunSettingsVersionColumnMigration implements ApplicationRunner {

    public static final String MARKER_ID = "test-run-settings-version-column";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String SETTINGS_VERSION_FIELD = "settingsVersion";

    private final TextStoreService textStoreService;
    private final TextStoreRepository textStoreRepository;
    private final StartupCorrections startupCorrections;
    private final EvalRunRepository evalRunRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[EvalRunSettingsVersionColumn] text_store 값 {}개를 Eval Run 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값과 지운 칸도 함께 물러났다.
            log.error("[EvalRunSettingsVersionColumn] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        Map<Long, List<Long>> byVersion = new HashMap<>();
        for (Map.Entry<String, String> e : textStoreService.readAllByField(
                TextStoreEntityType.EVAL_RUN, SETTINGS_VERSION_FIELD).entrySet()) {
            Long runId = parseLong(e.getKey());
            Long versionId = parseLong(e.getValue());
            if (runId == null || versionId == null) continue;
            byVersion.computeIfAbsent(versionId, k -> new ArrayList<>()).add(runId);
        }
        int moved = 0;
        for (Map.Entry<Long, List<Long>> e : byVersion.entrySet()) {
            for (List<Long> chunk : InListChunks.split(e.getValue())) {
                moved += evalRunRepository.fillSettingsVersionId(chunk, e.getKey());
            }
        }
        textStoreRepository.deleteByEntityTypeAndFieldName(TextStoreEntityType.EVAL_RUN.code(), SETTINGS_VERSION_FIELD);
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static Long parseLong(String s) {
        try {
            return s == null || s.isBlank() ? null : Long.valueOf(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
