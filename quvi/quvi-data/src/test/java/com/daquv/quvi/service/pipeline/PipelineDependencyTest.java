package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * invariant — a Pipeline's upstream never closes a chain back to itself, judged at save against every other Pipeline's
 * saved definition; a Pipeline another one runs after is not deleted.
 *
 * Rule: DP-I17
 */
class PipelineDependencyTest extends PipelineServiceTestBase {

    @Test
    void aSaveThatWouldCloseAChainIsRefused() {
        String admin = systemAdmin();
        actAs(admin);
        Long first = service.save(admin, null, definition("first", "https://api.example.com/a", null)).id();
        Long second = service.save(admin, null, definition("second", "https://api.example.com/b", first)).id();

        assertThatThrownBy(() -> service.save(admin, first, definition("first", "https://api.example.com/a", second)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("돌아오는 사슬");
    }

    @Test
    void anUpstreamOthersRunAfterIsNotDeleted() {
        String admin = systemAdmin();
        actAs(admin);
        Long first = service.save(admin, null, definition("first", "https://api.example.com/a", null)).id();
        service.save(admin, null, definition("second", "https://api.example.com/b", first));

        assertThatThrownBy(() -> service.delete(first)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("second");
    }

    @Test
    void theChainFinderReturnsTheLoop() {
        // 3 → 2, 2 → 1 일 때 1 이 3 뒤에 서면 1 → 3 → 2 → 1.
        Map<Long, Set<Long>> edges = Map.of(3L, Set.of(2L), 2L, Set.of(1L));
        assertThat(PipelineDocuments.cycle(1L, 3L, edges)).containsExactly(1L, 3L, 2L, 1L);
        assertThat(PipelineDocuments.cycle(1L, 4L, edges)).isNull();
        assertThat(PipelineDocuments.cycle(5L, 5L, Map.of())).isEqualTo(List.of(5L, 5L));
    }
}
