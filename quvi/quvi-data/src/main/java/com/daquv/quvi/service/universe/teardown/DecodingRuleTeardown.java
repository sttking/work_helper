package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.entity.DecodingRule;
import com.daquv.quvi.repository.DecodingRuleParamRepository;
import com.daquv.quvi.repository.DecodingRuleRepository;
import com.daquv.quvi.util.InListChunks;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Decoding Rule 과 그 설정. version 의 규칙은 version 삭제 사슬이 먼저 지우고, 여기는 그 사슬이 닿지 않은 행을 Universe 로
 * 훑어 지운다.
 */
@Component
@RequiredArgsConstructor
public class DecodingRuleTeardown implements UniverseTeardownStep {

    private final DecodingRuleRepository ruleRepository;
    private final DecodingRuleParamRepository paramRepository;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.decodingRules(ruleRepository.countByUniverseId(universeId));
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(() -> {
            List<DecodingRule> rules = ruleRepository.findByUniverseId(universeId);
            if (rules.isEmpty()) return;
            // 설정이 규칙을 가리킨다 — 자식부터.
            paramRepository.deleteAll(InListChunks.query(rules.stream().map(DecodingRule::getId).toList(),
                    paramRepository::findByRuleIdIn));
            ruleRepository.deleteAll(rules);
        });
    }
}
