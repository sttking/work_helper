package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.controller.InformationSchemaController;
import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.introspection.DbSchemaListDto;
import com.daquv.quvi.dto.introspection.DbSchemaSummaryDto;
import com.daquv.quvi.dto.introspection.DbTableMetadataDto;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.universe.UniverseService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — in the Physical Table listing (ImportTables source db without tables), a Physical Table
 * counts as already in only when a Semantic Table points at that same DB Source, schema, catalog and table, compared
 * case-folded, a blank schema being the DB Source's default schema; a Semantic Table of that place the DB no longer
 * lists is flagged, never one of another DB Source, schema or catalog, and an empty list flags nothing because a read
 * that saw nothing is no evidence of deletion. A table carries the DB's row estimate, and a DB Source that cannot
 * list schemas says so. A table not yet in whose name a Semantic Table of another place already uses says which one.
 *
 * Rule: SL-C11, SL-I64
 */
class PhysicalTableListingTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final InformationSchemaController introspection = mock(InformationSchemaController.class);
    private final SemanticLayerController semanticLayer = mock(SemanticLayerController.class);
    private final UniverseService universes = mock(UniverseService.class);
    private final DbSourceService dbSources = mock(DbSourceService.class);
    private final SettingService settings = mock(SettingService.class);
    private ImportTablesHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new ImportTablesHandler(semanticLayer, introspection, universes, dbSources, null, settings);
        state = new AgentState();
        state.setUserId("user1");
        state.setVersionId(7L);
        when(settings.universeIdOf("user1")).thenReturn(3L);
        when(universes.dbSourceIdsOf(3L)).thenReturn(List.of(5L));
        when(universes.universeSourceIdFor(3L, 5L)).thenReturn(50L);
        when(dbSources.labelsByConnectionId()).thenReturn(Map.of(5L, "postgresql://db:5432/sales"));
        when(introspection.getDefaultSchema(5L)).thenReturn(ok("public"));
        when(introspection.getSchemas(5L)).thenReturn(ok(new DbSchemaListDto(false, List.of())));
        DbSource source = mock(DbSource.class);
        when(source.readCatalog()).thenReturn("sales");
        when(dbSources.findById(5L)).thenReturn(Optional.of(source));
        List<SemanticTable> semanticTables = List.of(
                table("OtherCatalogOrders", "orders", "public", "archive_db", 50L),
                table("Orders", "ORDERS", null, "SALES", 50L),
                table("Gone", "gone", "public", null, 50L),
                table("OtherCatalogGone", "gone2", null, "archive_db", 50L),
                table("OtherSchemaCustomers", "customers", "archive", null, 50L),
                table("OtherSourceItems", "items", null, null, 60L));
        when(semanticLayer.getSemanticTables(7L)).thenReturn(ok(semanticTables));
    }

    @Test
    void linkedIsTheSamePlaceAndAVanishedTableIsFlagged() throws Exception {
        when(introspection.getTables(5L, "public")).thenReturn(ok(List.of(
                db("orders"), db("customers"), db("items"))));

        JsonNode data = call(Map.of()).path("data");

        JsonNode tables = data.path("tables");
        assertThat(tables.get(0).path("semanticTable").asText()).isEqualTo("Orders");
        assertThat(tables.get(1).has("semanticTable")).isFalse();
        assertThat(tables.get(2).has("semanticTable")).isFalse();
        assertThat(data.path("notInDb").toString()).isEqualTo("[\"Gone\"]");
    }

    @Test
    void aBlankSchemaIsTheDefaultSchemaNotTheOneBeingListed() throws Exception {
        when(introspection.getTables(5L, "archive")).thenReturn(ok(List.of(db("orders"), db("customers"))));
        when(introspection.getTables(5L, "PUBLIC")).thenReturn(ok(List.of(db("orders"))));

        JsonNode archive = call(Map.of("schema", "archive")).path("data");
        assertThat(archive.path("tables").get(0).has("semanticTable")).isFalse();
        assertThat(archive.path("tables").get(1).path("semanticTable").asText()).isEqualTo("OtherSchemaCustomers");

        JsonNode named = call(Map.of("schema", "PUBLIC")).path("data");
        assertThat(named.path("tables").get(0).path("semanticTable").asText()).isEqualTo("Orders");

        when(introspection.getTables(5L, "archive")).thenReturn(ok(List.of(db("customers"))));
        assertThat(call(Map.of("schema", "archive")).path("data").has("notInDb")).isFalse();
    }

    @Test
    void withNoKnownDefaultSchemaABlankSchemaIsInNoNamedSchema() throws Exception {
        when(introspection.getDefaultSchema(5L)).thenReturn(ok(null));
        when(introspection.getTables(5L, "archive")).thenReturn(ok(List.of(db("orders"))));
        when(introspection.getTables(5L, null)).thenReturn(ok(List.of(db("orders"))));

        JsonNode named = call(Map.of("schema", "archive")).path("data");
        assertThat(named.path("tables").get(0).has("semanticTable")).isFalse();

        JsonNode unnamed = call(Map.of()).path("data");
        assertThat(unnamed.path("tables").get(0).path("semanticTable").asText()).isEqualTo("Orders");
    }

    @Test
    void aTableWhoseNameAnotherPlacesSemanticTableUsesSaysSoBeforeItIsPicked() throws Exception {
        List<SemanticTable> semanticTables = List.of(
                table("orders", "ORDERS", "public", null, 50L),
                table("customers", "customers", "archive", null, 50L),
                table("Items", "tb_items", null, null, 60L));
        when(semanticLayer.getSemanticTables(7L)).thenReturn(ok(semanticTables));
        when(introspection.getTables(5L, "public")).thenReturn(ok(List.of(
                db("orders"), db("CUSTOMERS"), db("items"), db("payments"))));

        JsonNode tables = call(Map.of()).path("data").path("tables");

        assertThat(tables.get(0).path("semanticTable").asText()).isEqualTo("orders");
        assertThat(tables.get(0).has("nameTakenBy")).isFalse();
        assertThat(tables.get(1).path("nameTakenBy").asText()).isEqualTo("customers");
        assertThat(tables.get(1).has("semanticTable")).isFalse();
        assertThat(tables.get(2).path("nameTakenBy").asText()).isEqualTo("Items");
        assertThat(tables.get(3).has("nameTakenBy")).isFalse();
    }

    @Test
    void anEmptyReadFlagsNothing() throws Exception {
        when(introspection.getTables(any(), any())).thenReturn(ok(List.of()));

        JsonNode data = call(Map.of()).path("data");

        assertThat(data.has("notInDb")).isFalse();
    }

    @Test
    void theListingCarriesRowCountsAndSaysWhetherSchemasCanBeListed() throws Exception {
        when(introspection.getTables(5L, "public")).thenReturn(ok(List.of(
                DbTableMetadataDto.builder().tableName("orders").objectType("TABLE").rowCount(1200L).build(),
                db("customers"))));
        when(introspection.getSchemas(5L)).thenReturn(ok(new DbSchemaListDto(true, List.of(
                new DbSchemaSummaryDto("public", 2), new DbSchemaSummaryDto("archive", null)))));

        JsonNode data = call(Map.of()).path("data");

        assertThat(data.path("tables").get(0).path("rowCount").asLong()).isEqualTo(1200L);
        assertThat(data.path("tables").get(1).has("rowCount")).isFalse();
        assertThat(data.path("schemasListable").asBoolean()).isTrue();
        assertThat(data.path("schemas").toString()).isEqualTo("[\"public\",\"archive\"]");
        assertThat(data.path("schemaTableCounts").toString()).isEqualTo("{\"public\":2}");

        when(introspection.getSchemas(5L)).thenReturn(ok(new DbSchemaListDto(false, List.of())));
        JsonNode gateway = call(Map.of()).path("data");
        assertThat(gateway.path("schemasListable").asBoolean(true)).isFalse();
        assertThat(gateway.has("schemas")).isFalse();
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        Map<String, Object> withSource = new HashMap<>(args);
        withSource.put("source", "db");
        return MAPPER.readTree(whenSuccess("ImportTables", handler.execute(state, "ImportTables", withSource)));
    }

    private static SemanticTable table(String name, String tableName, String schema, String catalog, Long binding) {
        SemanticTable t = mock(SemanticTable.class);
        when(t.getName()).thenReturn(name);
        when(t.getTableName()).thenReturn(tableName);
        when(t.getSchemaName()).thenReturn(schema);
        when(t.getDbName()).thenReturn(catalog);
        when(t.getUniverseSourceId()).thenReturn(binding);
        return t;
    }

    private static DbTableMetadataDto db(String name) {
        return DbTableMetadataDto.builder().tableName(name).objectType("TABLE").build();
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }
}
