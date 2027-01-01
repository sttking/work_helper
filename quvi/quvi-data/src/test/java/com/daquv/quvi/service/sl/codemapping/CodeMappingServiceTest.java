package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeAutoValue;
import com.daquv.quvi.entity.CodeCollection;
import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.CodeAutoValueQueryRepository;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.columnlabel.ColumnHintResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — forward/reverse map 은 <b>그 version 의</b> mapping·수기 값과, version 들이 함께 쓰는 수집
 * 값을 합쳐 만든다. 같은 이름이면 수기 값이 수집 값을 가린다 — 수집 값은 지워지지 않은 채로.
 *
 * <p>잠그는 것: (1) branch 는 자기 행을 읽고 main 의 행을 읽지 않는다, (2) 수기 값이 같은 이름의 수집 값을
 * 가린다, (3) 가려지지 않은 수집 값은 보인다, (4) Version 이 없으면 명시 오류로 끝나고 cache 에 남지 않는다 — 빈 맵으로
 * 접히면 "등록된 Code Mapping 없음" 과 구별되지 않아 치환·라벨이 조용히 빠진다, (5) 동의어의 reverse
 * 라벨은 더 긴 이름으로 결정적, (6) null versionId → IAE, (7) SL column 으로 해석되지 않는 columnHint 는
 * (대소문자만 달라도) 어느 키로도 실리지 않는다, (8) 조합 mapping 은 columnHint 가 SL column 이 아니어도 실린다,
 * (9) Semantic Layer 조회가 실패하면 bundle 조립이 실패로 끝나고 그 결과가 cache 에 남지 않는다 — 빈 해석으로 접히면
 * 단일 column mapping 이 전부 빠진 bundle 이 그 version 에 굳는다, (10) evict 와 lazy 빌드가 겹쳐도, 어느 cache 가
 * 먼저 다시 빌드되든 cache 에 남은 version 은 항상 Universe sweep 으로 닿는다 — 못 닿으면 수집이 바뀐 뒤에도 옛 수집
 * 값이 그 version 에 남는다,
 * (11) 돌려준 forward/reverse 사전은 안쪽 맵까지 고칠 수 없다 — 요청끼리 공유하는 cache 라 한 호출자의 수정이 다른
 * 요청의 치환·라벨에 번진다.
 *
 * Rule: CM-A10, CM-A11, CM-A14, CM-A15, CM-C1, CM-C4, CM-I1, CM-I4, CM-I8
 */
@ExtendWith(MockitoExtension.class)
class CodeMappingServiceTest {

    @Mock private CodeMappingRepository codeMappingRepository;
    @Mock private CodeValueRepository codeValueRepository;
    @Mock private CodeCollectionRepository codeCollectionRepository;
    @Mock private CodeAutoValueRepository codeAutoValueRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private ColumnHintResolver columnHintResolver;

    private CodeMappingService codeMappingService;

    private static final Long UNIVERSE_ID = 1L;
    private static final Long MAIN_VERSION_ID = 10L;
    private static final Long BRANCH_VERSION_ID = 20L;
    private static final Long MAIN_MAPPING_ID = 200L;
    private static final Long BRANCH_MAPPING_ID = 201L;
    private static final String COLUMN_HINT_STATUS = "status";
    private static final String QUERY = "SELECT name, code_value FROM t_status";
    private static final String OPERATOR = "op";

    @BeforeEach
    void setUp() {
        CodeAutoValueStore store = new CodeAutoValueStore(
                codeValueRepository, codeCollectionRepository, codeAutoValueRepository,
                mock(CodeAutoValueQueryRepository.class), mock(CodeCollectionLog.class));
        codeMappingService = new CodeMappingService(codeMappingRepository, store,
                mock(UniverseService.class), layerVersionRepository, mock(SlVersionService.class), columnHintResolver,
                mock(PlatformTransactionManager.class));
        // SL 은 COLUMN_HINT_STATUS 한 column 만 싣는다 — 해석·재키잉은 실제 로직 그대로.
        lenient().when(columnHintResolver.buildAnchorColumns(any())).thenReturn(Set.of(COLUMN_HINT_STATUS));
        lenient().when(columnHintResolver.resolveColumnHintsToColumns(any(), any())).thenCallRealMethod();
        lenient().when(columnHintResolver.rekeyByColumn(any(), any())).thenCallRealMethod();
    }

