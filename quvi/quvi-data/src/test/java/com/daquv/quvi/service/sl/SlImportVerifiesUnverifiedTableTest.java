package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.io.SlImportService;
import com.daquv.quvi.dto.introspection.DbColumnMetadataDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.dto.sl.SlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.universe.UniverseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.service.sl.SlTestFixtures.UNIVERSE_SOURCE_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static com.daquv.quvi.service.sl.SlTestFixtures.createColumn;
import static com.daquv.quvi.service.sl.SlTestFixtures.createTable;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — import-from-db 가 Unverified semantic table 의 Physical Table 을 보면 DDL 에서 온 physical 축을 DB 가 본
 * 철자·type 으로 바꾸고 Unverified 를 지운다. 감싸지 않은 이름은 철자를 따라가고, DDL 에만 있던 컬럼은 DEPRECATED 로, DB 에만 있는
 * 컬럼은 새로 들어온다. DB 의 테이블 철자를 모르면 거절하고 Unverified 로 둔다. Unverified 가 아닌 semantic table 의 기존 컬럼은 철자·type 을 그대로 둔다.
 *
 * Rule: SL-I71
 */
class SlImportVerifiesUnverifiedTableTest {

    private static final Long TABLE_ID = 10L;

    private final InformationSchemaService introspectionService = mock(InformationSchemaService.class);
    private final SemanticTableRepository tableRepository = mock(SemanticTableRepository.class);
    private final SemanticColumnRepository columnRepository = mock(SemanticColumnRepository.class);
    private final LayerVersionRepository layerVersionRepository = mock(LayerVersionRepository.class);
    private final UniverseService universeService = mock(UniverseService.class);
    private final SemanticTablePhysicalTables physicalTables = mock(SemanticTablePhysicalTables.class);

    private final SlImportService service = new SlImportService(
            introspectionService, tableRepository, columnRepository, mock(SlCascadeService.class),
            mock(ColumnDescriptionHelper.class), mock(TableSourceCommentHelper.class),
            layerVersionRepository, universeService, mock(VersionWriteGuard.class),
            mock(ApplicationEventPublisher.class), physicalTables,
            mock(SemanticExpressionRepository.class), mock(SemanticJoinRepository.class),
            mock(SemanticContexts.class), mock(DbSourceService.class),
            mock(PlatformTransactionManager.class));

    private final SlImportRequest request = new SlImportRequest(1L, List.of("ORDERS"), null, null);
    private final List<SemanticColumn> stored = new ArrayList<>();
    private SemanticTable orders;

    @BeforeEach
    void ddlMadeOrdersInLowercase() {
        when(layerVersionRepository.findById(VERSION_ID))
                .thenReturn(Optional.of(LayerVersion.builder().universeId(900L).build()));
        when(universeService.universeSourceIdFor(eq(900L), anyLong())).thenReturn(UNIVERSE_SOURCE_ID);

        orders = createTable(TABLE_ID, VERSION_ID, "orders", "orders");
        when(physicalTables.find(VERSION_ID, UNIVERSE_SOURCE_ID, null, null, "ORDERS")).thenReturn(Optional.of(orders));
        stored.add(createColumn(1L, TABLE_ID, "order_id", ColumnVisibility.INCLUDED, "varchar", "order_id"));
        stored.add(createColumn(2L, TABLE_ID, "주문금액", ColumnVisibility.INCLUDED, "varchar", "amount"));
        stored.add(createColumn(3L, TABLE_ID, "only_in_spec", ColumnVisibility.INCLUDED, "varchar", "only_in_spec"));
        when(columnRepository.findByVersionIdAndTableIdOrderByNameAsc(VERSION_ID, TABLE_ID))
                .thenAnswer(inv -> List.copyOf(stored));
        when(columnRepository.save(any())).thenAnswer(inv -> {
            SemanticColumn c = inv.getArgument(0);
            if (!stored.contains(c)) stored.add(c);
            return c;
        });
        when(columnRepository.saveAll(anyIterable())).thenAnswer(inv -> inv.getArgument(0));

        when(introspectionService.getColumns(1L, "ORDERS", null)).thenReturn(List.of(
                column("ORDER_ID", "integer"), column("AMOUNT", "number"), column("CREATED_AT", "datetime")));
        when(introspectionService.getTables(1L, null)).thenReturn(List.of(
                DbTableMetadataDto.builder().tableName("ORDERS").build()));
    }

