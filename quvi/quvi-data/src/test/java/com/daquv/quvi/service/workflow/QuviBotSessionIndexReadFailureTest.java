package com.daquv.quvi.service.workflow;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: incident — 세션 인덱스를 읽다 난 일시 오류가 "빈 인덱스"로 읽혀, 계정 삭제가 본문을 지우지 못한 채 인덱스 행만 지웠다.
 * 읽지 못한 인덱스는 없는 인덱스가 아니다 — 계정 삭제는 멈추고 인덱스 행은 그대로 남는다.
 */
class QuviBotSessionIndexReadFailureTest {

    @Test
    void accountPurgeStopsInsteadOfDroppingTheIndexWhenItCannotBeRead() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.listEntityIdsByPrefix(eq(TextStoreEntityType.QUVIBOT_SESSION_INDEX), anyString()))
                .thenReturn(List.of("op:3"));
        when(textStore.read(eq(TextStoreEntityType.QUVIBOT_SESSION_INDEX), eq("op:3"), anyString()))
                .thenThrow(new IllegalStateException("db down"));
        QuviBotSessionStore store = new QuviBotSessionStore(textStore, mock(SettingService.class), new ObjectMapper(),
                QuviBotSessionStoreFixtures.inMemoryStates());

        assertThatThrownBy(() -> store.purgeForUserDeletion("op")).isInstanceOf(IllegalStateException.class);

        verify(textStore, never()).deleteByEntity(eq(TextStoreEntityType.QUVIBOT_SESSION_INDEX), anyString());
    }
}
