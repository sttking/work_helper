package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.daquv.quvi.dto.sl.SlColumnDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SemanticLayerService;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 결과 열 이름은 해소 순서가 보는 자리에 쓰이고, Branch 없는 쓰기는 운영자 확인 뒤에만 일어난다.
 *          잠그는 주장:
 *            (1) Semantic Layer column 으로 되짚어지는 열의 새 이름은 그 element 의 label 로 간다 — 저장소에 쓰면
 *                해소가 Semantic Layer 를 먼저 봐서 보이지 않는다.
 *            (2) Semantic Layer 밖의 열은 저장소로 가되, confirm 없는 호출은 아무것도 쓰지 않고 바뀔 내용만 준다.
 *            (3) label 이 없는 element 의 이름을 내리면 저장소에서 지금 보이는 행의 키를 내린다 — LABEL node 가 적립하고
 *                캐시가 먼저 읽는 semantic column 이름, 거기 ACTIVE 가 없을 때만 물리 column.
 *            (4) label 과 remove 는 둘 중 하나만 받는다.
 *            (5) main 위의 대화에서 Branch 는 Semantic Layer label 쓰기에만 요구된다 — 저장소 대상은 Branch 를 열지도
 *                fork 하지도 않고 운영자 확인으로 간다.
 *            (6) 사람 없이 연 turn 에서는 confirm=true 여도 저장소에 쓰지 않는다 — 동의할 운영자가 없다. Semantic Layer
 *                label 쓰기는 그대로 Branch 로 간다.
 *            (7) EXCLUDED·DEPRECATED semantic column 으로 되짚어지는 열은 저장소로 간다 — 해소가 질의 표면에서 내려간
 *                semantic column 의 label 을 건너뛰어, 거기 쓰면 성공을 알려도 보이는 이름은 그대로다.
 *            (8) 저장소 쓰기의 미리보기는 다른 확인 자리와 같은 한 모양이다 — applied=false, targets 에 그 열, 거절되거나
 *                밀리는 ACTIVE 라벨은 impact.columnLabels, [적용] 이 실행할 호출은 card.
 *            (9) semantic column 에 이미 있는 label 을 다시 주면 NO_OP_EDIT(success false)로 거절하고 아무것도 쓰지
 *                않으며, 그 열과 지금 label 을 돌려준다 — 성공으로 답하면 모델이 같은 제출을 되풀이한다.
 *            (10) id 로 고르는 일괄 형태는 column·label·remove 와 함께 받지 않고, 모르는 action 은 받는 값을 적어 거절한다.
 *            (11) Semantic Layer 단계가 없는 큐레이터는 semantic column label 을 바꾸지도 내리지도 못한다 — 쓰기도 Branch 를
 *                 열지도 않고 NOT_AUTHORIZED 로 거절한다. 저장소 쓰기는 그대로 그 사람에게 열려 있다.
 *            (12) labels 목록은 Semantic Layer column 여럿을 항목마다 따로 검증해 Branch 에 쓰고, 안 되는 항목은 이름과 까닭으로
 *                 알린다 — 한 항목의 오타가 나머지를 막지 않는다. 저장소는 건드리지 않는다.
 *            (13) "컬럼 전부" 요청은 호출 하나가 받는 상한으로 나눈 만큼의 호출로 끝난다 — 열마다 호출하지 않는다.
 *
 * Rule: MSF-C14, CL-I13, MSF-C16, MSF-I15, CL-I8, MSF-A3
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EditColumnLabelHandlerTest {

    private static final Long VERSION_ID = 1L;
    private static final Long MODEL_ID = 200L;
    private static final String USER = "operator-1";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Mock private ColumnLabelManagementService columnLabelManagementService;
    @Mock private SemanticLayerService semanticLayerService;
    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private TextStoreService textStoreService;

    private EditColumnLabelHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new EditColumnLabelHandler(columnLabelManagementService, semanticLayerService,
                tableRepository, columnRepository, textStoreService);
        state = new AgentState();
        state.setWorkflowId(TestConstants.WORKFLOW_ID);
        state.setNodeId(TestConstants.NODE_ID);
        state.setUserId(USER);
        state.setVersionId(VERSION_ID);

        SemanticTable model = mock(SemanticTable.class);
        when(model.getTableId()).thenReturn(MODEL_ID);
        when(model.getName()).thenReturn("Deposit");
        when(model.getTableName()).thenReturn("TB_DEPOSIT");
        when(tableRepository.findByVersionIdAndName(VERSION_ID, "TB_DEPOSIT")).thenReturn(Optional.empty());
        when(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(VERSION_ID, "TB_DEPOSIT")).thenReturn(List.of(model));
        when(tableRepository.findByVersionIdOrderByNameAsc(VERSION_ID)).thenReturn(List.of(model));
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(eq(VERSION_ID), eq(MODEL_ID), anyString()))
                .thenReturn(Optional.empty());
        when(columnRepository.findByVersionIdAndTableIdAndName(eq(VERSION_ID), eq(MODEL_ID), anyString()))
                .thenReturn(Optional.empty());
        signInAs(Set.of(QuviRole.SL_EDITOR));
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static void signInAs(Set<QuviRole> roles) {
        QuviUserDetails details = new QuviUserDetails(UserFixtures.createAdminUser(), roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    private SemanticColumn element(String column, String label) {
        SemanticColumn e = mock(SemanticColumn.class);
        when(e.getColumnId()).thenReturn(301L);
        when(e.getVersionId()).thenReturn(VERSION_ID);
        when(e.getName()).thenReturn(column);
        when(e.getColumn()).thenReturn(column);
        when(e.getLabel()).thenReturn(label);
        when(e.getVisibility()).thenReturn(ColumnVisibility.INCLUDED);
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(VERSION_ID, MODEL_ID, column))
                .thenReturn(Optional.of(e));
        return e;
    }

    private static ColumnLabelDto row(long id, String column, String label, String status) {
        return ColumnLabelDto.builder().id(id).columnName(column).label(label).status(status)
                .reviewedBy("auto-gate").build();
    }

    private JsonNode call(String column, String label, Boolean remove, Boolean confirm) throws Exception {
        Map<String, Object> args = new HashMap<>();
        args.put("column", column);
        if (label != null) args.put("label", label);
        if (remove != null) args.put("remove", remove);
        if (confirm != null) args.put("confirm", confirm);
        // confirm 은 확인 카드를 누른 호출에서만 실행으로 읽힌다
        state.setConfirmCardApply(Boolean.TRUE.equals(confirm));
        return MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state, "EditColumnLabel", args)));
    }

    @Test
    void semanticLayerColumn_newName_goesToColumnLabel_notStore() throws Exception {
        element("NEW_YMD", "NEW_YMD");

        JsonNode res = call("TB_DEPOSIT.NEW_YMD", "신규일자", null, null);

        assertThat(res.toString()).contains("SEMANTIC_LAYER");
        ArgumentCaptor<SlColumnDto> dto = ArgumentCaptor.forClass(SlColumnDto.class);
        verify(semanticLayerService).updateColumn(eq(VERSION_ID), eq(301L), dto.capture(), eq(false));
        assertThat(dto.getValue().getLabel()).isEqualTo("신규일자");
        verify(columnLabelManagementService, never()).pinLabel(anyString(), anyString(), anyString());
    }

    @Test
    void storeColumn_withoutConfirm_writesNothing_andReturnsWhatWouldChange() throws Exception {
        when(columnLabelManagementService.labelsOf(USER, List.of("CUS_CNT")))
                .thenReturn(List.of(row(9L, "CUS_CNT", "2026년 고객수", "ACTIVE")));

        JsonNode res = call("CUS_CNT", "고객수", null, null);

        assertThat(res.toString()).contains("\"confirmRequired\":true").contains("2026년 고객수");
        verify(columnLabelManagementService, never()).pinLabel(anyString(), anyString(), anyString());
        verify(columnLabelManagementService, never()).rejectActive(anyString(), anyString());
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    void storePreview_isTheSharedConfirmationShape() throws Exception {
        when(columnLabelManagementService.labelsOf(USER, List.of("CUS_CNT")))
                .thenReturn(List.of(row(9L, "CUS_CNT", "2026년 고객수", "ACTIVE"),
                        row(8L, "CUS_CNT", "고객 수(옛)", "REJECTED")));

        for (JsonNode res : List.of(call("CUS_CNT", "고객수", null, null), call("CUS_CNT", null, true, null))) {
            JsonNode data = res.get("data");
            assertThat(data.get("applied").asBoolean(true)).isFalse();
            assertThat(data.get("confirmRequired").asBoolean()).isTrue();
            assertThat(data.get("targets").toString()).isEqualTo("[\"CUS_CNT\"]");
            assertThat(data.at("/impact/columnLabels").size()).isEqualTo(1);
            assertThat(data.get("impact").get("columnLabels").get(0).get("label").asText()).isEqualTo("2026년 고객수");
            assertThat(data.get("card").get("tool").asText()).isEqualTo("EditColumnLabel");
        }
    }

    @Test
    void storeColumn_withConfirm_pinsAsOperator() throws Exception {
        when(columnLabelManagementService.labelsOf(USER, List.of("CUS_CNT")))
                .thenReturn(List.of(row(9L, "CUS_CNT", "2026년 고객수", "ACTIVE")));
        when(columnLabelManagementService.pinLabel(USER, "CUS_CNT", "고객수"))
                .thenReturn(ColumnLabelDto.builder().id(10L).columnName("CUS_CNT").label("고객수")
                        .status("ACTIVE").reviewedBy(USER).build());

        JsonNode res = call("CUS_CNT", "고객수", null, true);

        assertThat(res.toString()).contains("COLUMN_LABEL_STORE").contains("고객수");
        verify(columnLabelManagementService).pinLabel(USER, "CUS_CNT", "고객수");
    }

    @Test
    void removingUnlabeledColumn_rejectsStoreRowsOfItsPhysicalColumn() throws Exception {
        element("BAL_AMT", null);
        when(columnLabelManagementService.labelsOf(USER, List.of("BAL_AMT")))
                .thenReturn(List.of(row(5L, "BAL_AMT", "강남지점 잔액", "ACTIVE")));
        when(columnLabelManagementService.rejectActive(USER, "BAL_AMT"))
                .thenReturn(List.of(row(5L, "BAL_AMT", "강남지점 잔액", "REJECTED")));

        JsonNode res = call("TB_DEPOSIT.BAL_AMT", null, true, true);

        assertThat(res.toString()).contains("COLUMN_LABEL_STORE").contains("REJECTED");
        verify(columnLabelManagementService).rejectActive(USER, "BAL_AMT");
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    void unlabeledColumnNamedApartFromItsPhysicalColumn_takeDownUsesTheSemanticColumnKey() throws Exception {
        SemanticColumn e = element("BAL_AMT", null);
        when(e.getName()).thenReturn("balance");
        when(columnLabelManagementService.labelsOf(USER, List.of("balance", "BAL_AMT")))
                .thenReturn(List.of(row(6L, "balance", "잔액", "ACTIVE"), row(5L, "BAL_AMT", "옛 잔액", "ACTIVE")));
        when(columnLabelManagementService.rejectActive(USER, "balance"))
                .thenReturn(List.of(row(6L, "balance", "잔액", "REJECTED")));

        JsonNode preview = call("TB_DEPOSIT.BAL_AMT", null, true, null);
        JsonNode takeDown = call("TB_DEPOSIT.BAL_AMT", null, true, true);

        assertThat(preview.at("/data/targets").toString()).isEqualTo("[\"balance\"]");
        assertThat(preview.at("/data/impact/columnLabels").toString()).contains("잔액").doesNotContain("옛 잔액");
        assertThat(takeDown.toString()).contains("REJECTED");
        verify(columnLabelManagementService).rejectActive(USER, "balance");
        verify(columnLabelManagementService, never()).rejectActive(USER, "BAL_AMT");
    }

    @Test
    void unlabeledColumnWithActiveRowOnlyUnderItsPhysicalColumn_takeDownRejectsThatRow() throws Exception {
        SemanticColumn e = element("BAL_AMT", null);
        when(e.getName()).thenReturn("balance");
        when(columnLabelManagementService.labelsOf(USER, List.of("balance", "BAL_AMT")))
                .thenReturn(List.of(row(6L, "balance", "잔액", "REJECTED"), row(5L, "BAL_AMT", "옛 잔액", "ACTIVE")));
        when(columnLabelManagementService.rejectActive(USER, "BAL_AMT"))
                .thenReturn(List.of(row(5L, "BAL_AMT", "옛 잔액", "REJECTED")));

        call("TB_DEPOSIT.BAL_AMT", null, true, true);

        verify(columnLabelManagementService).rejectActive(USER, "BAL_AMT");
        verify(columnLabelManagementService, never()).rejectActive(USER, "balance");
    }

    @Test
    void onProtectedMain_storeColumnNeedsNoBranch_butSemanticLabelIsRejected() throws Exception {
        state.setBranchOpener((name, description) -> 2L);
        element("NEW_YMD", "NEW_YMD");
        when(columnLabelManagementService.labelsOf(USER, List.of("CUS_CNT")))
                .thenReturn(List.of(row(9L, "CUS_CNT", "2026년 고객수", "ACTIVE")));

        JsonNode store = call("CUS_CNT", "고객수", null, null);
        JsonNode semantic = call("TB_DEPOSIT.NEW_YMD", "신규일자", null, null);

        assertThat(store.toString()).contains("\"confirmRequired\":true").contains("\"targets\":[\"CUS_CNT\"]");
        assertThat(semantic.toString()).contains("PRECONDITION_NOT_MET").contains("CreateBranch");
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    void onMcpMain_storeWriteForksNothing_semanticLabelForksAndWritesToTheNewBranch() throws Exception {
        Long forkedVersion = 7L;
        Long forkedColumnId = 701L;
        int[] forks = {0};
        state.setBranchForWrite(() -> { forks[0]++; return forkedVersion; });
        when(columnLabelManagementService.labelsOf(USER, List.of("CUS_CNT")))
                .thenReturn(List.of(row(9L, "CUS_CNT", "2026년 고객수", "ACTIVE")));
        when(columnLabelManagementService.pinLabel(USER, "CUS_CNT", "고객수"))
                .thenReturn(ColumnLabelDto.builder().id(10L).columnName("CUS_CNT").label("고객수")
                        .status("ACTIVE").reviewedBy(USER).build());

        call("CUS_CNT", "고객수", null, null);
        call("CUS_CNT", "고객수", null, true);
        assertThat(forks[0]).isZero();
        assertThat(state.getVersionId()).isEqualTo(VERSION_ID);

        element("NEW_YMD", "NEW_YMD");
        SemanticTable forkedTable = mock(SemanticTable.class);
        when(forkedTable.getTableId()).thenReturn(MODEL_ID);
        when(forkedTable.getName()).thenReturn("Deposit");
        when(forkedTable.getTableName()).thenReturn("TB_DEPOSIT");
        when(tableRepository.findAllByVersionIdAndTableNameIgnoreCase(forkedVersion, "TB_DEPOSIT"))
                .thenReturn(List.of(forkedTable));
        SemanticColumn forkedColumn = mock(SemanticColumn.class);
        when(forkedColumn.getColumnId()).thenReturn(forkedColumnId);
        when(forkedColumn.getVersionId()).thenReturn(forkedVersion);
        when(forkedColumn.getName()).thenReturn("NEW_YMD");
        when(forkedColumn.getColumn()).thenReturn("NEW_YMD");
        when(forkedColumn.getVisibility()).thenReturn(ColumnVisibility.INCLUDED);
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(forkedVersion, MODEL_ID, "NEW_YMD"))
                .thenReturn(Optional.of(forkedColumn));

        JsonNode res = call("TB_DEPOSIT.NEW_YMD", "신규일자", null, null);

        assertThat(res.toString()).contains("SEMANTIC_LAYER");
        assertThat(forks[0]).isEqualTo(1);
        verify(semanticLayerService).updateColumn(eq(forkedVersion), eq(forkedColumnId), any(), eq(false));
    }

    @Test
    void withNobodyPresent_storeWriteIsRefusedEvenWithConfirm_semanticLabelStillWrites() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);
        element("NEW_YMD", "NEW_YMD");
        when(columnLabelManagementService.labelsOf(USER, List.of("CUS_CNT")))
                .thenReturn(List.of(row(9L, "CUS_CNT", "2026년 고객수", "ACTIVE")));

        JsonNode pin = call("CUS_CNT", "고객수", null, true);
        JsonNode takeDown = call("CUS_CNT", null, true, true);
        JsonNode semantic = call("TB_DEPOSIT.NEW_YMD", "신규일자", null, null);

        assertThat(pin.toString()).contains("PRECONDITION_NOT_MET");
        assertThat(takeDown.toString()).contains("PRECONDITION_NOT_MET");
        verify(columnLabelManagementService, never()).pinLabel(anyString(), anyString(), anyString());
        verify(columnLabelManagementService, never()).rejectActive(anyString(), anyString());
        assertThat(semantic.toString()).contains("SEMANTIC_LAYER");
        verify(semanticLayerService).updateColumn(eq(VERSION_ID), eq(301L), any(), eq(false));
    }

    @ParameterizedTest
    @EnumSource(value = ColumnVisibility.class, names = {"EXCLUDED", "DEPRECATED"})
    void inactiveElement_newNameAndTakeDown_goToStoreOfItsPhysicalColumn_notElementLabel(ColumnVisibility visibility)
            throws Exception {
        SemanticColumn inactive = element("BAL_AMT", "잔액");
        when(inactive.getVisibility()).thenReturn(visibility);
        when(columnLabelManagementService.labelsOf(USER, List.of("BAL_AMT")))
                .thenReturn(List.of(row(5L, "BAL_AMT", "강남지점 잔액", "ACTIVE")));

        JsonNode pin = call("TB_DEPOSIT.BAL_AMT", "잔고", null, null);
        JsonNode takeDown = call("TB_DEPOSIT.BAL_AMT", null, true, null);

        assertThat(pin.toString()).contains("\"confirmRequired\":true").contains("\"targets\":[\"BAL_AMT\"]")
                .contains("강남지점 잔액");
        assertThat(takeDown.toString()).contains("\"confirmRequired\":true").contains("\"targets\":[\"BAL_AMT\"]");
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    void semanticLabelAlreadyInPlace_isRejectedAsNoOp_echoingColumnAndCurrentLabel() throws Exception {
        element("NEW_YMD", "신규일자");

        JsonNode res = call("TB_DEPOSIT.NEW_YMD", "신규일자", null, null);

        assertThat(res.get("success").asBoolean(true)).isFalse();
        assertThat(res.at("/error/code").asText()).isEqualTo("NO_OP_EDIT");
        assertThat(res.at("/error/message").asText()).contains("NEW_YMD").contains("신규일자");
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
        verify(columnLabelManagementService, never()).pinLabel(anyString(), anyString(), anyString());
    }

    @Test
    void withoutSemanticLayerLevel_semanticLabelIsRefusedBeforeABranchOpens_storeWriteStillGoesToTheCard()
            throws Exception {
        signInAs(Set.of(QuviRole.UNIVERSE_ADMIN));
        int[] opened = {0};
        state.setBranchOpener((name, description) -> { opened[0]++; return 2L; });
        element("NEW_YMD", "신규일자");
        when(columnLabelManagementService.labelsOf(USER, List.of("CUS_CNT")))
                .thenReturn(List.of(row(9L, "CUS_CNT", "2026년 고객수", "ACTIVE")));

        JsonNode rename = call("TB_DEPOSIT.NEW_YMD", "개설일자", null, null);
        JsonNode takeDown = call("TB_DEPOSIT.NEW_YMD", null, true, null);
        JsonNode store = call("CUS_CNT", "고객수", null, null);

        for (JsonNode res : List.of(rename, takeDown)) {
            assertThat(res.at("/error/code").asText()).isEqualTo("NOT_AUTHORIZED");
            assertThat(res.at("/error/message").asText()).contains("NEW_YMD").contains("Semantic Layer Editor")
                    .doesNotContain("CreateBranch");
        }
        assertThat(opened[0]).isZero();
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
        assertThat(store.toString()).contains("\"confirmRequired\":true").contains("\"targets\":[\"CUS_CNT\"]");
    }

    @Test
    void labelAndRemove_areMutuallyExclusive() throws Exception {
        assertThat(call("CUS_CNT", "고객수", true, null).toString()).contains("INVALID_ARGUMENT");
        assertThat(call("CUS_CNT", null, null, null).toString()).contains("INVALID_ARGUMENT");
    }

    @Test
    void idsForm_isExclusiveWithTheColumnForm_andNamesTheActionsItTakes() throws Exception {
        Map<String, Object> both = new HashMap<>(Map.of("ids", List.of(9), "action", "REJECT", "column", "CUS_CNT"));
        Map<String, Object> unknown = new HashMap<>(Map.of("ids", List.of(9), "action", "PIN"));
        Map<String, Object> noAction = new HashMap<>(Map.of("ids", List.of(9)));

        JsonNode mixed = MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state, "EditColumnLabel", both)));
        JsonNode badAction = MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state, "EditColumnLabel", unknown)));
        JsonNode missing = MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state, "EditColumnLabel", noAction)));

        assertThat(mixed.at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(badAction.at("/error/message").asText()).contains("APPROVE").contains("REJECT").contains("DEACTIVATE");
        assertThat(missing.at("/error/code").asText()).isEqualTo("MISSING_ARGUMENT");
        verify(columnLabelManagementService, never()).bulk(anyString(), any(), any());
    }

    private SemanticColumn column(String name, long id, String label, ColumnVisibility visibility) {
        SemanticColumn e = mock(SemanticColumn.class);
        when(e.getColumnId()).thenReturn(id);
        when(e.getVersionId()).thenReturn(VERSION_ID);
        when(e.getName()).thenReturn(name);
        when(e.getColumn()).thenReturn(name);
        when(e.getLabel()).thenReturn(label);
        when(e.getVisibility()).thenReturn(visibility);
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(VERSION_ID, MODEL_ID, name))
                .thenReturn(Optional.of(e));
        return e;
    }

    private static Map<String, String> entry(String column, String label) {
        return Map.of("column", column, "label", label);
    }

    private JsonNode callLabels(List<Map<String, String>> labels) throws Exception {
        return MAPPER.readTree(whenSuccess("EditColumnLabel",
                handler.execute(state, "EditColumnLabel", new HashMap<>(Map.of("labels", labels)))));
    }

    private static JsonNode item(JsonNode res, String column) {
        for (JsonNode i : res.at("/data/items")) {
            if (column.equals(i.get("column").asText())) {
                return i;
            }
        }
        throw new AssertionError("no item for " + column + " in " + res);
    }

    @Test
    void labelsList_writesThePassingEntriesAndNamesEachOneThatDidNot() throws Exception {
        column("NEW_YMD", 301L, null, ColumnVisibility.INCLUDED);
        column("CUS_CNT", 302L, "고객수", ColumnVisibility.INCLUDED);
        column("OLD_YMD", 303L, null, ColumnVisibility.EXCLUDED);

        JsonNode res = callLabels(List.of(entry("TB_DEPOSIT.NEW_YMD", "신규일자"), entry("TB_DEPOSIT.CUS_CNT", "고객수"),
                entry("TB_DEPOSIT.OLD_YMD", "옛일자"), entry("TB_DEPOSIT.NOPE", "없음"), entry("TB_DEPOSIT.CUS_CNT", "다시")));

        assertThat(res.at("/data/target").asText()).isEqualTo("SEMANTIC_LAYER");
        assertThat(res.at("/data/changed").asInt()).isEqualTo(1);
        assertThat(res.at("/data/unchanged").asInt()).isEqualTo(1);
        assertThat(res.at("/data/notWritten").asInt()).isEqualTo(3);
        assertThat(item(res, "Deposit.NEW_YMD").get("outcome").asText()).isEqualTo("CHANGED");
        assertThat(item(res, "Deposit.CUS_CNT").get("outcome").asText()).isEqualTo("ALREADY_SET");
        assertThat(item(res, "Deposit.OLD_YMD").get("outcome").asText()).isEqualTo("REFUSED");
        assertThat(item(res, "TB_DEPOSIT.NOPE").get("outcome").asText()).isEqualTo("NOT_FOUND");
        ArgumentCaptor<SlColumnDto> dto = ArgumentCaptor.forClass(SlColumnDto.class);
        verify(semanticLayerService).updateColumn(eq(VERSION_ID), eq(301L), dto.capture(), eq(false));
        assertThat(dto.getValue().getLabel()).isEqualTo("신규일자");
        verify(semanticLayerService, never()).updateColumn(eq(VERSION_ID), eq(302L), any(), anyBoolean());
        verify(columnLabelManagementService, never()).pinLabel(anyString(), anyString(), anyString());
    }

    @Test
    void labelsList_aColumnListedTwiceIsWrittenOnceAndTheRepeatIsNamed() throws Exception {
        column("NEW_YMD", 301L, null, ColumnVisibility.INCLUDED);

        JsonNode res = callLabels(List.of(entry("TB_DEPOSIT.NEW_YMD", "신규일자"), entry("TB_DEPOSIT.NEW_YMD", "다른이름")));

        assertThat(res.at("/data/changed").asInt()).isEqualTo(1);
        assertThat(res.at("/data/items/1/outcome").asText()).isEqualTo("REFUSED");
        verify(semanticLayerService).updateColumn(eq(VERSION_ID), eq(301L), any(), eq(false));
    }

    @Test
    void labelsList_withNothingToWrite_saysSoAndWritesNothing() throws Exception {
        column("CUS_CNT", 302L, "고객수", ColumnVisibility.INCLUDED);

        JsonNode res = callLabels(List.of(entry("TB_DEPOSIT.CUS_CNT", "고객수"), entry("TB_DEPOSIT.NOPE", "없음")));

        assertThat(res.at("/data/changed").asInt()).isZero();
        assertThat(res.at("/data/message").asText()).startsWith("No change applied");
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    void labelsList_isExclusiveWithTheOtherForms_andHasACap() throws Exception {
        Map<String, Object> mixed = new HashMap<>(Map.of("labels", List.of(entry("A", "가")), "column", "A"));
        JsonNode both = MAPPER.readTree(whenSuccess("EditColumnLabel", handler.execute(state, "EditColumnLabel", mixed)));
        List<Map<String, String>> tooMany = new java.util.ArrayList<>();
        for (int i = 0; i <= EditColumnLabelHandler.MAX_LABELS; i++) {
            tooMany.add(entry("C" + i, "이름" + i));
        }

        JsonNode capped = callLabels(tooMany);

        assertThat(both.at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(capped.at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    void labelsList_withoutSemanticLayerLevel_isRefusedAsAWhole() throws Exception {
        signInAs(Set.of(QuviRole.UNIVERSE_ADMIN));
        column("NEW_YMD", 301L, null, ColumnVisibility.INCLUDED);

        JsonNode res = callLabels(List.of(entry("TB_DEPOSIT.NEW_YMD", "신규일자")));

        assertThat(res.at("/error/code").asText()).isEqualTo("NOT_AUTHORIZED");
        verify(semanticLayerService, never()).updateColumn(anyLong(), anyLong(), any(), anyBoolean());
    }

    @Test
    void renamingEveryColumn_takesCallsByTheCap_notOnePerColumn() throws Exception {
        int total = 450;
        for (int i = 0; i < total; i++) {
            column("COL_" + i, 1000L + i, null, ColumnVisibility.INCLUDED);
        }
        List<Map<String, String>> all = new java.util.ArrayList<>();
        for (int i = 0; i < total; i++) {
            all.add(entry("TB_DEPOSIT.COL_" + i, "열" + i));
        }

        int calls = 0;
        int changed = 0;
        for (int from = 0; from < total; from += EditColumnLabelHandler.MAX_LABELS) {
            JsonNode res = callLabels(all.subList(from, Math.min(total, from + EditColumnLabelHandler.MAX_LABELS)));
            calls++;
            changed += res.at("/data/changed").asInt();
        }

        assertThat(calls).isEqualTo(3);
        assertThat(changed).isEqualTo(total);
        verify(semanticLayerService, org.mockito.Mockito.times(total)).updateColumn(anyLong(), anyLong(), any(), eq(false));
    }
}
