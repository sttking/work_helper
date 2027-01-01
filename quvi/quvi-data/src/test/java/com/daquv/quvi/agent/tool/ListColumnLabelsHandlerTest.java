package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.columnlabel.ColumnLabelDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelGroupDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelHistoryDto;
import com.daquv.quvi.dto.columnlabel.ColumnLabelSummaryDto;
import com.daquv.quvi.dto.common.PageResponseDto;
import com.daquv.quvi.entity.ColumnVisibility;
import com.daquv.quvi.entity.SemanticColumn;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.fixture.TestConstants;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.service.sl.columnlabel.ColumnLabelManagementService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — agent 가 보여 주는 열의 지금 이름은 캐시 lookup 이 읽는 저장소 행이다. label 없는 INCLUDED semantic
 *          column 은 그 semantic column 이름 키의 ACTIVE 가 물리 column 키의 것보다 먼저다. 한 열의 이력은 그 목록이 읽는 저장소
 *          키 모두의 줄을 최근 것부터 보인다 — 한 키만 읽으면 지금 보이는 행을 바꾼 줄이 빠진다. 열 없이 훑는 목록은 한 쪽씩이고
 *          남은 쪽이 있다고 말하며, 상태마다의 수와 같은 문구가 붙은 행의 묶음도 같은 검색어로 읽는다.
 *
 * Rule: CL-I8
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ListColumnLabelsHandlerTest {

    private static final Long VERSION_ID = 1L;
    private static final Long MODEL_ID = 200L;
    private static final String USER = "operator-1";
    private static final ObjectMapper MAPPER = new ObjectMapper();

    @Mock private ColumnLabelManagementService columnLabelManagementService;
    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;

    private ListColumnLabelsHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new ListColumnLabelsHandler(columnLabelManagementService, tableRepository, columnRepository);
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
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(eq(VERSION_ID), eq(MODEL_ID), anyString()))
                .thenReturn(Optional.empty());

        SemanticColumn e = mock(SemanticColumn.class);
        when(e.getName()).thenReturn("balance");
        when(e.getColumn()).thenReturn("BAL_AMT");
        when(e.getVisibility()).thenReturn(ColumnVisibility.INCLUDED);
        when(columnRepository.findByVersionIdAndTableIdAndColumnIgnoreCase(VERSION_ID, MODEL_ID, "BAL_AMT"))
                .thenReturn(Optional.of(e));
    }

    private static ColumnLabelDto row(long id, String column, String label) {
        return ColumnLabelDto.builder().id(id).columnName(column).label(label).status("ACTIVE")
                .reviewedBy("auto-gate").build();
    }

    @Test
    void unlabeledColumnNamedApartFromItsPhysicalColumn_showsTheRowKeyedByItsSemanticColumn() throws Exception {
        when(columnLabelManagementService.labelsOf(USER, List.of("balance", "BAL_AMT")))
                .thenReturn(List.of(row(5L, "BAL_AMT", "옛 잔액"), row(6L, "balance", "잔액")));

        JsonNode res = MAPPER.readTree(whenSuccess("ListColumnLabels", handler.execute(state, "ListColumnLabels",
                Map.of("columns", List.of("TB_DEPOSIT.BAL_AMT")))));

        JsonNode view = res.at("/data/columns/0");
        assertThat(view.get("shown").asText()).isEqualTo("잔액");
        assertThat(view.get("shownFrom").asText()).isEqualTo("COLUMN_LABEL_STORE");
        assertThat(view.get("store").size()).isEqualTo(2);
    }

    @Test
    void historyOfAColumn_readsEveryStoreKeyTheListingReads_newestFirst() throws Exception {
        when(columnLabelManagementService.history(USER, "balance", 50)).thenReturn(List.of(
                line(11L, 6L, "balance", "2026-11-02T10:00:00", "operator-2")));
        when(columnLabelManagementService.history(USER, "bal_amt", 50)).thenReturn(List.of(
                line(12L, 5L, "BAL_AMT", "2026-11-03T09:00:00", "auto-gate")));

        JsonNode res = MAPPER.readTree(whenSuccess("ListColumnLabels", handler.execute(state, "ListColumnLabels",
                Map.of("columns", List.of("TB_DEPOSIT.BAL_AMT"), "view", "history"))));

        JsonNode history = res.at("/data/history");
        assertThat(history.size()).isEqualTo(2);
        assertThat(history.get(0).get("id").asLong()).isEqualTo(5L);
        assertThat(history.get(0).get("actor").asText()).isEqualTo("auto-gate");
        assertThat(history.get(1).get("actor").asText()).isEqualTo("operator-2");
        assertThat(res.at("/data/columns").isMissingNode()).isTrue();
    }

    @Test
    void bulkListing_isOnePageOfTheStatus_withTheMatchingTotal_theCountsPerStatus_andSaysMoreRemain() throws Exception {
        PageResponseDto<ColumnLabelDto> page = PageResponseDto.<ColumnLabelDto>builder()
                .content(List.of(row(7L, "orders.amount", "Amount"))).page(1).size(1).totalElements(3).totalPages(3)
                .first(false).last(false).build();
        when(columnLabelManagementService.labelPage(USER, "PENDING", "amo", "updated,desc", 1, 1)).thenReturn(page);
        when(columnLabelManagementService.labelCounts(USER, "amo"))
                .thenReturn(new ColumnLabelSummaryDto(1, 1, 0, 3, 0, 0, 4));

        JsonNode res = MAPPER.readTree(whenSuccess("ListColumnLabels", handler.execute(state, "ListColumnLabels",
                Map.of("status", "pending", "query", "amo", "page", 1, "limit", 1))));

        assertThat(res.at("/data/labels/0/id").asLong()).isEqualTo(7L);
        assertThat(res.at("/data/total").asLong()).isEqualTo(3L);
        assertThat(res.at("/data/page").asInt()).isEqualTo(1);
        assertThat(res.at("/data/counts/pending").asLong()).isEqualTo(3L);
        assertThat(res.at("/data/message").asText()).contains("page 2");
    }

    @Test
    void groupsView_putsOneWordingsRowsTogether_andTakesNoColumns() throws Exception {
        PageResponseDto<ColumnLabelGroupDto> page = PageResponseDto.<ColumnLabelGroupDto>builder()
                .content(List.of(new ColumnLabelGroupDto("Amount", List.of(row(7L, "orders.amount", "Amount"),
                        row(8L, "refunds.amount", "Amount"))))).page(0).size(50).totalElements(1).totalPages(1)
                .first(true).last(true).build();
        when(columnLabelManagementService.labelGroupPage(USER, null, null, null, 0, 50)).thenReturn(page);

        JsonNode res = MAPPER.readTree(whenSuccess("ListColumnLabels", handler.execute(state, "ListColumnLabels",
                Map.of("view", "groups"))));
        JsonNode refused = MAPPER.readTree(whenSuccess("ListColumnLabels", handler.execute(state, "ListColumnLabels",
                Map.of("view", "groups", "columns", List.of("TB_DEPOSIT.BAL_AMT")))));

        assertThat(res.at("/data/groups/0/label").asText()).isEqualTo("Amount");
        assertThat(res.at("/data/groups/0/rows").size()).isEqualTo(2);
        assertThat(res.at("/data/total").asLong()).isEqualTo(1L);
        assertThat(refused.at("/error/code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    private static ColumnLabelHistoryDto line(long id, long rowId, String column, String at, String actor) {
        return ColumnLabelHistoryDto.builder().id(id).columnLabelId(rowId).columnName(column).action("REJECTED")
                .labelBefore("잔액").labelAfter("잔액").statusBefore("ACTIVE").statusAfter("REJECTED")
                .actor(actor).changedAt(LocalDateTime.parse(at)).build();
    }
}