    private CodeMapping mapping(Long id, Long versionId, String query) {
        return mapping(id, versionId, query, COLUMN_HINT_STATUS);
    }

    private CodeMapping mapping(Long id, Long versionId, String query, String columnHint) {
        return CodeMapping.builder()
                .id(id)
                .columnHint(columnHint)
                .universeId(UNIVERSE_ID)
                .versionId(versionId)
                .collectionQuery(query)
                .collectionOperatorUserId(OPERATOR)
                .build();
    }

    private void stubVersion(Long versionId, CodeMapping... mappings) {
        LayerVersion version = mock(LayerVersion.class);
        when(version.getUniverseId()).thenReturn(UNIVERSE_ID);
        when(layerVersionRepository.findById(versionId)).thenReturn(Optional.of(version));
        when(codeMappingRepository.findByVersionIdOrderByColumnHint(versionId)).thenReturn(List.of(mappings));
    }

    private void stubManual(Long mappingId, CodeValue... values) {
        when(codeValueRepository.findByCodeMappingIdIn(List.of(mappingId))).thenReturn(List.of(values));
    }

    private void stubCollected(CodeAutoValue... values) {
        CodeCollection collection = CodeCollection.builder().id(900L).universeId(UNIVERSE_ID)
                .queryFingerprint(CodeAutoValueStore.fingerprint(OPERATOR, QUERY)).build();
        when(codeCollectionRepository.findByUniverseIdAndQueryFingerprintIn(eq(UNIVERSE_ID), anyCollection()))
                .thenReturn(List.of(collection));
        when(codeAutoValueRepository.findByCollectionIdIn(anyCollection())).thenReturn(List.of(values));
    }

    private static CodeValue manual(Long mappingId, String name, String code) {
        return CodeValue.builder().codeMappingId(mappingId).name(name).codeValue(code).source("manual").build();
    }

    private static CodeAutoValue auto(String name, String code) {
        return CodeAutoValue.builder().collectionId(900L).name(name).codeValue(code).build();
    }

    @Test
    void branchReadsItsOwnRows_notMains() {
        stubVersion(BRANCH_VERSION_ID, mapping(BRANCH_MAPPING_ID, BRANCH_VERSION_ID, null));
        stubManual(BRANCH_MAPPING_ID, manual(BRANCH_MAPPING_ID, "ACTIVE", "01"));

        Map<String, Map<String, String>> reversed =
                codeMappingService.loadReversedCodeMappingsByVersion(BRANCH_VERSION_ID);

        assertThat(reversed.get(COLUMN_HINT_STATUS)).containsOnly(Map.entry("01", "ACTIVE"));
    }

    @Test
    void manualHidesSameNameAuto_atReadTime() {
        stubVersion(MAIN_VERSION_ID, mapping(MAIN_MAPPING_ID, MAIN_VERSION_ID, QUERY));
        stubManual(MAIN_MAPPING_ID, manual(MAIN_MAPPING_ID, "ACTIVE", "99"));
        stubCollected(auto("ACTIVE", "01"), auto("INACTIVE", "02"));

        Map<String, Map<String, List<String>>> forward = codeMappingService.loadCodeMappingsByVersion(MAIN_VERSION_ID);

        // 수기가 이긴다 — 공존해 [99, 01] 로 벌어지지 않는다. 가려지지 않은 수집 값은 그대로 보인다.
        assertThat(forward.get(COLUMN_HINT_STATUS))
                .containsEntry("ACTIVE", List.of("99"))
                .containsEntry("INACTIVE", List.of("02"))
                .hasSize(2);
    }

