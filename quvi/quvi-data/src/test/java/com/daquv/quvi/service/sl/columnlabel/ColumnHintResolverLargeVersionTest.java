package com.daquv.quvi.service.sl.columnlabel;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.LongStream;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.util.InListChunks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — Semantic Table 이 1000개를 넘는 Version 에서도 semantic column 을 묻는 IN 인자는
 * {@link InListChunks#SIZE} 를 넘지 않고, 청크로 나눠 물어도 Column Hint 입력 후보는 Version 전체의 semantic column
 * name asc 순서다. Oracle 은 1000개를 넘는 IN 에서 실패하고, bundle build 는 그 실패를 사용자 요청까지 올린다.
 *
 * Rule: CM-C11
 */
class ColumnHintResolverLargeVersionTest {

    private static final Long VERSION_ID = 7L;
    private static final int TABLES = 1_100;

    @Test
    void Semantic_Table_이_1000개를_넘어도_IN_한도_안에서_묻고_후보는_Version_전체_name_순서다() {
        List<SemanticTable> tables = new ArrayList<>();
        LongStream.rangeClosed(1, TABLES).forEach(id -> {
            SemanticTable t = mock(SemanticTable.class);
            when(t.getTableId()).thenReturn(id);
            tables.add(t);
        });
        SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(tables);

        // 첫 청크의 table 1 은 "지점명_나"(br_nm_b) 를, 마지막 청크의 table 1100 은 "지점명_가"(br_nm_a) 를 싣는다.
        List<Integer> askedSizes = new ArrayList<>();
        SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
        when(columnRepository.findByVersionIdAndTableIdInOrderByNameAsc(eq(VERSION_ID), any())).thenAnswer(call -> {
            Collection<?> ids = call.getArgument(1);
            askedSizes.add(ids.size());
            List<SemanticColumn> rows = new ArrayList<>();
            if (ids.contains(1L)) {
                rows.add(SemanticColumn.builder().versionId(VERSION_ID).tableId(1L).name("지점명_나").column("br_nm_b").build());
            }
            if (ids.contains((long) TABLES)) {
                rows.add(SemanticColumn.builder().versionId(VERSION_ID).tableId((long) TABLES).name("지점명_가").column("br_nm_a").build());
            }
            return rows;
        });
        ColumnHintResolver resolver = new ColumnHintResolver(tableRepository, columnRepository);

        assertThat(resolver.buildAnchorColumns(VERSION_ID)).containsExactlyInAnyOrder("br_nm_a", "br_nm_b");
        assertThat(resolver.listCandidateColumns(VERSION_ID)).containsExactly("br_nm_a", "br_nm_b");
        assertThat(askedSizes).allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(InListChunks.SIZE));
        assertThat(askedSizes.stream().mapToInt(Integer::intValue).sum()).isEqualTo(TABLES * 2);
    }
}
