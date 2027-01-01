package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.SlTableDto;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.UniverseSource;
import com.daquv.quvi.entity.UniverseSourceKind;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.introspection.InformationSchemaService;
import com.daquv.quvi.service.universe.UniverseService;
import org.springframework.context.ApplicationEventPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 한 물리 테이블(소스, database, schema, table)에는 model 이 하나뿐이다. 같은 소스의 같은
 * 이름 테이블이라도 schema 가 다르면 다른 테이블이라 model 을 따로 둘 수 있다. 빈 schema 는 소스의 기본 schema 이고,
 * 이름은 대소문자를 가리지 않는다.
 *
 * Rule: SL-I4, SL-I6
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("한 물리 테이블에는 model 하나")
class SemanticTablePhysicalTableUniquenessTest {

    private static final Long VERSION_ID = 1L;
    private static final Long UNIVERSE_ID = 7L;
    private static final Long BINDING = 51L;
    private static final Long CONNECTION_ID = 900L;

    @Mock private SemanticTableRepository tableRepository;
    @Mock private LayerVersionRepository layerVersionRepository;
    @Mock private UniverseService universeService;
    @Mock private VersionWriteGuard versionWriteGuard;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private UniverseSourceRepository universeSourceRepository;
    @Mock private DbSourceRepository dbConnectionRepository;
    @Mock private InformationSchemaService informationSchemaService;

    @Mock private SemanticContexts semanticContexts;

    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks private SemanticLayerService service;

    @BeforeEach
    void wiring() {
        ReflectionTestUtils.setField(service, "physicalTables", new SemanticTablePhysicalTables(
                tableRepository, universeSourceRepository, dbConnectionRepository, informationSchemaService));
        given(layerVersionRepository.findById(VERSION_ID)).willReturn(Optional.of(
                LayerVersion.builder().universeId(UNIVERSE_ID).build()));
        given(universeService.universeSourceIdFor(UNIVERSE_ID, CONNECTION_ID)).willReturn(BINDING);
        given(tableRepository.save(any())).willAnswer(inv -> inv.getArgument(0));
    }

    @Test
    @DisplayName("같은 schema 의 같은 테이블을 가리키는 두 번째 model 은 거부한다 — 대소문자만 달라도 같은 테이블이다")
    void sameTableInSameSchema_rejected() {
        givenExisting(model(10L, "sales_orders", "sales", "ORDERS"));

        assertThatThrownBy(() -> service.createTable(VERSION_ID, dto("orders_again", "SALES", "orders")))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(e.getMessage()).contains("orders").contains("sales_orders");
                });
    }

    @Test
    @DisplayName("같은 이름이라도 다른 schema 의 테이블이면 model 을 따로 둔다")
    void sameTableNameInAnotherSchema_saved() {
        givenExisting(model(10L, "sales_orders", "sales", "ORDERS"));

        assertThatCode(() -> service.createTable(VERSION_ID, dto("hr_orders", "hr", "orders")))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("빈 schema 는 소스의 기본 schema 다 — 그 schema 를 적은 model 과 같은 테이블이다")
    void blankSchemaIsTheSourceDefault() {
        givenSourceDefaultSchema("sales");
        givenExisting(model(10L, "orders", null, "orders"));

        assertThatThrownBy(() -> service.createTable(VERSION_ID, dto("sales_orders", "SALES", "orders")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("schema 를 다른 model 의 테이블로 옮기는 수정도 거부한다 — 자기 자신과는 겹치지 않는다")
    void updateIntoAnotherTablesTable_rejected() {
        SemanticTable sales = model(10L, "sales_orders", "sales", "orders");
        SemanticTable hr = model(20L, "hr_orders", "hr", "orders");
        givenExisting(sales, hr);
        given(tableRepository.findById(new SemanticTable.PK(20L, VERSION_ID))).willReturn(Optional.of(hr));

        SlTableDto moveToSales = new SlTableDto();
        moveToSales.setSchemaName("sales");
        assertThatThrownBy(() -> service.updateTable(VERSION_ID, 20L, moveToSales, true))
                .isInstanceOf(BusinessException.class);

        SlTableDto sameSchema = new SlTableDto();
        sameSchema.setSchemaName("hr");
        sameSchema.setDescription("인사 발령");
        assertThatCode(() -> service.updateTable(VERSION_ID, 20L, sameSchema, true))
                .doesNotThrowAnyException();
    }

    // ── fixtures ──

    private void givenExisting(SemanticTable... models) {
        given(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).willReturn(List.of(models));
        given(tableRepository.findAllByVersionIdAndUniverseSourceIdAndTableNameIgnoreCase(
                any(), any(), any())).willReturn(List.of(models));
    }

    private void givenSourceDefaultSchema(String schema) {
        DbSource connection = mock(DbSource.class);
        given(universeSourceRepository.findById(BINDING)).willReturn(Optional.of(UniverseSource.builder()
                .universeId(UNIVERSE_ID).sourceKind(UniverseSourceKind.DB).sourceId(CONNECTION_ID).build()));
        given(dbConnectionRepository.findById(CONNECTION_ID)).willReturn(Optional.of(connection));
        given(informationSchemaService.resolveSchema(null, connection)).willReturn(schema);
    }

    private static SemanticTable model(Long id, String name, String schema, String tableName) {
        SemanticTable m = SemanticTable.builder()
                .versionId(VERSION_ID)
                .universeSourceId(BINDING)
                .name(name)
                .schemaName(schema)
                .tableName(tableName)
                .build();
        ReflectionTestUtils.setField(m, "tableId", id);
        return m;
    }

    private static SlTableDto dto(String name, String schema, String tableName) {
        SlTableDto dto = new SlTableDto();
        dto.setName(name);
        dto.setSchemaName(schema);
        dto.setTableName(tableName);
        dto.setConnectionId(CONNECTION_ID);
        return dto;
    }
}
