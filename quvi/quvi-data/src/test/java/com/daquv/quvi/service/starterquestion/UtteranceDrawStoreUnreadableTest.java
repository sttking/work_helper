package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.UniverseConfig;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a stored slot count, harvest window, example list or last-harvest record that cannot be read is
 * unknown, not zero or empty: the store says so instead of returning the "none" value, and only a value that was never
 * stored reads as none.
 *
 * Rule: SQ-C5, SQ-C6
 */
class UtteranceDrawStoreUnreadableTest {

    private final TextStoreService textStore = mock(TextStoreService.class);
    private final UniverseConfigRepository configs = mock(UniverseConfigRepository.class);
    private final UtteranceDrawStore store = new UtteranceDrawStore(textStore, configs);

    private void stored(String field, String body) {
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString())).thenAnswer(inv ->
                field.equals(inv.getArgument(2)) ? body : null);
    }

    @Test
    void anUnreadableSlotCountIsNotZeroSlots() {
        when(configs.findById(7L)).thenReturn(Optional.of(UniverseConfig.builder().universeId(7L)
                .utteranceDrawSimple(UtteranceDrawStore.UNKNOWN_SLOTS)
                .utteranceDrawCompound(UtteranceDrawStore.UNKNOWN_SLOTS).build()));

        assertThatThrownBy(() -> store.slotsOf(7L)).isInstanceOf(UtteranceDrawStore.Unreadable.class);
    }

    @Test
    void anUnreadableScheduleExamplesAndReportAreNotNone() {
        when(configs.findById(7L)).thenReturn(Optional.of(
                UniverseConfig.builder().universeId(7L).utteranceHarvestSchedule("{깨진").build()));
        assertThatThrownBy(() -> store.scheduleOf(7L)).isInstanceOf(UtteranceDrawStore.Unreadable.class);

        stored("utteranceExamples", "[깨진");
        assertThatThrownBy(() -> store.examplesOf(7L)).isInstanceOf(UtteranceDrawStore.Unreadable.class);

        stored("utteranceReport", "{깨진");
        assertThatThrownBy(() -> store.reportOf(7L)).isInstanceOf(UtteranceDrawStore.Unreadable.class);
    }

    @Test
    void aValueNeverStoredStillReadsAsNone() {
        stored("none", null);
        when(configs.findById(7L)).thenReturn(Optional.of(UniverseConfig.builder().universeId(7L).build()));

        assertThat(store.slotsOf(7L)).isEqualTo(UtteranceDrawStore.Slots.NONE);
        assertThat(store.scheduleOf(7L)).isEqualTo(UtteranceDrawStore.Schedule.NONE);
        assertThat(store.examplesOf(7L)).isEmpty();
        assertThat(store.reportOf(7L)).isNull();
    }
}
