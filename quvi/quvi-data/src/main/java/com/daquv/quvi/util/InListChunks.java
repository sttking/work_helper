package com.daquv.quvi.util;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;

/**
 * JPA 파생 쿼리의 {@code IN (...)} 인자를 청크로 잘라 호출하고 결과를 이어 붙인다.
 *
 * <p>Oracle 은 IN expression 이 1000개를 넘으면 ORA-01795 로 실패한다. 벤더 분기 없이 모든
 * DBMS 에서 같은 동작을 유지하려고 청크 크기를 그 아래로 고정한다(CLAUDE.md: 벤더 종속 금지).
 *
 * <p>함정: 여기를 우회해 {@code findByXxxIn}·{@code findAllById} 류에 리스트를 통째로 넘기면
 * 대형 매핑에서 Oracle 이 터진다. 매핑 수 1000 초과는 실제 운영 규모에서 나온다.
 */
public final class InListChunks {

    /** IN 리스트 청크 크기 — Oracle 의 IN expression 1000개 제한 아래로. */
    public static final int SIZE = 500;

    private InListChunks() {
    }

    /**
     * {@code keys} 를 {@link #SIZE} 개씩 잘라 {@code query} 를 호출하고 결과를 입력 순서대로 합친다.
     * 빈 입력이면 {@code query} 를 부르지 않고 빈 리스트를 돌려준다.
     */
    public static <K, V> List<V> query(Collection<K> keys, Function<List<K>, List<V>> query) {
        List<V> result = new ArrayList<>();
        for (List<K> chunk : split(keys)) {
            result.addAll(query.apply(chunk));
        }
        return result;
    }

    /**
     * 청크마다 결과를 모으지 않고 부수효과(일괄 삭제·갱신)를 낼 때 — {@code keys} 를 {@link #SIZE} 개씩 입력 순서대로
     * 자른다. 빈 입력이면 빈 리스트.
     */
    public static <K> List<List<K>> split(Collection<K> keys) {
        if (keys == null || keys.isEmpty()) {
            return new ArrayList<>();
        }
        List<K> all = new ArrayList<>(keys);
        List<List<K>> chunks = new ArrayList<>((all.size() + SIZE - 1) / SIZE);
        for (int i = 0; i < all.size(); i += SIZE) {
            chunks.add(new ArrayList<>(all.subList(i, Math.min(i + SIZE, all.size()))));
        }
        return chunks;
    }
}