    @Test
    void sameNameMultipleManualValues_mergedAsList() {
        stubVersion(MAIN_VERSION_ID, mapping(MAIN_MAPPING_ID, MAIN_VERSION_ID, null));
        stubManual(MAIN_MAPPING_ID,
                manual(MAIN_MAPPING_ID, "ACTIVE", "01"),
                manual(MAIN_MAPPING_ID, "ACTIVE", "02"));

        Map<String, Map<String, String>> reversed =
                codeMappingService.loadReversedCodeMappingsByVersion(MAIN_VERSION_ID);

        assertThat(reversed.get(COLUMN_HINT_STATUS))
                .containsEntry("01", "ACTIVE")
                .containsEntry("02", "ACTIVE");
    }

    @Test
    void unknownVersion_isExplicitError_andIsNotCached() {
        when(layerVersionRepository.findById(BRANCH_VERSION_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> codeMappingService.loadReversedCodeMappingsByVersion(BRANCH_VERSION_ID))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> codeMappingService.loadCodeMappingsByVersion(BRANCH_VERSION_ID))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> codeMappingService.loadCombinedByVersion(BRANCH_VERSION_ID))
                .isInstanceOf(BusinessException.class);

        stubVersion(BRANCH_VERSION_ID, mapping(BRANCH_MAPPING_ID, BRANCH_VERSION_ID, null));
        stubManual(BRANCH_MAPPING_ID, manual(BRANCH_MAPPING_ID, "ACTIVE", "01"));
        assertThat(codeMappingService.loadReversedCodeMappingsByVersion(BRANCH_VERSION_ID).get(COLUMN_HINT_STATUS))
                .containsOnly(Map.entry("01", "ACTIVE"));
    }

    @Test
    void combinedBuiltWithoutForward_isReachedByUniverseSweep() {
        LayerVersion version = mock(LayerVersion.class);
        when(version.getUniverseId()).thenReturn(UNIVERSE_ID);
        when(layerVersionRepository.findById(MAIN_VERSION_ID)).thenReturn(Optional.of(version));
        AtomicInteger combinedBuilds = new AtomicInteger();
        when(codeMappingRepository.findByVersionIdOrderByColumnHint(MAIN_VERSION_ID)).thenAnswer(inv -> {
            combinedBuilds.incrementAndGet();
            return List.of();
        });

        // forward 를 거치지 않고 조합 cache 만 채운다 — evict·TTL 만료 뒤 그것만 읽는 요청이 오는 경우와 같다.
        codeMappingService.loadCombinedByVersion(MAIN_VERSION_ID);
        codeMappingService.clearCacheByUniverse(UNIVERSE_ID);
        codeMappingService.loadCombinedByVersion(MAIN_VERSION_ID);

        assertThat(combinedBuilds.get()).as("sweep must drop the combined entry").isEqualTo(2);
    }

    @Test
    void returnedDictionaries_areUnmodifiable_innerMapsIncluded() {
        stubVersion(MAIN_VERSION_ID, mapping(MAIN_MAPPING_ID, MAIN_VERSION_ID, null));
        stubManual(MAIN_MAPPING_ID, manual(MAIN_MAPPING_ID, "ACTIVE", "01"));

        Map<String, Map<String, List<String>>> forward = codeMappingService.loadCodeMappingsByVersion(MAIN_VERSION_ID);
        Map<String, Map<String, String>> reversed =
                codeMappingService.loadReversedCodeMappingsByVersion(MAIN_VERSION_ID);

        assertThatThrownBy(() -> forward.put("other", Map.of())).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> forward.get(COLUMN_HINT_STATUS).put("INACTIVE", List.of("02")))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> forward.get(COLUMN_HINT_STATUS).get("ACTIVE").add("02"))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> reversed.remove(COLUMN_HINT_STATUS)).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> reversed.get(COLUMN_HINT_STATUS).put("02", "INACTIVE"))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void eagerLoadedDictionaries_areUnmodifiable() {
        stubVersion(MAIN_VERSION_ID, mapping(MAIN_MAPPING_ID, MAIN_VERSION_ID, null));
        stubManual(MAIN_MAPPING_ID, manual(MAIN_MAPPING_ID, "ACTIVE", "01"));

        codeMappingService.eagerLoad(MAIN_VERSION_ID);

        assertThatThrownBy(() -> codeMappingService.loadCodeMappingsByVersion(MAIN_VERSION_ID)
                .get(COLUMN_HINT_STATUS).clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> codeMappingService.loadReversedCodeMappingsByVersion(MAIN_VERSION_ID)
                .get(COLUMN_HINT_STATUS).clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void emptyMappings_returnsEmptyMap() {
        stubVersion(MAIN_VERSION_ID);

        assertThat(codeMappingService.loadReversedCodeMappingsByVersion(MAIN_VERSION_ID)).isEmpty();
    }

    @Test
    void reverseMapping_synonyms_labelWithLongerName() {
        stubVersion(MAIN_VERSION_ID, mapping(MAIN_MAPPING_ID, MAIN_VERSION_ID, null));
        stubManual(MAIN_MAPPING_ID,
                manual(MAIN_MAPPING_ID, "카뱅", "004528"),
                manual(MAIN_MAPPING_ID, "카카오뱅크", "004528"));

        assertThat(codeMappingService.loadReversedCodeMappingsByVersion(MAIN_VERSION_ID).get(COLUMN_HINT_STATUS))
                .containsEntry("004528", "카카오뱅크");
    }

    @Test
    void reverseMapping_sameLengthSynonyms_labelIsDeterministic() {
        stubVersion(MAIN_VERSION_ID, mapping(MAIN_MAPPING_ID, MAIN_VERSION_ID, null));
        stubManual(MAIN_MAPPING_ID,
                manual(MAIN_MAPPING_ID, "나은행", "001"),
                manual(MAIN_MAPPING_ID, "가은행", "001"));

        assertThat(codeMappingService.loadReversedCodeMappingsByVersion(MAIN_VERSION_ID).get(COLUMN_HINT_STATUS))
                .containsEntry("001", "가은행");
    }

    @Test
    void columnHintNotResolvedBySl_isInert() {
        stubVersion(MAIN_VERSION_ID, mapping(MAIN_MAPPING_ID, MAIN_VERSION_ID, null, "STATUS"));
        stubManual(MAIN_MAPPING_ID, manual(MAIN_MAPPING_ID, "ACTIVE", "01"));

        // 대소문자만 다른 등록도 SL column 과 정확히 같지 않다 — 키로 남으면 SQL 의 status 와 대소문자 무시로 맞는다.
        assertThat(codeMappingService.loadCodeMappingsByVersion(MAIN_VERSION_ID)).isEmpty();
        assertThat(codeMappingService.loadReversedCodeMappingsByVersion(MAIN_VERSION_ID)).isEmpty();
    }

    @Test
    void combinedMapping_keptUnderItsColumnHint_withoutSlColumn() {
        CodeMapping combined = CodeMapping.builder()
                .id(MAIN_MAPPING_ID)
                .columnHint("br_prd")
                .combinedColumns("BR.BR_CD,PRD.S_CD")
                .universeId(UNIVERSE_ID)
                .versionId(MAIN_VERSION_ID)
                .build();
        stubVersion(MAIN_VERSION_ID, combined);
        stubManual(MAIN_MAPPING_ID, manual(MAIN_MAPPING_ID, "본점예금", "00101"));

        assertThat(codeMappingService.loadReversedCodeMappingsByVersion(MAIN_VERSION_ID).get("br_prd"))
                .containsOnly(Map.entry("00101", "본점예금"));
    }

    @Test
    void failedSemanticLayerLookup_propagates_andIsNotCached() {
        SemanticTableRepository models = mock(SemanticTableRepository.class);
        SemanticColumnRepository elements = mock(SemanticColumnRepository.class);
        SemanticTable model = mock(SemanticTable.class);
        when(model.getTableId()).thenReturn(1L);
        when(models.findByVersionIdOrderByNameAsc(MAIN_VERSION_ID))
                .thenThrow(new IllegalStateException("SL 조회 실패"))
                .thenReturn(List.of(model));
        when(elements.findByVersionIdAndTableIdInOrderByNameAsc(MAIN_VERSION_ID, List.of(1L)))
                .thenReturn(List.of(SemanticColumn.builder().versionId(MAIN_VERSION_ID).tableId(1L)
                        .name("상태").column(COLUMN_HINT_STATUS).build()));
        CodeAutoValueStore store = new CodeAutoValueStore(
                codeValueRepository, codeCollectionRepository, codeAutoValueRepository,
                mock(CodeAutoValueQueryRepository.class), mock(CodeCollectionLog.class));
        CodeMappingService service = new CodeMappingService(codeMappingRepository, store, mock(UniverseService.class),
                layerVersionRepository, mock(SlVersionService.class), new ColumnHintResolver(models, elements),
                mock(PlatformTransactionManager.class));
        stubVersion(MAIN_VERSION_ID, mapping(MAIN_MAPPING_ID, MAIN_VERSION_ID, null));
        stubManual(MAIN_MAPPING_ID, manual(MAIN_MAPPING_ID, "ACTIVE", "01"));

        assertThatThrownBy(() -> service.loadCodeMappingsByVersion(MAIN_VERSION_ID))
                .isInstanceOf(IllegalStateException.class);
        assertThat(service.loadCodeMappingsByVersion(MAIN_VERSION_ID).get(COLUMN_HINT_STATUS))
                .containsOnly(Map.entry("ACTIVE", List.of("01")));
    }

    @Test
    void loadReversedCodeMappingsByVersion_nullVersionId_throwsIAE() {
        assertThatThrownBy(() -> codeMappingService.loadReversedCodeMappingsByVersion(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("versionId");
    }

    @Test
    void combinedLookup_nullVersionId_throwsIAE() {
        assertThatThrownBy(() -> codeMappingService.loadCombinedByVersion(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("versionId");
    }

    @Test
    void evictRacingLazyBuild_neverLeavesCachedVersionOutOfUniverseSweep() throws Exception {
        AtomicInteger builds = new AtomicInteger();
        LayerVersion version = mock(LayerVersion.class);
        when(version.getUniverseId()).thenReturn(UNIVERSE_ID);
        when(layerVersionRepository.findById(MAIN_VERSION_ID)).thenAnswer(inv -> {
            builds.incrementAndGet();
            return Optional.of(version);
        });
        // 조합 목록을 빌드하는 thread 가 evict 의 마지막 remove 를 붙잡는다 — 그 사이에 forward 빌드가 끼어든다.
        CountDownLatch combinedBuilding = new CountDownLatch(1);
        CountDownLatch releaseCombined = new CountDownLatch(1);
        when(codeMappingRepository.findByVersionIdOrderByColumnHint(MAIN_VERSION_ID)).thenAnswer(inv -> {
            if ("combined-loader".equals(Thread.currentThread().getName())) {
                combinedBuilding.countDown();
                releaseCombined.await();
            }
            return List.of();
        });

        Thread combinedLoader = new Thread(() -> codeMappingService.loadCombinedByVersion(MAIN_VERSION_ID),
                "combined-loader");
        combinedLoader.start();
        assertThat(combinedBuilding.await(5, TimeUnit.SECONDS)).isTrue();
        Thread evictor = new Thread(() -> codeMappingService.clearCache(MAIN_VERSION_ID), "evictor");
        evictor.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (evictor.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertThat(evictor.getState()).isEqualTo(Thread.State.BLOCKED);

        codeMappingService.loadCodeMappingsByVersion(MAIN_VERSION_ID);
        releaseCombined.countDown();
        combinedLoader.join(5000);
        evictor.join(5000);

        codeMappingService.clearCacheByUniverse(UNIVERSE_ID);
        int before = builds.get();
        codeMappingService.loadCodeMappingsByVersion(MAIN_VERSION_ID);
        assertThat(builds.get()).as("sweep must drop the version cached during the evict").isEqualTo(before + 1);
    }
}
