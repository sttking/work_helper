package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.canvas.CanvasRenderer;
import com.daquv.quvi.service.federation.FederationQueryExecutor;
import com.daquv.quvi.service.user.UserRoleService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — Orchestrator 가 Canvas 에 연 보고서 초안은 답에 초안 id 로만 실리고, 문서와 화면 코드는 그 초안의 주인이
 * 따로 받아 간다. 문서가 아무리 커도 답의 part 는 커지지 않는다 — 실리면 큰 초안이 답의 frame 을 넘겨 답째로 잘린다.
 *
 * Rule: WT-I3
 */
class ReportDraftTravelsAsHandleTest {

    private final Map<String, String> owners = new HashMap<>();
    private final Map<String, String> views = new HashMap<>();
    private final ObjectMapper objectMapper = new ObjectMapper();
    private ReportService service;

    @BeforeEach
    void setUp() {
        ReportDataStorageService store = mock(ReportDataStorageService.class);
        doAnswer(inv -> {
            owners.put(inv.getArgument(0), inv.getArgument(1));
            views.put(inv.getArgument(0), inv.getArgument(2));
            return null;
        }).when(store).saveDraftView(anyString(), anyString(), anyString());
        when(store.readDraftOwner(anyString())).thenAnswer(inv -> owners.get(inv.<String>getArgument(0)));
        when(store.readDraftView(anyString())).thenAnswer(inv -> views.get(inv.<String>getArgument(0)));
        service = new ReportService(
                mock(SavedSqlBindingService.class), mock(ReportCrudService.class), store,
                new CanvasRenderer(), objectMapper, mock(ReportWorkflowTracker.class),
                mock(ReportSavedSqlCoordinator.class),
                ReportDatasetSourceStubs.defaultingTo(mock(DbSourceService.class)),
                mock(RefreshPolicyStore.class),
                ReportRunnerStubs.runnerOver(mock(FederationQueryExecutor.class), store),
                mock(ReportDocumentRecorder.class),
                new ReportDatasetMasker(mock(UserRoleService.class)),
                mock(ReportAttachmentRows.class));
    }

    @Test
    void theAnswerCarriesOnlyTheHandleHoweverLargeTheDocument() throws Exception {
        String body = "가".repeat(2_000_000);
        Map<String, Object> part = service.draftOf("<html><body><p>" + body + "</p></body></html>",
                Map.of("styles.css", ".x{color:red}"), "월별 매출", "u1", List.of(), 0);

        assertThat(part).doesNotContainKeys("html_css", "template_source")
                .containsEntry("suggested_title", "월별 매출")
                .containsKey("view_draft_id");
        assertThat(objectMapper.writeValueAsString(part).length()).isLessThan(1_000);

        Map<String, Object> view = service.draftView((String) part.get("view_draft_id"), "u1");
        assertThat((String) view.get("html_css")).contains(body);
        assertThat((String) view.get("template_source")).contains(".x{color:red}");
    }

    @Test
    void onlyTheDraftsOwnerFetchesIt() {
        Map<String, Object> part = service.draftOf("<html><body>매출</body></html>", Map.of(), "매출", "u1",
                List.of(), 0);
        String handle = (String) part.get("view_draft_id");

        assertThatThrownBy(() -> service.draftView(handle, "u2")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.draftView("draft-unknown", "u1")).isInstanceOf(BusinessException.class);
    }
}
