package com.daquv.quvi.util;

import org.springframework.data.domain.Sort;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;

/**
 * 목록 API 의 {@code sort=열,방향} — 공개 열 이름을 목록마다의 허용 표로만 정렬 대상에 잇는다.
 *
 * <p>invariant: 요청 값은 표의 키를 고르는 데만 쓰이고 질의 문장에 들어가지 않는다 — 문장에 들어가는 것은 늘 표에 적힌
 * 값이다. 표에 없는 열, {@code asc}·{@code desc} 가 아닌 방향, 빈 값은 모두 그 목록의 기본 정렬 하나로 읽는다(옛 링크나
 * 손으로 친 주소가 목록을 깨지 않게).
 *
 * <p>정렬 열이 같은 행끼리는 tie-breaker 가 같은 방향으로 순서를 못박는다 — 없으면 쪽 경계에서 행이 겹치거나 빠진다.
 *
 * @param <C> 열이 가리키는 정렬 대상 — JPA 목록은 {@link Property}, 메모리 목록은 key 추출 함수
 */
public final class ListSort<C> {

    private final Map<String, C> columns;
    private final Resolved<C> defaults;

    private ListSort(Map<String, C> columns, Resolved<C> defaults) {
        this.columns = columns;
        this.defaults = defaults;
    }

    public static <C> ListSort<C> of(String defaultKey, Sort.Direction defaultDirection, Map<String, C> columns) {
        C column = columns.get(defaultKey);
        if (column == null) {
            throw new IllegalArgumentException("기본 정렬 열이 허용 표에 없다: " + defaultKey);
        }
        return new ListSort<>(Map.copyOf(columns), new Resolved<>(defaultKey, defaultDirection, column, true));
    }

    /** {@code raw} 는 요청에 실려 온 그대로다 — null·빈 값 허용. */
    public Resolved<C> resolve(String raw) {
        if (raw == null) {
            return defaults;
        }
        int comma = raw.indexOf(',');
        if (comma < 0) {
            return defaults;
        }
        String key = raw.substring(0, comma).trim();
        Sort.Direction direction = direction(raw.substring(comma + 1).trim());
        C column = columns.get(key);
        if (column == null || direction == null) {
            return defaults;
        }
        boolean isDefault = key.equals(defaults.key()) && direction == defaults.direction();
        return isDefault ? defaults : new Resolved<>(key, direction, column, false);
    }

    public Resolved<C> defaults() {
        return defaults;
    }

    public Set<String> keys() {
        return columns.keySet();
    }

    private static Sort.Direction direction(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "asc" -> Sort.Direction.ASC;
            case "desc" -> Sort.Direction.DESC;
            default -> null;
        };
    }

    /** @param isDefault 그 목록의 기본 정렬과 같은가 — 기본 정렬이 열 하나로 표현되지 않는 목록이 제 질의를 고르는 자리 */
    public record Resolved<C>(String key, Sort.Direction direction, C column, boolean isDefault) {

        /** 요청에 다시 실을 모양 — 응답이 되비추는 값이다. */
        public String param() {
            return key + "," + direction.name().toLowerCase(Locale.ROOT);
        }

        public boolean ascending() {
            return direction.isAscending();
        }
    }

    /**
     * 정렬 대상 entity 속성 — 앞의 것이 먼저 걸린다. {@code nullable} 이면 방향과 무관하게 NULL 이 끝에 선다 — NULL 의
     * 기본 자리는 DBMS 마다 다르다.
     */
    public record Property(List<String> paths, boolean nullable) {

        public static Property of(String... paths) {
            return new Property(List.of(paths), false);
        }

        public static Property nullable(String path) {
            return new Property(List.of(path), true);
        }
    }

    /**
     * JPQL 의 {@code " ORDER BY ..."} 절.
     *
     * @param tieBreaker alias 없는 속성 경로 — 행마다 값이 다른 것(보통 id)
     */
    public static String orderBy(Resolved<Property> sort, String alias, String tieBreaker) {
        String direction = sort.ascending() ? " ASC" : " DESC";
        String nulls = sort.column().nullable() ? " NULLS LAST" : "";
        StringJoiner out = new StringJoiner(", ", " ORDER BY ", "");
        for (String path : sort.column().paths()) {
            out.add(alias + "." + path + direction + nulls);
        }
        if (!sort.column().paths().contains(tieBreaker)) {
            out.add(alias + "." + tieBreaker + direction);
        }
        return out.toString();
    }

    /**
     * 함정: nullable 열은 NULLS LAST 를 싣는데, Spring Data 는 그것을 문자열 JPQL({@code @Query})에서만 받고 파생 질의
     * ({@code findBy...}·{@code findAll})에서는 {@code UnsupportedOperationException} 으로 거절한다 — 파생 질의로 읽는
     * 목록의 표에는 nullable 열을 넣지 않는다.
     */
    public static Sort toSort(Resolved<Property> sort, String tieBreaker) {
        List<Sort.Order> orders = new ArrayList<>();
        for (String path : sort.column().paths()) {
            Sort.Order order = new Sort.Order(sort.direction(), path);
            orders.add(sort.column().nullable() ? order.nullsLast() : order);
        }
        if (!sort.column().paths().contains(tieBreaker)) {
            orders.add(new Sort.Order(sort.direction(), tieBreaker));
        }
        return Sort.by(orders);
    }

    /** 메모리 목록의 정렬 — NULL 은 방향과 무관하게 끝에 선다. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static <T> Comparator<T> comparator(Resolved<Function<T, Comparable<?>>> sort,
                                               Function<T, Comparable<?>> tieBreaker) {
        Comparator<Comparable> direction = sort.ascending()
                ? Comparator.<Comparable>naturalOrder() : Comparator.<Comparable>reverseOrder();
        Comparator<Comparable> values = Comparator.nullsLast(direction);
        Function<T, Comparable> column = (Function) sort.column();
        Function<T, Comparable> tie = (Function) tieBreaker;
        return Comparator.comparing(column, values).thenComparing(tie, values);
    }
}
