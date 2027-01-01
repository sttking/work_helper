package com.daquv.quvi.service.eval.spill;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 디스크로 간 정렬은 힙의 {@link List#sort} 와 같은 순서를 낸다: 같은 키의 원소는 입력 순서를
 * 지킨다. run 이 한 번에 합치는 수보다 많아 여러 번 합쳐지는 크기까지 본다.
 */
class SpilledSortOrderTest {

    @TempDir
    Path dir;

    private static final Comparator<Object[]> BY_KEY = Comparator.comparing(r -> (String) r[0],
            Comparator.nullsFirst(Comparator.naturalOrder()));

    @Test
    void sameOrderAsAStableInHeapSort() {
        Random rnd = new Random(7);
        for (long budget : new long[]{1, 4, 40, 1_000}) {
            for (int n : new int[]{0, 1, 2, 63, 64, 65, 500, 1_500}) {
                List<Object[]> input = new ArrayList<>();
                for (int i = 0; i < n; i++) {
                    String key = rnd.nextInt(10) == 0 ? null : "k" + rnd.nextInt(Math.max(1, n / 20 + 1));
                    input.add(new Object[]{key, (long) i});
                }
                List<Object[]> expected = new ArrayList<>(input);
                expected.sort(BY_KEY);
                try (SpillScope scope = SpillScope.onDisk(dir, budget, 0)) {
                    List<Object[]> spooled = scope.newRows();
                    input.forEach(r -> spooled.add(r.clone()));
                    List<Object[]> sorted = Spools.sortRows(spooled, BY_KEY, scope);
                    assertThat(sorted).as("budget %d, n %d", budget, n)
                            .usingElementComparator((a, b) -> Arrays.equals(a, b) ? 0 : 1)
                            .containsExactlyElementsOf(expected);
                }
            }
        }
    }
}