    @Test
    void theDbSpellingAndTypesReplaceTheDdls_andTheMarkIsCleared() {
        orders.markUnverified();

        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        assertThat(result.getTablesVerified()).isEqualTo(1);
        assertThat(orders.isUnverified()).isFalse();
        assertThat(orders.getTableName()).isEqualTo("ORDERS");
        assertThat(orders.getName()).as("감싸지 않은 이름은 철자를 따라간다").isEqualTo("ORDERS");
        assertThat(columnNamed("ORDER_ID")).satisfies(c -> {
            assertThat(c.getName()).isEqualTo("ORDER_ID");
            assertThat(c.getType()).isEqualTo("integer");
        });
        assertThat(columnNamed("AMOUNT")).satisfies(c -> {
            assertThat(c.getName()).as("감싼 이름은 운영자의 것이다").isEqualTo("주문금액");
            assertThat(c.getType()).isEqualTo("number");
        });
        assertThat(columnNamed("only_in_spec").getVisibility()).isEqualTo(ColumnVisibility.DEPRECATED);
        assertThat(columnNamed("CREATED_AT").getVisibility()).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    void aRequestSpelledOnlyByCaseDifferentlyStillTakesTheCatalogSpelling() {
        when(physicalTables.find(VERSION_ID, UNIVERSE_SOURCE_ID, null, null, "orders")).thenReturn(Optional.of(orders));
        when(introspectionService.getColumns(1L, "orders", null)).thenReturn(List.of(
                column("ORDER_ID", "integer"), column("AMOUNT", "number")));
        orders.markUnverified();

        service.importFromDb(VERSION_ID, new SlImportRequest(1L, List.of("orders"), null, null));

        assertThat(orders.isUnverified()).isFalse();
        assertThat(orders.getTableName()).isEqualTo("ORDERS");
        assertThat(orders.getName()).isEqualTo("ORDERS");
    }

    @Test
    void aFailedTableListRefusesInsteadOfTakingTheRequestSpelling() {
        when(introspectionService.getTables(1L, null)).thenThrow(new IllegalStateException("권한 없음"));

        assertRefusedAndStaysUnverified();
    }

    @Test
    void severalTablesDifferingOnlyByCaseRefuseWhenNoneIsSpelledAsRequested() {
        when(introspectionService.getTables(1L, null)).thenReturn(List.of(
                DbTableMetadataDto.builder().tableName("ORDERS").build(),
                DbTableMetadataDto.builder().tableName("Orders").build()));

        assertRefusedAndStaysUnverified();
    }

    @Test
    void namesPickedFromTheListTheCallerLoadedAreTheDbSpelling() {
        orders.markUnverified();

        service.importFromDb(VERSION_ID, new SlImportRequest(1L, List.of("ORDERS"), null, null, Map.of()));

        assertThat(orders.isUnverified()).isFalse();
        assertThat(orders.getTableName()).isEqualTo("ORDERS");
    }

    private void assertRefusedAndStaysUnverified() {
        when(physicalTables.find(VERSION_ID, UNIVERSE_SOURCE_ID, null, null, "orders")).thenReturn(Optional.of(orders));
        when(introspectionService.getColumns(1L, "orders", null)).thenReturn(List.of(column("ORDER_ID", "integer")));
        orders.markUnverified();
        SlImportRequest lowercase = new SlImportRequest(1L, List.of("orders"), null, null);

        assertThatThrownBy(() -> service.previewImport(VERSION_ID, lowercase))
                .isInstanceOf(BusinessException.class).hasMessageContaining("DB 표기");
        assertThatThrownBy(() -> service.importFromDb(VERSION_ID, lowercase))
                .isInstanceOf(BusinessException.class).hasMessageContaining("DB 표기");

        assertThat(orders.isUnverified()).isTrue();
        assertThat(columnNamed("order_id").getType()).isEqualTo("varchar");
        assertThat(columnNamed("only_in_spec").getVisibility()).isEqualTo(ColumnVisibility.INCLUDED);
    }

    @Test
    void aNameTheOperatorChangedOnlyByCaseIsAWrappingAndStays() {
        orders.update("Orders", null, null, null, null);
        stored.get(0).update("Order_Id", null, null, null, null);
        orders.markUnverified();

        service.importFromDb(VERSION_ID, request);

        assertThat(orders.getTableName()).isEqualTo("ORDERS");
        assertThat(orders.getName()).isEqualTo("Orders");
        assertThat(columnNamed("ORDER_ID").getName()).isEqualTo("Order_Id");
    }

    @Test
    void aSemanticTableThatIsNotUnverifiedKeepsItsColumnsAsTheyAre() {
        SlImportResultDto result = service.importFromDb(VERSION_ID, request);

        assertThat(result.getTablesVerified()).isZero();
        assertThat(orders.getTableName()).isEqualTo("orders");
        assertThat(columnNamed("order_id").getType()).isEqualTo("varchar");
    }

    private SemanticColumn columnNamed(String column) {
        return stored.stream().filter(c -> column.equals(c.getColumn())).findFirst().orElseThrow();
    }

    private static DbColumnMetadataDto column(String name, String mappedType) {
        return DbColumnMetadataDto.builder().columnName(name).mappedType(mappedType).build();
    }
}
