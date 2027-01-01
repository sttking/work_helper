package com.daquv.quvi.migration.boot;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.repository.DecisionExampleRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.analysisintent.AnalysisIntentDecision;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * 분석 의도가 여섯 가지에서 둘(분석이 아님·분석)로 줄기 전에 저장된 값을 {@code analysis} 로 한 번 바꾼다 — turn 의 판정과
 * ANALYSIS_INTENT Training Example 의 정답·참고 판정·운영 판정. 다 바꾸면 끝 표시를 남기고 그 뒤 기동은 아무것도 읽지 않는다.
 *
 * <p>함정: Decision Head 가 배운 선택지는 여섯이었다. prompt 지문이 달라져 그 head 는 쓰이지 않고(생성으로 판정한다) 다시 배워야 한다.
 * 판정 입력 칸(text_store)에 남은 옛 판정은 바꾸지 않는다 — 참고일 뿐이라 가져온 예제의 참고 판정이 비어 보일 뿐 정답은 아니다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AnalysisIntentTwoWayMigration implements ApplicationRunner {

    static final String MARKER_ID = "analysis-intent-two-way";

    // 배포에 저장된 선택지의 뜻이라 코드의 선택지에서는 지워도 여기에는 남는다.
    static final List<String> RETIRED = List.of("cause", "comparison", "trend", "effect", "other");

    private final StartupCorrections startupCorrections;
    private final WorkflowRepository workflowRepository;
    private final DecisionExampleRepository exampleRepository;
    private final PlatformTransactionManager transactionManager;

    /** 저장돼 있던 값을 지금의 선택지로 읽는다. 지금의 값은 그대로, 줄기 전의 값은 {@code analysis}, 그 밖은 null. */
    public static String current(String stored) {
        if (stored == null) {
            return null;
        }
        String value = stored.strip();
        if (AnalysisIntentDecision.SPEC.meanings().contains(value)) {
            return value;
        }
        return RETIRED.contains(value) ? AnalysisIntentDecision.ANALYSIS : null;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (startupCorrections.done(MARKER_ID)) {
            return;
        }
        try {
            Integer changed = new TransactionTemplate(transactionManager).execute(status -> migrate());
            log.info("[AnalysisIntentTwoWay] 옛 분석 의도 {}개를 analysis 로 바꿈", changed);
        } catch (RuntimeException e) {
            // 표시가 없으니 다음 기동이 다시 시도한다 — 한 트랜잭션이라 바꾼 값도 함께 물러났다.
            log.error("[AnalysisIntentTwoWay] 바꾸지 못함 — 다음 기동이 다시 시도한다", e);
        }
    }

    /** 트랜잭션은 호출자가 연다 — 도중에 던지면 바꾼 값과 끝 표시가 함께 되돌려져야 한다. */
    int migrate() {
        String to = AnalysisIntentDecision.ANALYSIS;
        NodeType node = NodeType.ANALYSIS_INTENT;
        int changed = workflowRepository.replaceAnalysisIntents(RETIRED, to)
                + exampleRepository.replaceAnswers(node, RETIRED, to)
                + exampleRepository.replaceReferenceAnswers(node, RETIRED, to)
                + exampleRepository.replaceServedPicks(node, RETIRED, to);
        startupCorrections.markDone(MARKER_ID);
        return changed;
    }
}
