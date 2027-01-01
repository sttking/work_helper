package com.daquv.quvi.migration.boot;

import java.time.LocalDateTime;
import java.util.Map;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Training Example 의 운영 판정(head 가 고른 것)을 text_store 의 "served" 칸에서 그 예제 행의 served_* 컬럼으로 한 번 옮긴다. 다
 * 옮기면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 행은 지우지 않는다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DecisionServedColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "decision-example-served-columns";
    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String SERVED_FIELD = "served";
    private static final int PICK_MAX = 30;

    private final TextStoreService textStoreService;
    private final StartupCorrections startupCorrections;
    private final DecisionExampleRepository exampleRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer moved = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[DecisionServedColumns] 운영 판정 {}개를 Training Example 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 그 사이 옮기지 못한 예제는 운영 정확도에서 빠진다.
            log.error("[DecisionServedColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 옮긴 값과 끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.DECISION_EXAMPLE, SERVED_FIELD).entrySet()) {
            Long id = parseLong(e.getKey());
            JsonNode served = parse(e.getValue());
            if (id == null || served == null || !served.path("head").canConvertToLong()) {
                continue;
            }
            String pick = served.path("pick").asText(null);
            if (pick == null || pick.length() > PICK_MAX) {
                continue;
            }
            JsonNode at = served.path("at");
            moved += exampleRepository.findById(id)
                    .filter(example -> example.getServedHeadId() == null)
                    .map(example -> {
                        example.setServedHeadId(served.path("head").asLong());
                        example.setServedPick(pick);
                        example.setServedAt(at.isTextual() ? parseTime(at.asText()) : null);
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

    private static JsonNode parse(String json) {
        try {
            return JsonMappers.DEFAULT.readTree(json);
        } catch (Exception e) {
            return null;
        }
    }

    private static LocalDateTime parseTime(String raw) {
        try {
            return LocalDateTime.parse(raw);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
