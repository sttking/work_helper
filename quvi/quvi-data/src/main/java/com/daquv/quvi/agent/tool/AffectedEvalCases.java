package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.tool.dto.AffectedTests;
import com.daquv.quvi.service.sl.EvalCaseImpactService;
import lombok.extern.slf4j.Slf4j;

import java.util.Optional;
import java.util.function.Function;

/**
 * 편집·삭제 응답과 삭제 확인의 {@code affectedTests}. 산출이 실패하면 필드를 빼고 응답은 그대로 낸다 — 필드가 없으면
 * agent 는 가리지 못한 것으로 보고 전체를 잰다(Eval skill).
 */
@Slf4j
final class AffectedEvalCases {

    private AffectedEvalCases() {
    }

    static AffectedTests of(EvalCaseImpactService service,
                            Function<EvalCaseImpactService, Optional<EvalCaseImpactService.Impact>> compute) {
        if (service == null) return null;
        try {
            return compute.apply(service)
                    .map(impact -> new AffectedTests(impact.matchedOn(), impact.evalCaseIds()))
                    .orElse(null);
        } catch (RuntimeException e) {
            log.warn("affectedTests 산출 실패 — 필드 없이 응답한다: {}", e.toString());
            return null;
        }
    }

    /** 닿는 Eval Case 가 하나라도 있다고 가려 본 것 — 가리지 못한 것(null)은 아니다. */
    static boolean reachesAny(AffectedTests tests) {
        return tests != null && !tests.evalCaseIds().isEmpty();
    }
}
