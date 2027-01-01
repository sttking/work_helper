package com.daquv.quvi.migration.boot;

import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalProfileService;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Eval Case 의 Eval Profile 이름과 Starter Question 뽑기 제외를 text_store(EVAL_CASE) 칸에서 그 행의 컬럼으로 한 번 옮긴다. 다 옮기면
 * 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다. 옛 text_store 칸은 지우지 않는다 — Eval Case 를 지울 때 함께 지워진다.
 *
 * <p>컬럼에 이미 값이 있으면 덮지 않는다 — 새 코드가 이 변환보다 먼저 쓴 값이다. 주인 행이 없거나 이름 규칙에 맞지 않는 Profile
 * 이름은 옮기지 않는다.
 *
 * <p>함정: version 축 이관({@link EvalCaseVersionAxisMigration})보다 먼저 돌아야 한다 — 그 이관이 옛 행을 version 마다 복사할 때
 * 컬럼만 옮기므로, 늦게 돌면 사본은 이 값을 잃는다.
 *
 * <p>함정: 옛 버전 instance 가 아직 도는 배포에서는 표시가 선 뒤 그 instance 가 옛 칸에 쓴 값이 옮겨지지 못한다. 모든 instance 를
 * 멈추고 새 버전을 올리면 생기지 않는다.
 */
@Slf4j
@Component
@Order(50)
@RequiredArgsConstructor
public class EvalCaseOwnedColumnsMigration implements ApplicationRunner {

    static final String MARKER_ID = "test-case-owned-columns";

    // 옛 text_store 칸의 fieldName — 배포에 저장된 키라 바꾸지 않는다.
    static final String FORMER_PROFILE_FIELD = "testProfile";
    static final String STARTER_DRAW_FIELD = "starterDraw";

    private final TextStoreService textStoreService;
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
            log.info("[EvalCaseOwnedColumns] text_store 값 {}개를 Eval Case 행의 컬럼으로 옮김", moved);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 옮긴 값도 함께 물러났다.
            log.error("[EvalCaseOwnedColumns] 옮기지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    private int migrate() {
        int moved = 0;
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.EVAL_CASE, FORMER_PROFILE_FIELD).entrySet()) {
            String name = EvalProfileService.caseProfileOrNull(e.getValue());
            if (name == null) {
                if (e.getValue() != null && !e.getValue().isBlank()) {
                    log.warn("[EvalCaseOwnedColumns] evalCaseId={} 의 Eval Profile 이름이 이름 규칙에 맞지 않아 옮기지 않는다", e.getKey());
                }
                continue;
            }
            moved += fill(e.getKey(), row -> row.getEvalProfile() == null, row -> row.setEvalProfile(name));
        }
        for (Map.Entry<String, String> e
                : textStoreService.readAllByField(TextStoreEntityType.EVAL_CASE, STARTER_DRAW_FIELD).entrySet()) {
            // 옛 칸은 뺐을 때만 "false" 로 있었다.
            if (!"false".equals(e.getValue())) continue;
            moved += fill(e.getKey(), row -> row.getStarterDraw() == null, row -> row.setStarterDraw(Boolean.FALSE));
        }
        startupCorrections.markDone(MARKER_ID);
        return moved;
    }

    private int fill(String testKey, Predicate<EvalCase> empty, Consumer<EvalCase> set) {
        Integer evalCaseId = parseInt(testKey);
        if (evalCaseId == null) return 0;
        return evalCaseRepository.findById(evalCaseId)
                .filter(empty)
                .map(row -> {
                    set.accept(row);
                    evalCaseRepository.save(row);
                    return 1;
                }).orElse(0);
    }

    private static Integer parseInt(String s) {
        try {
            return s == null ? null : Integer.valueOf(s.strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
