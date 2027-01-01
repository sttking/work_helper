package com.daquv.quvi.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — JPA {@code IN (...)} 인자는 어떤 크기의 입력이 와도 한 쿼리당
 *          {@link InListChunks#SIZE} 개를 넘지 않는다 (Oracle ORA-01795 는 1000 초과에서 터진다).
 *          그리고 청킹이 결과를 잃거나 순서를 바꾸지 않는다 — 호출자는 한 번 조회한 것과 같은
 *          리스트를 받는다.
 *          본 property 가 깨지면 columnHint 가 1000개를 넘는 Oracle 배포에서 Code Mapping 로드·
 *          version 복사가 상시 실패한다. (CLAUDE.md `Testing > Test purpose`)
 */
class InListChunksTest {

    @Test
    @DisplayName("1001개 입력은 SIZE 이하 청크로 나뉘어 호출되고 결과는 입력 순서대로 합쳐진다")
    void splitsAboveOracleLimitAndPreservesOrder() {
        List<Integer> keys = IntStream.rangeClosed(1, 1001).boxed().toList();
        List<List<Integer>> calls = new ArrayList<>();

        List<Integer> result = InListChunks.query(keys, chunk -> {
            calls.add(chunk);
            return chunk.stream().map(k -> k * 10).toList();
        });

        assertThat(calls).allSatisfy(c -> assertThat(c.size()).isBetween(1, InListChunks.SIZE));
        assertThat(calls.stream().mapToInt(List::size).sum()).isEqualTo(1001);
        assertThat(result).hasSize(1001);
        assertThat(result.get(0)).isEqualTo(10);
        assertThat(result.get(1000)).isEqualTo(10010);
        assertThat(result).isSorted();
    }

    @Test
    @DisplayName("SIZE 이하 입력은 한 번만 호출된다 — 소형 매핑에 오버헤드 없음")
    void smallInputIsSingleCall() {
        List<List<Long>> calls = new ArrayList<>();

        InListChunks.query(List.of(1L, 2L, 3L), chunk -> {
            calls.add(chunk);
            return List.of();
        });

        assertThat(calls).hasSize(1);
        assertThat(calls.get(0)).containsExactly(1L, 2L, 3L);
    }

    @Test
    @DisplayName("split 은 부수효과용 청크도 같은 상한으로 자르고 입력 순서를 지킨다 — 빈 입력은 청크 없음")
    void splitKeepsTheSameBound() {
        List<Integer> keys = IntStream.rangeClosed(1, 1001).boxed().toList();

        List<List<Integer>> chunks = InListChunks.split(keys);

        assertThat(chunks).allSatisfy(c -> assertThat(c.size()).isBetween(1, InListChunks.SIZE));
        assertThat(chunks.stream().flatMap(List::stream).toList()).isEqualTo(keys);
        assertThat(InListChunks.split(List.of())).isEmpty();
        assertThat(InListChunks.split(null)).isEmpty();
    }

    @Test
    @DisplayName("빈 입력은 쿼리를 부르지 않는다 — 빈 IN () 은 DBMS 마다 다르게 실패한다")
    void emptyInputSkipsQuery() {
        List<Object> result = InListChunks.query(List.of(), chunk -> {
            throw new AssertionError("must not be called");
        });

        assertThat(result).isEmpty();
    }
}
