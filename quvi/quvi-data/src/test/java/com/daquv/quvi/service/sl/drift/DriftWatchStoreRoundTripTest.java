package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: boundary — Drift Watch 의 두 칸이 text_store 를 거쳐 그대로 돌아온다. 저장소는 깨진 값을 빈 값으로 읽으므로, 직렬화가
 * 어긋나면 예외 없이 설정은 꺼짐으로·표시는 빈 목록으로 돌아와 "켜 뒀는데 아무것도 안 잡힌다" 로만 보인다.
 */
class DriftWatchStoreRoundTripTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_071L;

    @Autowired private DriftWatchStore store;
    @Autowired private TextStoreService textStoreService;

    @Test
    void noRow_isOff() {
        assertThat(store.settings(UNIVERSE).enabled()).isFalse();
        assertThat(store.enabledUniverses()).doesNotContainKey(UNIVERSE);
    }

    @Test
    void settingsAndState_roundTrip() {
        LocalDateTime at = LocalDateTime.of(2026, 11, 6, 3, 0);
        store.saveSettings(UNIVERSE, new DriftWatchSettings(true, List.of(52L)));

        DriftWatchState state = new DriftWatchState();
        state.setLastRunAt(at);
        state.getReads().put(51L, new DriftRead(at, DriftReadResult.FAILED, 0, "denied"));
        DriftFlag f = new DriftFlag();
        f.setKey(DriftFlag.keyOf(DriftKind.COMMENT_CHANGED, 51L, "HR", "EMP", "GRADE_CD"));
        f.setKind(DriftKind.COMMENT_CHANGED);
        f.setUniverseSourceId(51L);
        f.setStatus(DriftStatus.OPEN);
        f.setStreak(1);
        f.setFirstSeenAt(at);
        f.setRecordedComment("grade 01-05");
        state.getFlags().add(f);
        store.saveState(UNIVERSE, state);

        assertThat(store.settings(UNIVERSE).reads(51L)).isTrue();
        assertThat(store.settings(UNIVERSE).reads(52L)).isFalse();
        assertThat(store.enabledUniverses()).containsKey(UNIVERSE);
        DriftWatchState back = store.state(UNIVERSE);
        assertThat(back.getLastRunAt()).isEqualTo(at);
        assertThat(back.getReads().get(51L).getResult()).isEqualTo(DriftReadResult.FAILED);
        assertThat(back.getFlags()).singleElement().satisfies(b -> {
            assertThat(b.getKind()).isEqualTo(DriftKind.COMMENT_CHANGED);
            assertThat(b.getRecordedComment()).isEqualTo("grade 01-05");
            assertThat(b.getFirstSeenAt()).isEqualTo(at);
        });
    }

    // 회전 배포 중 옛 instance 가 새 instance 의 DriftKind 를 읽는 자리 — 화면은 빈 값으로 서고, 고쳐 쓰는 길은 멈춘다.
    @Test
    void anUnparsableValue_isEmptyOnTheScreen_butRefusesARewrite() {
        String id = String.valueOf(UNIVERSE);
        textStoreService.write(TextStoreEntityType.SL_DRIFT_WATCH, id, DriftWatchStore.FIELD_STATE,
                "{\"flags\":[{\"key\":\"k\",\"kind\":\"NOT_YET_KNOWN\"}]}");

        assertThat(store.state(UNIVERSE).getFlags()).isEmpty();
        assertThatThrownBy(() -> store.stateToRewrite(UNIVERSE)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void noRow_isEmptyForARewrite() {
        assertThat(store.stateToRewrite(UNIVERSE).getFlags()).isEmpty();
    }
}
