package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.ConnectionType;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.atrest.StoredValueCipher;
import com.daquv.quvi.service.document.DocumentMaskingGuard;
import com.daquv.quvi.service.sl.ColumnDescriptionHelper;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.sl.branch.SlBranchActivity;
import com.daquv.quvi.service.sl.branch.SlBranchWriters;
import com.daquv.quvi.service.sql.mask.MaskFormatPreviewService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — on a semantic table whose DB Source is not a gateway (PROXY) connection, a save cannot set an
 * Encryption Key Name or Decryption Key Name, nor change a stored one; it can keep or clear a stored one. The
 * agent's call is refused before a card on the same grounds. On a PROXY DB Source the names are set as given.
 *
 * Rule: SL-I13
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class KeyNamesAreSetOnlyOnAGatewaySourceTest {

    private static final Long BRANCH = 7L;
    private static final Long TABLE_ID = 3L;
    private static final Long COLUMN_ID = 11L;
    private static final Long SOURCE = 5L;

    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticTableRepository tableRepository;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private StoredValueCipher storedValueCipher;
    @Mock private SemanticContexts semanticContexts;
    @Mock private DocumentMaskingGuard documentMaskingGuard;
    @Mock private ApplicationEventPublisher eventPublisher;
    @Mock private UniverseService universeService;

    @InjectMocks
    private SemanticLayerService service;

    private SemanticColumn column;

    @BeforeEach
    void setUp() {
        LayerVersionRepository versions = mock(LayerVersionRepository.class);
        when(versions.findById(BRANCH)).thenReturn(Optional.of(
                LayerVersion.builder().branchName("keys").status(LayerVersionStatus.ACTIVE).build()));
        ReflectionTestUtils.setField(service, "versionWriteGuard",
                new VersionWriteGuard(versions, mock(SlBranchWriters.class), mock(SlBranchActivity.class)));
        SemanticTable table = SemanticTable.builder().versionId(BRANCH).universeSourceId(SOURCE).name("emp")
                .tableName("emp").build();
        ReflectionTestUtils.setField(table, "tableId", TABLE_ID);
        when(tableRepository.findByVersionIdAndName(BRANCH, "emp")).thenReturn(Optional.of(table));
        when(tableRepository.findById(any())).thenReturn(Optional.of(table));
        when(columnRepository.save(any(SemanticColumn.class))).thenAnswer(inv -> inv.getArgument(0));
        givenColumn(null, null);
        givenSource(ConnectionType.JDBC);
    }

    @Test
    void aSaveCannotSetAKeyNameOffAGatewaySource() {
        assertThatThrownBy(() -> save("emp.ssn", null)).isInstanceOf(BusinessException.class)
                .hasMessageContaining("PROXY");
        assertThatThrownBy(() -> save(null, "emp.ssn")).isInstanceOf(BusinessException.class);
        assertThat(column.hasKeyName()).isFalse();
    }

    @Test
    void aSaveWithNoDbSourceToResolveCannotSetAKeyNameEither() {
        when(universeService.dbConnectionForBinding(SOURCE)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> save("emp.ssn", null)).isInstanceOf(BusinessException.class);
        assertThat(column.hasKeyName()).isFalse();
    }

    @Test
    void aStoredKeyNameOffAGatewaySourceIsKeptOrClearedButNotChanged() {
        givenColumn("K_ENC", "K_DEC");

        assertThatThrownBy(() -> save("K_OTHER", null)).isInstanceOf(BusinessException.class);
        assertThat(column.getEncKey()).isEqualTo("K_ENC");

        assertThatCode(() -> save(" K_ENC ", "")).doesNotThrowAnyException();
        assertThat(column.getEncKey()).isEqualTo("K_ENC");
        assertThat(column.getDecKey()).isNull();

        assertThatCode(() -> save("", null)).doesNotThrowAnyException();
        assertThat(column.hasKeyName()).isFalse();
    }

    @Test
    void aGatewaySourceTakesTheKeyNamesAsGiven() {
        givenSource(ConnectionType.PROXY);

        assertThatCode(() -> save("emp.ssn", "emp.ssn_out")).doesNotThrowAnyException();
        assertThat(column.getEncKey()).isEqualTo("emp.ssn");
        assertThat(column.getDecKey()).isEqualTo("emp.ssn_out");
    }

    @Test
    void theAgentsCallIsRefusedBeforeACardOffAGatewaySource() throws Exception {
        ColumnEditHandler handler = new ColumnEditHandler(service, tableRepository, columnRepository,
                mock(TextStoreService.class), null, new MaskFormatPreviewService(), null);
        AgentState state = new AgentState();
        state.setUserId("editor-1");
        state.setVersionId(BRANCH);

        JsonNode response = JsonMappers.DEFAULT.readTree(whenSuccess("EditColumn", handler.execute(state, "EditColumn",
                Map.of("columnName", "emp.ssn", "encryptionKeyName", "emp.ssn"))));

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.toString()).contains("PROXY").doesNotContain("confirmRequired");
        assertThat(column.hasKeyName()).isFalse();
    }

    private void save(String encKey, String decKey) {
        SlColumnDto dto = new SlColumnDto();
        dto.setEncKey(encKey);
        dto.setDecKey(decKey);
        service.updateColumn(BRANCH, COLUMN_ID, dto, false);
    }

    private void givenColumn(String encKey, String decKey) {
        column = SemanticColumn.builder().versionId(BRANCH).tableId(TABLE_ID).name("ssn").column("ssn")
                .visibility(ColumnVisibility.INCLUDED).encKey(encKey).decKey(decKey).build();
        ReflectionTestUtils.setField(column, "columnId", COLUMN_ID);
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(BRANCH, TABLE_ID, "ssn"))
                .thenReturn(Optional.of(column));
        when(columnRepository.findById(any())).thenReturn(Optional.of(column));
    }

    private void givenSource(ConnectionType type) {
        when(universeService.dbConnectionForBinding(SOURCE)).thenReturn(Optional.of(DbSource.builder()
                .id(9L).dbType(DbType.POSTGRESQL).connectionType(type).databaseName("db").build()));
    }
}
