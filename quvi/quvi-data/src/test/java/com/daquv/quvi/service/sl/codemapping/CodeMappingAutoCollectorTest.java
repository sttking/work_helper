package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 자동 수집은 active main 의 매핑만, 수집 한 벌(쿼리·Operator)마다 한 번, 예약 시점이 지났고 그
 * 회차를 이 instance 가 잡았을 때만 돈다. branch 의 시점이 돌면 같은 수집 한 벌이 branch 수만큼 돌고, 수집 한 벌을
 * 두 번 돌리면 같은 값을 두 번 지우고 채운다. 매핑·Universe 하나의 예외는 나머지의 예약을 막지 않는다 — 막으면 매 tick
 * 같은 자리에서 끊겨 뒤쪽은 예약대로 돌지 않는다.
 *
 * Rule: CM-I14, CM-I21
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CodeMappingAutoCollectorTest {

    @Mock private UniverseRepository universeRepository;
    @Mock private SlVersionService slVersionService;
    @Mock private CodeMappingRepository codeMappingRepository;
    @Mock private CodeCollectionRepository codeCollectionRepository;
    @Mock private CodeMappingStatusService statusService;
    @Mock private CodeMappingCollectionService collectionService;

    @InjectMocks private CodeMappingAutoCollector collector;

    private static final Long UNIVERSE_ID = 7L;
    private static final Long MAIN_VERSION_ID = 70L;
    private static final Long COLLECTION_ID = 700L;
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 16, 3, 0, 30);
    private static final LocalDateTime COLLECTED_YESTERDAY = LocalDateTime.of(2026, 10, 15, 3, 0, 5);

    @BeforeEach
    void setUp() {
        Universe universe = Universe.builder().name("u").build();
        ReflectionTestUtils.setField(universe, "universeId", UNIVERSE_ID);
        when(universeRepository.findAll()).thenReturn(List.of(universe));
        when(universeRepository.findById(UNIVERSE_ID)).thenReturn(Optional.of(universe));
        LayerVersion main = LayerVersion.builder().universeId(UNIVERSE_ID).build();
        ReflectionTestUtils.setField(main, "versionId", MAIN_VERSION_ID);
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.of(main));
        when(statusService.ensureCollection(eq(UNIVERSE_ID), anyString())).thenReturn(COLLECTION_ID);
        lastCollected(COLLECTED_YESTERDAY);
        when(codeCollectionRepository.claimAfter(anyLong(), any(), any())).thenReturn(1);
        when(codeCollectionRepository.claimFirst(anyLong(), any())).thenReturn(1);
    }

    private void lastCollected(LocalDateTime at) {
        CodeCollection collection = CodeCollection.builder().id(COLLECTION_ID).universeId(UNIVERSE_ID)
                .queryFingerprint("fp").lastCollectedAt(at).build();
        when(codeCollectionRepository.findById(COLLECTION_ID)).thenReturn(Optional.of(collection));
    }

    private static CodeMapping mapping(long id, String hint, String query, String schedule) {
        CodeMapping m = CodeMapping.builder().columnHint(hint).collectionQuery(query).schedule(schedule)
                .collectionOperatorUserId("op").universeId(UNIVERSE_ID).versionId(MAIN_VERSION_ID).build();
        ReflectionTestUtils.setField(m, "id", id);
        return m;
    }

    private void mainHas(CodeMapping... mappings) {
        when(codeMappingRepository.findByVersionIdOrderByColumnHint(MAIN_VERSION_ID)).thenReturn(List.of(mappings));
    }

    @Test
    @DisplayName("예약 시점이 지난 main 의 매핑은 돈다")
    void dueMappingRuns() {
        mainHas(mapping(1, "A", "SELECT 1 AS name, 1 AS code_value", "0 0 3 * * *"));
        assertThat(collector.runTick(NOW)).isEqualTo(1);
    }

    @Test
    @DisplayName("manual 이거나 수집 쿼리가 없는 매핑은 돌지 않는다")
    void manualOrQuerylessDoesNotRun() {
        mainHas(mapping(1, "A", "SELECT 1 AS name, 1 AS code_value", "manual"),
                mapping(2, "B", null, "0 0 3 * * *"));
        assertThat(collector.runTick(NOW)).isZero();
    }

    @Test
    @DisplayName("예약 시점 전이면 돌지 않는다")
    void notYetDueDoesNotRun() {
        lastCollected(LocalDateTime.of(2026, 10, 16, 3, 0, 5));
        mainHas(mapping(1, "A", "SELECT 1 AS name, 1 AS code_value", "0 0 3 * * *"));
        assertThat(collector.runTick(NOW)).isZero();
    }

    @Test
    @DisplayName("같은 쿼리·Operator 를 든 매핑이 여럿이어도 수집 한 벌은 한 번만 돈다")
    void oneRunPerCollection() {
        mainHas(mapping(1, "A", "SELECT 1 AS name, 1 AS code_value", "0 0 3 * * *"),
                mapping(2, "B", "SELECT 1 AS name, 1 AS code_value", "0 0 3 * * *"));
        assertThat(collector.runTick(NOW)).isEqualTo(1);
    }

    @Test
    @DisplayName("다른 instance 가 그 회차를 먼저 잡았으면 돌지 않는다")
    void lostClaimDoesNotRun() {
        when(codeCollectionRepository.claimAfter(anyLong(), any(), any())).thenReturn(0);
        mainHas(mapping(1, "A", "SELECT 1 AS name, 1 AS code_value", "0 0 3 * * *"));
        assertThat(collector.runTick(NOW)).isZero();
    }

    @Test
    @DisplayName("매핑 하나의 예외가 같은 Universe 의 나머지 매핑을 막지 않는다")
    void failingMappingDoesNotStopOthers() {
        CodeMapping failing = mapping(1, "A", "SELECT 1 AS name, 1 AS code_value", "0 0 3 * * *");
        CodeMapping healthy = mapping(2, "B", "SELECT 2 AS name, 2 AS code_value", "0 0 3 * * *");
        when(statusService.ensureCollection(UNIVERSE_ID, CodeAutoValueStore.fingerprintOf(failing)))
                .thenThrow(new IllegalStateException("unique violation"));
        mainHas(failing, healthy);
        assertThat(collector.runTick(NOW)).isEqualTo(1);
    }

    @Test
    @DisplayName("Universe 하나의 예외가 뒤에 오는 Universe 를 막지 않는다")
    void failingUniverseDoesNotStopOthers() {
        Universe failing = Universe.builder().name("broken").build();
        ReflectionTestUtils.setField(failing, "universeId", 8L);
        Universe healthy = Universe.builder().name("u").build();
        ReflectionTestUtils.setField(healthy, "universeId", UNIVERSE_ID);
        when(universeRepository.findAll()).thenReturn(List.of(failing, healthy));
        when(slVersionService.findMainVersionForUniverse(8L)).thenThrow(new IllegalStateException("db down"));
        mainHas(mapping(1, "A", "SELECT 1 AS name, 1 AS code_value", "0 0 3 * * *"));
        assertThat(collector.runTick(NOW)).isEqualTo(1);
    }

    @Test
    @DisplayName("main 이 없는 Universe 는 건너뛴다 — branch 의 시점은 읽지 않는다")
    void noMainNoRun() {
        when(slVersionService.findMainVersionForUniverse(UNIVERSE_ID)).thenReturn(Optional.empty());
        assertThat(collector.runTick(NOW)).isZero();
    }
}
