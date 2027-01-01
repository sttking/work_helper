package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.drift.DriftFlag;
import com.daquv.quvi.service.sl.drift.DriftKind;
import com.daquv.quvi.service.sl.drift.DriftStatus;
import com.daquv.quvi.service.sl.drift.DriftWatchService;
import com.daquv.quvi.service.sl.drift.DriftWatchSettings;
import com.daquv.quvi.service.sl.drift.DriftWatchState;
import com.daquv.quvi.service.sl.drift.DriftWatchStore;

/**
 * Purpose: invariant — nothing hides an open Drift. A Drift a deployment ignored before Ignore was removed is listed as
 * open again after the upgrade, its first-seen time and streak kept, and the retired ignore field leaves no row behind.
 *
 * Rule: SL-I68, DL-C2
 */
class RetiredDriftIgnorePurgeTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_072L;
    private static final LocalDateTime FIRST_SEEN = LocalDateTime.of(2026, 11, 20, 3, 0);

    @Autowired private RetiredDriftIgnorePurge purge;
    @Autowired private DriftWatchStore store;
    @Autowired private DriftWatchService service;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;

    @BeforeEach
    void forgetEarlierRuns() {
        startupCorrections.deleteById(RetiredDriftIgnorePurge.MARKER);
    }

    @Test
    void aDriftIgnoredBeforeTheUpgradeIsOpenAgain() {
        store.saveSettings(UNIVERSE, new DriftWatchSettings(true, List.of()));
        DriftFlag f = new DriftFlag();
        f.setKey("COMMENT_CHANGED|51|hr|emp|grade_cd");
        f.setKind(DriftKind.COMMENT_CHANGED);
        f.setUniverseSourceId(51L);
        f.setStatus(DriftStatus.OPEN);
        f.setStreak(3);
        f.setFirstSeenAt(FIRST_SEEN);
        DriftWatchState state = new DriftWatchState();
        state.getFlags().add(f);
        store.saveState(UNIVERSE, state);
        // 옛 배포가 쓴 모양 그대로 — key → 무시할 때의 firstSeenAt.
        textStoreService.write(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(UNIVERSE),
                RetiredDriftIgnorePurge.FIELD, "{\"" + f.getKey() + "\":\"2026-11-20T03:00:00\"}");

        purge.run(null);

        assertThat(textStoreService.read(TextStoreEntityType.SL_DRIFT_WATCH, String.valueOf(UNIVERSE),
                RetiredDriftIgnorePurge.FIELD)).isNull();
        assertThat(startupCorrections.existsById(RetiredDriftIgnorePurge.MARKER)).isTrue();
        Map<String, Object> view = service.view(UNIVERSE);
        assertThat(view.get("openCount")).isEqualTo(1);
        assertThat(store.state(UNIVERSE).getFlags()).singleElement().satisfies(back -> {
            assertThat(back.getStatus()).isEqualTo(DriftStatus.OPEN);
            assertThat(back.getStreak()).isEqualTo(3);
            assertThat(back.getFirstSeenAt()).isEqualTo(FIRST_SEEN);
        });
    }
}
