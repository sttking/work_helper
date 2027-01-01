package com.daquv.quvi.service.eval.spill;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * 안정 정렬 — 힙 예산에 드는 만큼씩 정렬한 run 을 파일로 쓰고 합친다. 결과는 {@link List#sort} 와 같은 순서다
 * (같은 값끼리는 입력 순서를 지킨다).
 */
final class ExternalSort {

    // 한 번에 합치는 run 수 — 열린 파일 핸들 수의 상한이다. 다 쓴 run 은 seal 해 두어야 이 상한이 선다.
    private static final int FAN_IN = 64;

    private ExternalSort() {
    }

    static <T> List<T> sort(List<T> input, Comparator<? super T> order, SpoolCodec<T> codec, SpillScope scope) {
        if (scope == null || !scope.spillEnabled()) {
            List<T> copy = new ArrayList<>(input);
            copy.sort(order);
            return copy;
        }
        // run 크기는 범위 예산과 따로 잡는다 — 예산이 다른 spool 에 다 잡혀 있을 때 한 원소짜리 run 이 행 수만큼
        // 생기지 않게. 그만큼은 예산을 잠깐 넘는다.
        long runCells = scope.runCells();
        List<Spool<T>> runs = new ArrayList<>();
        List<T> buf = new ArrayList<>();
        long bufCells = 0;
        try (Cursor<T> in = Cursor.of(input)) {
            while (in.hasNext()) {
                T item = in.next();
                buf.add(item);
                bufCells += codec.cells(item);
                if (bufCells >= runCells) {
                    runs.add(writeRun(buf, order, codec, scope));
                    buf = new ArrayList<>();
                    bufCells = 0;
                }
            }
        }
        if (runs.isEmpty() && scope.reserve(clampCells(bufCells))) {
            buf.sort(order);
            return Spool.reserved(scope, codec, buf, clampCells(bufCells));
        }
        if (!buf.isEmpty()) {
            runs.add(writeRun(buf, order, codec, scope));
        }
        while (runs.size() > FAN_IN) {
            List<Spool<T>> merged = new ArrayList<>();
            for (int i = 0; i < runs.size(); i += FAN_IN) {
                List<Spool<T>> group = runs.subList(i, Math.min(runs.size(), i + FAN_IN));
                merged.add(merge(group, order, codec, scope, MergeOutput.RUN));
            }
            runs = merged;
        }
        return runs.size() == 1 ? runs.get(0) : merge(runs, order, codec, scope, MergeOutput.RESULT);
    }

    private static int clampCells(long cells) {
        return (int) Math.min(cells, Integer.MAX_VALUE);
    }

    private static <T> Spool<T> writeRun(List<T> buf, Comparator<? super T> order, SpoolCodec<T> codec,
                                         SpillScope scope) {
        buf.sort(order);
        Spool<T> run = Spool.onDisk(scope, codec);
        for (T item : buf) run.add(item);
        run.seal();
        return run;
    }

    private record Head<T>(T item, int run, Cursor<T> rest) {
    }

    private enum MergeOutput {
        /** 다시 합칠 중간 run — 처음부터 파일에 쓰고 seal 한다. */
        RUN,
        /** 돌려줄 결과 — 예산 안에서는 힙에 둔다. */
        RESULT
    }

    private static <T> Spool<T> merge(List<Spool<T>> runs, Comparator<? super T> order, SpoolCodec<T> codec,
                                      SpillScope scope, MergeOutput output) {
        // 같은 값이면 앞 run 이 먼저다 — run 은 입력 순서대로 잘렸으므로 그것이 안정성이다.
        Comparator<Head<T>> byItem = (a, b) -> {
            int c = order.compare(a.item(), b.item());
            return c != 0 ? c : Integer.compare(a.run(), b.run());
        };
        PriorityQueue<Head<T>> heads = new PriorityQueue<>(Math.max(1, runs.size()), byItem);
        Spool<T> out = output == MergeOutput.RUN ? Spool.onDisk(scope, codec) : Spool.inMemory(scope, codec);
        try {
            for (int i = 0; i < runs.size(); i++) {
                Cursor<T> c = Cursor.of(runs.get(i));
                if (c.hasNext()) {
                    heads.add(new Head<>(c.next(), i, c));
                } else {
                    c.close();
                }
            }
            while (!heads.isEmpty()) {
                Head<T> h = heads.poll();
                out.add(h.item());
                if (h.rest().hasNext()) {
                    heads.add(new Head<>(h.rest().next(), h.run(), h.rest()));
                } else {
                    h.rest().close();
                }
            }
        } finally {
            for (Head<T> h : heads) h.rest().close();
            for (Spool<T> run : runs) run.discard();
        }
        if (output == MergeOutput.RUN) {
            out.seal();
        }
        return out;
    }
}
