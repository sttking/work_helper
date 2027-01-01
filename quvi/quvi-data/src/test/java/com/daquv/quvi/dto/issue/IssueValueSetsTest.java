package com.daquv.quvi.dto.issue;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Issue 화면이 사람에게 고르게 하는 종류에는 VOC 와 QuFeed 가 없다. 목록 필터는 모든 종류를, 연결은 모든 연결
 * 종류를 세운다 — 화면은 이 값을 그대로 그리므로 새 종류가 enum 에 더해지면 화면에도 선다.
 *
 * Rule: ISS-I12, ISS-I14
 */
class IssueValueSetsTest {

    @Test
    void thePickableKindsLeaveOutVocAndQuFeed() {
        IssueValueSets sets = IssueValueSets.current();

        assertThat(sets.pickableKinds()).containsExactly("SEMANTIC_LAYER", "GOLD_SQL", "BUSINESS_REQUEST");
        assertThat(sets.kinds()).containsExactly("SEMANTIC_LAYER", "GOLD_SQL", "BUSINESS_REQUEST", "VOC", "QUFEED");
        assertThat(sets.linkTypes()).containsExactly(
                "TRACE", "VOC", "SUGGESTION", "EVAL_CASE", "BRANCH", "PULL_REQUEST", "PULL_REQUEST_REF");
    }
}
