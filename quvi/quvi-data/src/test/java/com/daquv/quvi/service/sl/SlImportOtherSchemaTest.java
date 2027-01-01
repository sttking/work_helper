package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static com.daquv.quvi.service.sl.SlTestFixtures.UNIVERSE_SOURCE_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTableFull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-10 #1978: 같은 DB Source 에 {@code A.ORDERS} 의 Model 이 있는 상태에서 다른 schema 의
 * {@code B.ORDERS} 를 가져오면 새 Model 이 생기지 않고 A 의 Model 에 B 의 컬럼이 더해졌고, A 에만 있던 컬럼은
 * "DB 에 없음" 으로 deprecated 되어 그 컬럼을 쓰는 Expression·Join 까지 지워졌다.
 *
 * Rule: SL-I6, SL-I59, SL-C11
 */
class SlImportOtherSchemaTest {

    private static final Long MODEL_ID = 10L;

    private final SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
    private final InformationSchemaService introspectionService = mock(InformationSchemaService.class);
    private final LayerVersionRepository layerVersionRepository = mock(LayerVersionRepository.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final List<SemanticColumn> savedColumns = new ArrayList<>();

    private final SlImportService service = new SlImportService(
            introspectionService, tableRepository, columnRepository, mock(SlCascadeService.class),
            mock(ColumnDescriptionHelper.class), mock(TableSourceCommentHelper.class),
            layerVersionRepository,
            universeService, mock(VersionWriteGuard.class), mock(ApplicationEventPublisher.class),
            new SemanticTablePhysicalTables(tableRepository, mock(UniverseSourceRepository.class),
                    mock(DbSourceRepository.class), introspectionService),
            mock(SemanticExpressionRepository.class), mock(SemanticJoinRepository.class),
            mock(SemanticContexts.class), mock(DbSourceService.class),
            mock(PlatformTransactionManager.class));

    private SemanticTable ordersInA;

    @BeforeEach
    void ordersOfSchemaAIsModelled() {
        when(layerVersionRepository.findById(VERSION_ID))
                .thenReturn(Optional.of(LayerVersion.builder().universeId(900L).build()));
        when(universeService.universeSourceIdFor(eq(900L), anyLong())).thenReturn(UNIVERSE_SOURCE_ID);

        ordersInA = createTableFull(MODEL_ID, VERSION_ID, "ORDERS", null, null, "A", "ORDERS");
        when(tableRepository.findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(
                VERSION_ID, UNIVERSE_SOURCE_ID, "ORDERS")).thenReturn(List.of(ordersInA));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, MODEL_ID))
                .thenReturn(List.of(createColumn(1L, MODEL_ID, "ONLY_IN_A", "ONLY_IN_A")));
        when(columnRepository.save(any())).thenAnswer(inv -> {
            savedColumns.add(inv.getArgument(0));
            return inv.getArgument(0);
        });
        when(tableRepository.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));
        when(introspectionService.getColumns(1L, "ORDERS", "B"))
                .thenReturn(List.of(column("ONLY_IN_B")));
    }

    @Test
    void 이름이_겹치면_A_의_Model_을_건드리지_않고_거부한다() {
        when(tableRepository.findAllByVersionIdAndNameIgnoreCase(VERSION_ID, "ORDERS")).thenReturn(List.of(ordersInA));

        assertThatThrownBy(() -> service.importFromDb(VERSION_ID, request()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이름이 이미 쓰이고 있다");
        assertThat(savedColumns).isEmpty();
    }

    @Test
    void 이름이_겹치면_미리보기가_가져오기의_거절_까닭을_먼저_말한다() {
        when(tableRepository.findAllByVersionIdAndNameIgnoreCase(VERSION_ID, "ORDERS")).thenReturn(List.of(ordersInA));

        assertThat(service.previewImport(VERSION_ID, request()).getTables()).singleElement()
                .satisfies(t -> assertThat(t.getNameRefusal()).contains("이름이 이미 쓰이고 있다", "schema A"));

        when(tableRepository.findAllByVersionIdAndNameIgnoreCase(VERSION_ID, "ORDERS")).thenReturn(List.of());

        assertThat(service.previewImport(VERSION_ID, request()).getTables()).singleElement()
                .satisfies(t -> assertThat(t.getNameRefusal()).isNull());
    }

    @Test
    void A_의_Model_이름을_바꾼_뒤에는_B_가_새_Model_이_된다() {
        when(tableRepository.findAllByVersionIdAndNameIgnoreCase(VERSION_ID, "ORDERS")).thenReturn(List.of());

        SlImportResultDto result = service.importFromDb(VERSION_ID, request());

        assertThat(result.getTablesCreated()).isEqualTo(1);
        assertThat(result.getTablesSkipped()).isZero();
        assertThat(result.getColumnsDeprecated()).isZero();
        assertThat(savedColumns).extracting(SemanticColumn::getColumn).containsExactly("ONLY_IN_B");
    }

    private static SlImportRequest request() {
        return new SlImportRequest(1L, List.of("ORDERS"), "B", null);
    }

    private static DbColumnMetadataDto column(String name) {
        return DbColumnMetadataDto.builder().columnName(name).dataType("VARCHAR").build();
    }
}
