package com.daquv.quvi.service.eval.spill;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 디스크로 간 정렬이 한꺼번에 여는 파일 핸들은 run 수와 상관없이 한 번에 합치는 run 수(64)에
 * 입력·출력 하나씩을 더한 만큼을 넘지 않는다. 다 쓴 run 의 쓰기 핸들을 쥐고 있으면 run 수만큼 쌓여 ulimit 에 닿는다.
 */
class SpilledSortOpenFilesTest {

    private static final int FAN_IN = 64;

    @TempDir
    Path dir;

    @Test
    void openHandlesStayBoundedHoweverManyRuns() {
        int n = 2_000;
        try (SpillScope scope = SpillScope.onDisk(dir, 4, 0)) {
            int[] peak = {0};
            Comparator<Object[]> byKey = (a, b) -> {
                peak[0] = Math.max(peak[0], scope.openStreams());
                return Long.compare((Long) a[0], (Long) b[0]);
            };
            List<Object[]> spooled = scope.newRows();
            for (int i = 0; i < n; i++) spooled.add(new Object[]{(long) ((i * 7919L) % n)});

            List<Object[]> sorted = Spools.sortRows(spooled, byKey, scope);

            assertThat(sorted).hasSize(n);
            for (int i = 0; i < n; i++) assertThat(sorted.get(i)[0]).isEqualTo((long) i);
            assertThat(peak[0]).isLessThanOrEqualTo(FAN_IN + 2);
        }
    }
}
