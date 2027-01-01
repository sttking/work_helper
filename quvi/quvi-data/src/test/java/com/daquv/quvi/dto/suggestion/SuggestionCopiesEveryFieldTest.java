package com.daquv.quvi.dto.suggestion;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 번호를 다시 매기는 복사({@code withIndex})는 번호 말고 아무 칸도 바꾸지 않는다. 칸이 늘었는데 복사가 그것을 빠뜨리면 저장소가 후보를
 * 붙일 때마다 그 칸이 조용히 비어 버린다.
 */
class SuggestionCopiesEveryFieldTest {

    @Test
    void renumberingKeepsEveryOtherField() {
        LocalDateTime at = LocalDateTime.of(2026, 11, 3, 9, 0);
        Suggestion full = new Suggestion(Suggestion.Source.MCP, 2, 7L, "wf-1", "u1", "EditColumn",
                Map.of("column", "c"), "orders.c", "이유", "그가 한 말",
                List.of(new Suggestion.Line(Suggestion.Label.QUESTION, "질문")), Suggestion.Status.APPLIED, "메모",
                "op", at, "branch-a", at.minusDays(1));

        Suggestion moved = full.withIndex(9);

        assertThat(moved.index()).isEqualTo(9);
        assertThat(moved.withIndex(2)).isEqualTo(full);
    }

    @Test
    void aNewCandidateIsPendingAndUnjudged() {
        Suggestion fresh = Suggestion.pending(Suggestion.Source.SQL_AGENT, 7L, "wf-1", "u1", "EditColumn", Map.of(),
                "orders.c", "이유", "말", List.of());

        assertThat(fresh.status()).isEqualTo(Suggestion.Status.PENDING);
        assertThat(fresh.note()).isNull();
        assertThat(fresh.decidedBy()).isNull();
        assertThat(fresh.decidedAt()).isNull();
        assertThat(fresh.appliedBranch()).isNull();
        assertThat(fresh.createdAt()).isNotNull();
    }
}
