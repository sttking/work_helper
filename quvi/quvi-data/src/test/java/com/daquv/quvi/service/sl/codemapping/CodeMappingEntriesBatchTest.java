package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.entity.CodeMapping;
import com.daquv.quvi.entity.CodeValue;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.CodeAutoValueQueryRepository;
import com.daquv.quvi.repository.CodeAutoValueRepository;
import com.daquv.quvi.repository.CodeCollectionRepository;
import com.daquv.quvi.repository.CodeMappingRepository;
import com.daquv.quvi.repository.CodeValueRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.columnlabel.ColumnHintResolver;
import com.daquv.quvi.service.universe.UniverseService;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — cache 가 찬 뒤 등록 mapping 의 값을 읽는 agent 조회(여럿 한 번에·하나씩·유사도)는 SL column
 * 전부를 읽는 조회를 다시 돌리지 않고, 여럿 한 번에 읽은 값은 하나씩 읽은 것과 같다. 그 조회는 tool 호출마다 돈다.
 */
class CodeMappingEntriesBatchTest {

    private static final Long UNIVERSE_ID = 1L;
    private static final Long VERSION_ID = 10L;

    private final CodeMappingRepository codeMappingRepository = mock(CodeMappingRepository.class);
    private final CodeValueRepository codeValueRepository = mock(CodeValueRepository.class);
    private final LayerVersionRepository layerVersionRepository = mock(LayerVersionRepository.class);
    private final ColumnHintResolver columnHintResolver = mock(ColumnHintResolver.class);

    private final CodeMappingService service = new CodeMappingService(codeMappingRepository,
            new CodeAutoValueStore(codeValueRepository, mock(CodeCollectionRepository.class),
                    mock(CodeAutoValueRepository.class), mock(CodeAutoValueQueryRepository.class),
                    mock(CodeCollectionLog.class)),
            mock(UniverseService.class), layerVersionRepository, mock(SlVersionService.class), columnHintResolver,
            mock(PlatformTransactionManager.class));

    @Test
    void warmReadsDoNoSemanticLayerLookup() {
        // SL 은 status·branch 를 싣는다 — unknown 은 풀리지 않아 값이 실리지 않는다.
        CodeMapping status = mapping(1L, "status");
        CodeMapping branch = mapping(2L, "branch");
        CodeMapping unknown = mapping(3L, "unknown");
        List<CodeMapping> registered = List.of(branch, status, unknown);
        LayerVersion version = mock(LayerVersion.class);
        when(version.getUniverseId()).thenReturn(UNIVERSE_ID);
        when(layerVersionRepository.findById(VERSION_ID)).thenReturn(Optional.of(version));
        when(codeMappingRepository.findByVersionIdOrderByColumnHint(VERSION_ID)).thenReturn(registered);
        when(codeValueRepository.findByCodeMappingIdIn(anyList())).thenReturn(List.of(
                manual(1L, "ACTIVE", "01"), manual(1L, "CLOSED", "02"), manual(2L, "강남", "B1"),
                manual(3L, "X", "9")));
        when(columnHintResolver.buildAnchorColumns(any())).thenReturn(Set.of("status", "branch"));
        when(columnHintResolver.resolveColumnHintsToColumns(any(), any())).thenCallRealMethod();
        when(columnHintResolver.rekeyByColumn(any(), any())).thenCallRealMethod();
        service.loadCodeMappingsByVersion(VERSION_ID);
        clearInvocations(columnHintResolver);

        Map<String, Map<String, List<String>>> batch = service.entriesByColumnHint(VERSION_ID, registered);

        for (CodeMapping m : registered) {
            assertThat(batch.get(m.getColumnHint())).isEqualTo(service.entriesOf(VERSION_ID, m));
        }
        assertThat(service.search(VERSION_ID, status, "ACTIVE", 5))
                .extracting(CodeRetriever.SearchResult::name).contains("ACTIVE");
        verify(columnHintResolver, never()).buildAnchorColumns(any());
        assertThat(batch.get("status")).containsOnlyKeys("ACTIVE", "CLOSED");
        assertThat(batch.get("branch")).containsOnlyKeys("강남");
        assertThat(batch.get("unknown")).isEmpty();
    }

    private static CodeMapping mapping(Long id, String columnHint) {
        return CodeMapping.builder().id(id).columnHint(columnHint).universeId(UNIVERSE_ID).versionId(VERSION_ID).build();
    }

    private static CodeValue manual(Long mappingId, String name, String code) {
        return CodeValue.builder().codeMappingId(mappingId).name(name).codeValue(code).source("manual").build();
    }
}
