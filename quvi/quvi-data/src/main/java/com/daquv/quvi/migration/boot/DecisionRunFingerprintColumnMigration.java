package com.daquv.quvi.migration.boot;

import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DecisionTrainingRunRepository;
import com.daquv.quvi.service.TextStoreService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Training Run 의 Semantic Layer 지문을 text_store(DECISION_RUN) 칸에서 그 run 행의 컬럼으로 한 번 옮긴다. 다 옮기면 끝 표시를
 * 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 칸은 지우지 않는다 — Universe 해체가 run 과 함께 지운다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 컬럼에 들지 않는 값은 옮기지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DecisionRunFingerprintColumnMigration implements ApplicationRunner {

    static final String MARKER_ID = "decision-run-fingerprint-column";
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String FINGERPRINT_FIELD = "semanticFingerprint";
    private static final int FINGERPRINT_MAX = 64;

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final DecisionTrainingRunRepository runRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[DecisionRunFingerprintColumn] Semantic Layer 지문 {}개를 Training Run 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 Decision Head 로 둔 run 은 Semantic Layer 를 견주지 못한다.
            log.error("[DecisionRunFingerprintColumn] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값과 끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.DECISION_RUN, FINGERPRINT_FIELD).entrySet()) {
            Long id = parseLong(e.getKey());
            String fingerprint = e.getValue() == null ? null : e.getValue().strip();
            if (id == null || fingerprint == null || fingerprint.isEmpty() || fingerprint.length() > FINGERPRINT_MAX) {
                continue;
            }
            moved += runRepository.findById(id)
                    .filter(run -> run.getSemanticFingerprint() == null)
                    .map(run -> {
                        run.setSemanticFingerprint(fingerprint);
                        return 1;
                    }).orElse(0);
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private static Long parseLong(String raw) {
        try {
            return Long.valueOf(raw);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
