package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Schedule;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Slots;
import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Window;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 발화 뽑기의 칸 수와 수확 시간이 text_store 칸에서 Universe 설정 행의 컬럼으로 옮겨질 때, 업그레이드 전의 칸 수·
 * 칸을 켠 사람·수확 시간이 그대로 읽히고 옛 칸은 지워지며 끝 표시가 선다. 새 코드가 먼저 쓴 값은 덮이지 않고, 끝 표시가 선 뒤에는
 * 다시 읽지 않는다. 읽을 수 없던 칸 수·수확 시간과 칸보다 긴 수확 시간은 옮긴 뒤에도 없는 것(꺼짐)이 아니라 읽을 수 없는 것으로
 * 읽히고, 옮기지 못한 값은 옛 칸에 남는다.
 *
 * Rule: DL-A2, SQ-C6
 */
class UtteranceDrawSettingsColumnsMigrationTest extends BaseIntegrationTest {

    @Autowired private UtteranceDrawSettingsColumnsMigration migration;
    @Autowired private UtteranceDrawStore store;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private EntityManager entityManager;

    private Long universeId;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(UtteranceDrawSettingsColumnsMigration.MARKER_ID);
        universeId = universeRepository.save(Universe.builder().name("utterance-draw-settings").build()).getUniverseId();
    }

    @Test
    void slotsAndScheduleStoredBeforeTheUpgradeReadTheSame() {
        old("utteranceSlots", "{\"simple\":2,\"compound\":1,\"operator\":\"op1\"}");
        old("utteranceSchedule", "{\"windows\":[{\"days\":[1,2],\"from\":\"19:00\",\"to\":\"07:00\"}],"
                + "\"intervalHours\":12,\"maxVerifications\":5}");

        assertThat(migration.migrate()).isEqualTo(2);
        entityManager.flush();
        entityManager.clear();

        assertThat(store.slotsOf(universeId)).isEqualTo(new Slots(2, 1, "op1"));
        assertThat(store.scheduleOf(universeId))
                .isEqualTo(new Schedule(List.of(new Window(Set.of(1, 2), "19:00", "07:00")), 12, 5));
        assertThat(oldExists("utteranceSlots")).isFalse();
        assertThat(oldExists("utteranceSchedule")).isFalse();
        assertThat(startupCorrections.existsById(UtteranceDrawSettingsColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void valuesTheNewCodeAlreadyWroteAreKeptAndAFinishedRunReadsNothing() {
        store.saveSlots(universeId, new Slots(1, 0, "op-new"));
        store.saveSchedule(universeId, new Schedule(List.of(), 6, 3));
        old("utteranceSlots", "{\"simple\":5,\"compound\":5,\"operator\":\"op-old\"}");
        old("utteranceSchedule", "{\"windows\":[],\"intervalHours\":48,\"maxVerifications\":9}");

        migration.run(null);
        assertThat(oldExists("utteranceSlots")).isFalse();
        assertThat(oldExists("utteranceSchedule")).isFalse();
        store.saveSlots(universeId, Slots.NONE);
        old("utteranceSlots", "{\"simple\":3,\"compound\":0,\"operator\":\"op-late\"}");
        migration.run(null);

        assertThat(store.slotsOf(universeId)).isEqualTo(Slots.NONE);
        assertThat(store.scheduleOf(universeId)).isEqualTo(new Schedule(List.of(), 6, 3));
        assertThat(oldExists("utteranceSlots")).isTrue();
    }

    @Test
    void anUnreadableSlotCountAndScheduleStayUnreadableAndTheSlotCountStaysInItsOldCell() {
        old("utteranceSlots", "{깨진");
        old("utteranceSchedule", "{깨진");

        migration.migrate();
        entityManager.flush();
        entityManager.clear();

        assertThatThrownBy(() -> store.slotsOf(universeId)).isInstanceOf(UtteranceDrawStore.Unreadable.class);
        assertThatThrownBy(() -> store.scheduleOf(universeId)).isInstanceOf(UtteranceDrawStore.Unreadable.class);
        assertThat(oldExists("utteranceSlots")).isTrue();
    }

    @Test
    void aScheduleLongerThanTheColumnStaysInItsOldCellAndReadsUnreadable() {
        StringBuilder windows = new StringBuilder();
        for (int i = 0; i < 30; i++) {
            windows.append(i == 0 ? "" : ",").append("{\"days\":[1,2,3,4,5,6,7],\"from\":\"00:00\",\"to\":\"24:00\"}");
        }
        old("utteranceSchedule", "{\"windows\":[" + windows + "],\"intervalHours\":24,\"maxVerifications\":10}");

        assertThat(migration.migrate()).isZero();
        entityManager.flush();
        entityManager.clear();

        assertThatThrownBy(() -> store.scheduleOf(universeId)).isInstanceOf(UtteranceDrawStore.Unreadable.class);
        assertThat(oldExists("utteranceSchedule")).isTrue();
    }

    private void old(String field, String value) {
        textStoreService.write(TextStoreEntityType.STARTER_QUESTION_DRAW, String.valueOf(universeId), field, value);
    }

    private boolean oldExists(String field) {
        return textStoreService.exists(TextStoreEntityType.STARTER_QUESTION_DRAW, String.valueOf(universeId), field);
    }
}
