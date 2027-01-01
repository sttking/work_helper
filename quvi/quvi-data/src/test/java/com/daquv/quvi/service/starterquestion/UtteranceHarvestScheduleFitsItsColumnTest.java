package com.daquv.quvi.service.starterquestion;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.fixture.UniverseConfigRows;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Schedule;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Window;

/**
 * Purpose: invariant — 수확 시간은 Universe 설정 행의 한 칸(UTF-8 byte) 안에서만 저장된다. 시간대를 상한({@link
 * UtteranceDrawStore#MAX_WINDOWS})까지 가장 넓은 꼴(모든 요일·하루 전체)로 채워도 칸에 들어 그대로 읽히고, 칸을 넘는 값은 저장 전에
 * "너무 깁니다" 로 거절되어 아무것도 쓰이지 않는다 — H2 는 글자 수로 재므로 이 검사가 없으면 여기서는 저장되고 byte 로 재는 DBMS
 * 에서만 DB 오류로 깨진다.
 *
 * Rule: DL-I20
 */
class UtteranceHarvestScheduleFitsItsColumnTest {

    private final UtteranceDrawStore store = new UtteranceDrawStore(mock(TextStoreService.class),
            UniverseConfigRows.inMemory(new HashMap<>()));

    @Test
    void theWidestScheduleUnderTheCapFitsAndReadsBack() {
        List<Window> windows = new ArrayList<>();
        for (int i = 0; i < UtteranceDrawStore.MAX_WINDOWS; i++) {
            windows.add(new Window(Set.of(1, 2, 3, 4, 5, 6, 7), "00:00", "24:00"));
        }
        Schedule widest = new Schedule(windows, 720, 100);

        store.saveSchedule(7L, widest);

        assertThat(store.scheduleOf(7L)).isEqualTo(widest);
    }

    @Test
    void aScheduleOverTheColumnIsRefusedBeforeTheWrite() {
        Schedule tooLong = new Schedule(List.of(new Window(Set.of(1),
                "09:00" + "0".repeat(UtteranceDrawStore.MAX_SCHEDULE_JSON_BYTES), "18:00")), 24, 10);

        assertThatThrownBy(() -> store.saveSchedule(7L, tooLong))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getExceptionMessage()).isEqualTo(ExceptionMessage.INVALID_INPUT);
                    assertThat(e.getMessage()).contains("너무 깁니다").doesNotContain("byte");
                });
        assertThat(store.scheduleOf(7L)).isEqualTo(Schedule.NONE);
    }
}
