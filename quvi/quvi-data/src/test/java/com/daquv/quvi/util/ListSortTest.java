package com.daquv.quvi.util;

import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 목록의 {@code sort=열,방향} 은 허용 표의 키를 고를 뿐 질의에 들어가지 않는다. 표에 없는 열·방향,
 * 빈 값, 모양이 아닌 값은 모두 그 목록의 기본 정렬 하나로 읽힌다. 고른 열이 같은 행끼리는 tie-breaker 가 같은 방향으로
 * 순서를 정하고, 비어 있을 수 있는 열의 NULL 은 방향과 무관하게 끝에 선다.
 */
class ListSortTest {

    private static final ListSort<ListSort.Property> SORT = ListSort.of("time", Sort.Direction.DESC, Map.of(
            "time", ListSort.Property.of("loggedAt"),
            "target", ListSort.Property.nullable("target"),
            "name", ListSort.Property.of("name", "code")));

    @Test
    void 표에_없는_열과_방향과_모양이_아닌_값은_기본_정렬이다() {
        for (String raw : Arrays.asList(null, "", ",", "time", "time,", ",desc", "time,up", "loggedAt,asc",
                "actor,desc", "time;DROP TABLE x,asc", "time,desc;DROP TABLE x", " , ")) {
            ListSort.Resolved<ListSort.Property> resolved = SORT.resolve(raw);
            assertThat(resolved.isDefault()).as(String.valueOf(raw)).isTrue();
            assertThat(resolved.param()).isEqualTo("time,desc");
        }
    }

    @Test
    void 아는_열과_방향은_대소문자와_공백을_가리지_않고_정규화된_값으로_되비친다() {
        ListSort.Resolved<ListSort.Property> resolved = SORT.resolve(" target , ASC ");

        assertThat(resolved.isDefault()).isFalse();
        assertThat(resolved.param()).isEqualTo("target,asc");
        // 기본과 같은 값을 명시해도 기본 정렬이다 — 기본 정렬이 열 하나로 표현되지 않는 목록이 제 질의를 고른다.
        assertThat(SORT.resolve("time,DESC").isDefault()).isTrue();
    }

    @Test
    void 질의에_들어가는_것은_표에_적힌_속성뿐이다() {
        String injected = "name,asc) OR 1=1 --";
        String orderBy = ListSort.orderBy(SORT.resolve(injected), "a", "id");

        assertThat(orderBy).isEqualTo(" ORDER BY a.loggedAt DESC, a.id DESC");
        assertThat(ListSort.orderBy(SORT.resolve("name,asc"), "a", "id"))
                .isEqualTo(" ORDER BY a.name ASC, a.code ASC, a.id ASC");
        assertThat(ListSort.orderBy(SORT.resolve("target,desc"), "a", "id"))
                .isEqualTo(" ORDER BY a.target DESC NULLS LAST, a.id DESC");
    }

    @Test
    void Spring_정렬에도_tie_breaker_가_같은_방향으로_붙고_NULL_은_끝이다() {
        Sort sort = ListSort.toSort(SORT.resolve("target,asc"), "id");

        assertThat(sort.toList()).extracting(Sort.Order::getProperty).containsExactly("target", "id");
        assertThat(sort.toList()).allSatisfy(o -> assertThat(o.getDirection()).isEqualTo(Sort.Direction.ASC));
        assertThat(sort.getOrderFor("target").getNullHandling()).isEqualTo(Sort.NullHandling.NULLS_LAST);
        // tie-breaker 가 이미 정렬 열이면 두 번 걸지 않는다.
        ListSort<ListSort.Property> byId = ListSort.of("id", Sort.Direction.DESC,
                Map.of("id", ListSort.Property.of("id")));
        assertThat(ListSort.toSort(byId.defaults(), "id").toList()).hasSize(1);
    }

    @Test
    void 메모리_정렬은_NULL_을_두_방향_모두_끝에_두고_같은_값은_tie_breaker_로_가른다() {
        record Row(String id, String actor) {}
        ListSort<Function<Row, Comparable<?>>> memory = ListSort.of("id", Sort.Direction.DESC, Map.of(
                "id", Row::id,
                "actor", Row::actor));
        List<Row> rows = new ArrayList<>(List.of(
                new Row("e1", "kim"), new Row("e2", null), new Row("e3", "lee"), new Row("e4", "kim")));

        rows.sort(ListSort.comparator(memory.resolve("actor,asc"), Row::id));
        assertThat(rows).extracting(Row::id).containsExactly("e1", "e4", "e3", "e2");

        rows.sort(ListSort.comparator(memory.resolve("actor,desc"), Row::id));
        assertThat(rows).extracting(Row::id).containsExactly("e3", "e4", "e1", "e2");
    }
}
