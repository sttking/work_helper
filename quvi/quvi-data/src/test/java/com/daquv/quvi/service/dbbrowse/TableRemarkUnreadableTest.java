package com.daquv.quvi.service.dbbrowse;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 저장된 테이블 비고를 읽지 못하면 테이블 목록은 비고 없이 뜨지만, 비고 저장은 거절되어
 * 읽지 못한 다른 테이블의 비고가 지워지지 않는다.
 */
class TableRemarkUnreadableTest {

    private static final String ENTITY_ID = "3:sales";

    private final TextStoreService text = mock(TextStoreService.class);
    private final TableRemarkService service = new TableRemarkService(text, new ObjectMapper());

    @Test
    void anUnreadableStoredMapShowsNoRemarksInTheList() {
        when(text.read(TextStoreEntityType.TABLE_REMARK, ENTITY_ID, "body")).thenReturn("{not json");

        assertThat(service.remarksOf(3L, "sales")).isEmpty();
    }

    @Test
    void savingOverAnUnreadableStoredMapIsRefusedAndLeavesItInPlace() {
        when(text.read(TextStoreEntityType.TABLE_REMARK, ENTITY_ID, "body")).thenReturn("{not json");

        assertThatThrownBy(() -> service.save(3L, "sales", "orders", "주문 원장"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.save(3L, "sales", "orders", ""))
                .isInstanceOf(IllegalStateException.class);

        verify(text, never()).write(any(), anyString(), anyString(), anyString());
        verify(text, never()).deleteByEntity(any(), anyString());
    }
}
