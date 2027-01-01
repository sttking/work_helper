package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.MaskLevel;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.User;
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
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — a column's Masking and key names change only when a person presses the card, and the press
 * runs the column editor's own save as that person. The agent's call writes nothing, whatever it passes; the call is
 * refused before a card when the save would refuse it (Hide from everyone with no at-rest key); a press on main and a
 * press by someone who is not a Semantic Layer Editor write nothing.
 *
 * Rule: MSF-C16, DM-I7
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ColumnMaskingWaitsForAPressTest {

    private static final Long BRANCH = 7L;
    private static final Long TABLE_ID = 3L;
    private static final Long COLUMN_ID = 11L;

    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticTableRepository tableRepository;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private StoredValueCipher storedValueCipher;
    @Mock private SemanticContexts semanticContexts;
    @Mock private DocumentMaskingGuard documentMaskingGuard;
    @Mock private ApplicationEventPublisher eventPublisher;

    @InjectMocks
    private SemanticLayerService service;

    private final LayerVersionRepository versions = mock(LayerVersionRepository.class);
    private SemanticColumn column;
    private ColumnEditHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(service, "versionWriteGuard",
                new VersionWriteGuard(versions, mock(SlBranchWriters.class), mock(SlBranchActivity.class)));
        givenVersion(branch());
        SemanticTable table = SemanticTable.builder().versionId(BRANCH).name("emp").tableName("emp").build();
        ReflectionTestUtils.setField(table, "tableId", TABLE_ID);
        column = SemanticColumn.builder().versionId(BRANCH).tableId(TABLE_ID).name("ssn").column("ssn")
                .visibility(ColumnVisibility.INCLUDED).build();
        ReflectionTestUtils.setField(column, "columnId", COLUMN_ID);
        when(tableRepository.findByVersionIdAndName(BRANCH, "emp")).thenReturn(Optional.of(table));
        when(tableRepository.findById(any())).thenReturn(Optional.of(table));
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(BRANCH, TABLE_ID, "ssn"))
                .thenReturn(Optional.of(column));
        when(columnRepository.findById(any())).thenReturn(Optional.of(column));
        when(columnRepository.save(any(SemanticColumn.class))).thenAnswer(inv -> inv.getArgument(0));
        when(storedValueCipher.keyPresent()).thenReturn(true);

        handler = new ColumnEditHandler(service, tableRepository, columnRepository, mock(TextStoreService.class),
                null, new MaskFormatPreviewService(), null);
        state = new AgentState();
        state.setUserId("editor-1");
        state.setVersionId(BRANCH);
        signIn(Set.of(QuviRole.SL_EDITOR));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theAgentsCallSavesNothingAndRaisesACardWithTheFormatOnTheSamples() throws Exception {
        // agent 가 confirm 을 넘겨도 카드의 누름이 아니면 쓰지 않는다
        JsonNode data = call(Map.of("confirm", true)).path("data");

        assertThat(data.path("confirmRequired").asBoolean()).isTrue();
        assertThat(data.path("applied").asBoolean()).isFalse();
        assertThat(data.path("changes").toString()).contains("maskLevel").contains("HIDE_ON_SCREENS")
                .contains("maskFormat").contains("LAST4");
        JsonNode row = data.path("previews").get(0).path("rows").get(0);
        assertThat(row.path("from").asText()).isEqualTo("900101-1234567");
        assertThat(row.path("to").asText()).endsWith("4567").isNotEqualTo("900101-1234567");
        verify(columnRepository, never()).save(any());
        assertThat(column.getMaskLevel()).isEqualTo(MaskLevel.NONE);
    }

    @Test
    void thePressSavesThroughTheColumnEditorsSave() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode response = call(Map.of("confirm", true));

        assertThat(response.path("success").asBoolean()).as(response.toString()).isTrue();
        assertThat(column.getMaskLevel()).isEqualTo(MaskLevel.HIDE_ON_SCREENS);
        assertThat(column.getMaskFormat().token()).isEqualTo("LAST4");
    }

    @Test
    void aPressOnMainWritesNothing() throws Exception {
        givenVersion(LayerVersion.builder().branchName(LayerVersion.MAIN_BRANCH_NAME)
                .status(LayerVersionStatus.ACTIVE).build());
        state.setConfirmCardApply(true);

        JsonNode response = call(Map.of("confirm", true));

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.toString()).contains("main Version");
        assertThat(column.getMaskLevel()).isEqualTo(MaskLevel.NONE);
        verify(columnRepository, never()).save(any());
    }

    @Test
    void aPressByAPersonWhoIsNotASemanticLayerEditorWritesNothing() throws Exception {
        signIn(Set.of(QuviRole.UNIVERSE_ADMIN));
        state.setConfirmCardApply(true);

        JsonNode response = call(Map.of("confirm", true));

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.toString()).contains("Semantic Layer Editor");
        assertThat(column.getMaskLevel()).isEqualTo(MaskLevel.NONE);
        verify(columnRepository, never()).save(any());
    }

    @Test
    void hideFromEveryoneWithNoAtRestKeyIsRefusedBeforeACard() throws Exception {
        when(storedValueCipher.keyPresent()).thenReturn(false);

        JsonNode response = call(Map.of("maskLevel", "HIDE_FROM_EVERYONE"));

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.toString()).contains("QUVI_AT_REST_KEY").doesNotContain("confirmRequired");
        verify(columnRepository, never()).save(any());
    }

    private JsonNode call(Map<String, Object> extra) throws Exception {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("columnName", "emp.ssn");
        args.put("maskLevel", "HIDE_ON_SCREENS");
        args.put("maskFormat", "LAST4");
        args.put("maskSamples", List.of(Map.of("note", "resident number", "value", "900101-1234567")));
        args.putAll(extra);
        return JsonMappers.DEFAULT.readTree(whenSuccess("EditColumn", handler.execute(state, "EditColumn", args)));
    }

    private void givenVersion(LayerVersion version) {
        when(versions.findById(BRANCH)).thenReturn(Optional.of(version));
    }

    private static LayerVersion branch() {
        return LayerVersion.builder().branchName("masking").status(LayerVersionStatus.ACTIVE).build();
    }

    private static void signIn(Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(
                User.builder().userId("editor-1").userPwd("pw").userNm("Editor").build(), roles);
        SecurityContextImpl context = new SecurityContextImpl();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        SecurityContextHolder.setContext(context);
    }
}
