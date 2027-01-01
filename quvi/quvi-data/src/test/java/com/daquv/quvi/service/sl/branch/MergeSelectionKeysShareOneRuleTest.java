package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.service.sl.SlVersionDiffService;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 부분 merge 의 선택 키는 한 규칙({@code entryKeyOf})으로 만든다. 소스를 든 항목은 {@code entryKey} 가 비어 있어도 소스까지 든
 * 키를 갖고, 그 키로 의존 확장이 항목을 찾는다 — 키 규칙이 곳곳에 따로 있으면 소스 둘의 동명 항목이 한 키로 뭉치거나 선택이 조용히 어긋난다.
 */
class MergeSelectionKeysShareOneRuleTest {

    @Test
    void anEntryWithASourceKeysBySourceEvenWhenItsEntryKeyIsEmpty() {
        DiffEntry withSource = DiffEntry.builder().category(DiffCategory.TABLE).name("orders").sourceId(5L)
                .status(DiffStatus.ADDED).build();
        DiffEntry withoutSource = DiffEntry.builder().category(DiffCategory.TABLE).name("orders")
                .status(DiffStatus.ADDED).build();

        assertThat(SlMergeCheckService.entryKeyOf(withSource)).isEqualTo(SlVersionDiffService.buildEntryKey(withSource, false))
                .isNotEqualTo(SlMergeCheckService.entryKeyOf(withoutSource));
        assertThat(SlMergeCheckService.entryKeyOf(withoutSource)).isEqualTo("table:orders");
    }

    @Test
    void anExplicitEntryKeyWins() {
        DiffEntry keyed = DiffEntry.builder().category(DiffCategory.TABLE).name("orders").entryKey("custom-key")
                .status(DiffStatus.ADDED).build();

        assertThat(SlMergeCheckService.entryKeyOf(keyed)).isEqualTo("custom-key");
    }
}
