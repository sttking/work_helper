package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.universe.UniverseSourceViewService;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.TableSourceCommentHelper;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Drift Watch 의 표시는 사라짐을 두 번 연속 봐야 열리고, 판정하지 못한 읽기는 있던 표시를 건드리지 않으며,
 * 다시 보이지 않으면 풀린다. 한 번의 권한 회수나 실패가 목록을 채우거나 비우면 사람은 목록을 믿지 않게 된다. 스위치를 켠
 * DB Source 는 그 뒤 첫 바퀴가 끝날 때까지 읽는 중으로 보인다.
 *
 * Rule: SL-I67, SL-I68, SL-C13
 */
class DriftWatchServiceTest {

    private static final long UNIVERSE = 7L;
    private static final long USID = 51L;
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 1, 3, 0);

    private final DriftDetector detector = mock(DriftDetector.class);
    private final InMemoryStore store = new InMemoryStore();
    private DriftWatchService service;

    @BeforeEach
    void setUp() {
        SlVersionQueryService versions = mock(SlVersionQueryService.class);
        LayerVersion main = LayerVersion.builder().build();
        ReflectionTestUtils.setField(main, "versionId", 100L);
        when(versions.findMainVersion(UNIVERSE)).thenReturn(Optional.of(main));
        UniverseRepository universes = mock(UniverseRepository.class);
        when(universes.findById(UNIVERSE)).thenReturn(Optional.of(Universe.builder().name("u").build()));
        UniverseSourceViewService sources = mock(UniverseSourceViewService.class);
        when(sources.dbSourcesOf(UNIVERSE)).thenReturn(List.of(
                UniverseSourceDto.builder().universeSourceId(USID).dbConnectionId(11L).connectionType("JDBC").build()));
        service = new DriftWatchService(store, detector, versions, mock(SemanticTableRepository.class),
                mock(SemanticColumnRepository.class), mock(ColumnDescriptionHelper.class),
                mock(TableSourceCommentHelper.class), sources, universes, event -> { }, 86_400_000L);
        store.saveSettings(UNIVERSE, new DriftWatchSettings(true, List.of()));
    }

    @Test
    void aVanishedColumn_opensOnlyOnTheSecondReadInARow() {
        seeOnNextRead(gone("amount"));
        service.scan(UNIVERSE, T0);
        assertThat(shown()).isEmpty();

        seeOnNextRead(gone("amount"));
        service.scan(UNIVERSE, T0.plusDays(1));
        assertThat(shown()).singleElement().satisfies(item -> {
            assertThat(item.get("status")).isEqualTo("OPEN");
            assertThat(item.get("streak")).isEqualTo(2);
            assertThat(item.get("firstSeenAt")).isEqualTo(T0);
        });
    }

    @Test
    void aMissThatDoesNotRepeat_neverOpens() {
        seeOnNextRead(gone("amount"));
        service.scan(UNIVERSE, T0);
        seeOnNextRead();
        service.scan(UNIVERSE, T0.plusDays(1));

        assertThat(store.state(UNIVERSE).getFlags()).isEmpty();
    }

    @Test
    void aFailedRead_keepsTheFlagsAsTheyAre() {
        openAmount();
        when(detector.observe(any(), any(), any(), any(), any())).thenReturn(DriftDetector.Observation.unjudged(
                new DriftRead(T0.plusDays(2), DriftReadResult.FAILED, 0, "denied")));
        service.scan(UNIVERSE, T0.plusDays(2));

        assertThat(shown()).singleElement().satisfies(item -> assertThat(item.get("status")).isEqualTo("OPEN"));
    }

    @Test
    void aHeldTable_keepsItsColumnFlags() {
        openAmount();
        DriftFlag tableGone = flag(DriftKind.TABLE_GONE, null);
        when(detector.observe(any(), any(), any(), any(), any())).thenReturn(new DriftDetector.Observation(
                read(), true, List.of(tableGone),
                Map.of(DriftDetector.scopeOf(USID, null, "orders"), Set.of(DriftKind.COLUMN_GONE, DriftKind.COMMENT_CHANGED))));
        service.scan(UNIVERSE, T0.plusDays(2));

        assertThat(store.state(UNIVERSE).getFlags()).extracting(DriftFlag::getKind, DriftFlag::getStatus)
                .contains(tuple(DriftKind.COLUMN_GONE, DriftStatus.OPEN));
    }

    @Test
    void anOpenFlagNoLongerSeen_resolves_andComesBackAsANewFlag() {
        openAmount();
        seeOnNextRead();
        service.scan(UNIVERSE, T0.plusDays(2));
        assertThat(shown()).singleElement().satisfies(item -> assertThat(item.get("status")).isEqualTo("RESOLVED"));

        seeOnNextRead(gone("amount"));
        service.scan(UNIVERSE, T0.plusDays(3));
        assertThat(store.state(UNIVERSE).getFlags()).singleElement().satisfies(f -> {
            assertThat(f.getStatus()).isEqualTo(DriftStatus.PENDING);
            assertThat(f.getFirstSeenAt()).isEqualTo(T0.plusDays(3));
        });
    }

    @Test
    void anUnreadableStoredValue_isNotOverwritten() {
        openAmount();
        store.unreadable = true;

        seeOnNextRead(gone("amount"));
        assertThatThrownBy(() -> service.scan(UNIVERSE, T0.plusDays(2))).isInstanceOf(IllegalStateException.class);

        store.unreadable = false;
        assertThat(store.state(UNIVERSE).getFlags()).singleElement().satisfies(f -> {
            assertThat(f.getStreak()).isEqualTo(2);
            assertThat(f.getFirstSeenAt()).isEqualTo(T0);
        });
    }

    @Test
    void aUniverseThatIsOff_isNotRead() {
        store.saveSettings(UNIVERSE, DriftWatchSettings.OFF);
        service.scan(UNIVERSE, T0);

        assertThat(store.state(UNIVERSE).getLastRunAt()).isNull();
    }

    @Test
    void aSwitchTurnedOn_showsItsDbSourceReading_untilTheNextRunEnds() {
        store.saveSettings(UNIVERSE, DriftWatchSettings.OFF);
        service.saveSettings(UNIVERSE, true, List.of());
        assertThat(sourceRow().get("reading")).isEqualTo(true);

        seeOnNextRead();
        service.scan(UNIVERSE, LocalDateTime.now().plusSeconds(1));
        assertThat(sourceRow().get("reading")).isEqualTo(false);
    }

    @Test
    void aDbSourceLeftOut_isNotShownReading() {
        store.saveSettings(UNIVERSE, DriftWatchSettings.OFF);
        service.saveSettings(UNIVERSE, true, List.of(USID));

        assertThat(sourceRow().get("reading")).isEqualTo(false);
    }

    private void openAmount() {
        seeOnNextRead(gone("amount"));
        service.scan(UNIVERSE, T0);
        seeOnNextRead(gone("amount"));
        service.scan(UNIVERSE, T0.plusDays(1));
    }

    private void seeOnNextRead(DriftFlag... flags) {
        List<DriftFlag> fresh = new ArrayList<>();
        for (DriftFlag f : flags) fresh.add(copy(f));
        when(detector.observe(any(), any(), any(), any(), any()))
                .thenReturn(new DriftDetector.Observation(read(), true, fresh, Map.of()));
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> shown() {
        return (List<Map<String, Object>>) service.view(UNIVERSE).get("items");
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> sourceRow() {
        return ((List<Map<String, Object>>) service.view(UNIVERSE).get("sources")).get(0);
    }

    private static DriftRead read() {
        return new DriftRead(T0, DriftReadResult.READ, 3, null);
    }

    private static DriftFlag gone(String column) {
        return flag(DriftKind.COLUMN_GONE, column);
    }

    private static DriftFlag flag(DriftKind kind, String column) {
        DriftFlag f = new DriftFlag();
        f.setKind(kind);
        f.setUniverseSourceId(USID);
        f.setTableName("orders");
        f.setSemanticTableName("orders");
        f.setColumn(column);
        f.setSemanticColumnName(column);
        f.setKey(DriftFlag.keyOf(kind, USID, null, "orders", column));
        return f;
    }

    private static DriftFlag copy(DriftFlag f) {
        return flag(f.getKind(), f.getColumn());
    }

    /** text_store 를 거치지 않는 저장소 — 직렬화를 거친 것처럼 매번 사본을 돌려준다. */
    private static final class InMemoryStore extends DriftWatchStore {
        private final Map<Long, DriftWatchSettings> settings = new HashMap<>();
        private final Map<Long, DriftWatchState> states = new HashMap<>();
        /** 저장소의 값이 읽히지 않는 자리 — 고쳐 쓰는 길의 읽기만 던진다(화면 읽기는 빈 값으로 선다). */
        boolean unreadable;

        InMemoryStore() {
            super(null, null);
        }

        @Override
        public DriftWatchSettings settings(Long universeId) {
            return settings.getOrDefault(universeId, DriftWatchSettings.OFF);
        }

        @Override
        public void saveSettings(Long universeId, DriftWatchSettings s) {
            settings.put(universeId, s);
        }

        @Override
        public DriftWatchState state(Long universeId) {
            DriftWatchState s = states.get(universeId);
            if (s == null) return new DriftWatchState();
            DriftWatchState c = new DriftWatchState();
            c.setLastRunAt(s.getLastRunAt());
            c.setReads(new LinkedHashMap<>(s.getReads()));
            List<DriftFlag> flags = new ArrayList<>();
            for (DriftFlag f : s.getFlags()) {
                DriftFlag d = flag(f.getKind(), f.getColumn());
                d.setStatus(f.getStatus());
                d.setStreak(f.getStreak());
                d.setFirstSeenAt(f.getFirstSeenAt());
                d.setLastSeenAt(f.getLastSeenAt());
                d.setResolvedAt(f.getResolvedAt());
                flags.add(d);
            }
            c.setFlags(flags);
            return c;
        }

        @Override
        public DriftWatchState stateToRewrite(Long universeId) {
            if (unreadable) throw new IllegalStateException("unreadable");
            return state(universeId);
        }

        @Override
        public void saveState(Long universeId, DriftWatchState state) {
            states.put(universeId, state);
        }
    }
}
