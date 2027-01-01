package com.daquv.quvi.service.eval.spill;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: property — 채점 범위가 힙에 두는 칸 수는 예산을 넘지 않고(넘는 행은 그 spool 째 디스크로 간다), 쓴
 * 디스크는 상한을 넘는 순간 거부되며, 닫으면 파일이 남지 않는다. 디스크로 간 행도 순서대로·임의 자리로 그대로
 * 읽힌다.
 *
 * Rule: SE-I5
 */
class SpillScopeBoundsTest {

    @TempDir
    Path dir;

    @Test
    void heapHoldsAtMostTheBudgetAndEveryRowReadsBack() {
        long budget = 50;
        try (SpillScope scope = SpillScope.onDisk(dir, budget, 0)) {
            List<List<Object[]>> spools = new ArrayList<>();
            for (int s = 0; s < 4; s++) spools.add(scope.newRows());
            for (int i = 0; i < 400; i++) {
                spools.get(i % 4).add(new Object[]{i, "v" + i, i % 3 == 0 ? null : (double) i});
                assertThat(cellsInHeap(spools)).isLessThanOrEqualTo(budget);
            }
            List<Object[]> first = spools.get(0);
            assertThat(((Spool<?>) first).onDisk()).isTrue();
            assertThat(first).hasSize(100);
            for (int i : new int[]{0, 1, 50, 99, 3, 98}) {
                assertThat(first.get(i)[0]).isEqualTo(i * 4);
            }
            int k = 0;
            for (Object[] row : first) {
                assertThat(row[1]).isEqualTo("v" + (k * 4));
                k++;
            }
        }
        assertThat(entries()).isEmpty();
    }

    @Test
    void diskBeyondTheLimitIsRefusedNotTruncated() {
        try (SpillScope scope = SpillScope.onDisk(dir, 0, 4_096)) {
            List<Object[]> rows = scope.newRows();
            assertThatThrownBy(() -> {
                for (int i = 0; i < 100_000; i++) rows.add(new Object[]{"row-" + i, (long) i});
            }).isInstanceOf(SpillException.class).hasMessageContaining("임시 디스크");
        }
        assertThat(entries()).isEmpty();
    }

    @Test
    void aClosedScopeIsNotReadAgain() {
        List<Object[]> rows;
        try (SpillScope scope = SpillScope.onDisk(dir, 0, 0)) {
            rows = scope.newRows();
            rows.add(new Object[]{1});
        }
        assertThatThrownBy(() -> rows.iterator()).isInstanceOf(IllegalStateException.class);
    }

    private static long cellsInHeap(List<List<Object[]>> spools) {
        long cells = 0;
        for (List<Object[]> s : spools) {
            if (!((Spool<?>) s).onDisk()) cells += s.size() * 3L;
        }
        return cells;
    }

    private List<Path> entries() {
        try (Stream<Path> s = Files.list(dir)) {
            return s.toList();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
