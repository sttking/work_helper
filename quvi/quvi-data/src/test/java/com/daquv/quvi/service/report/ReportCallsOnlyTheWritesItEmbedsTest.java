package com.daquv.quvi.service.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.canvas.CanvasVirtualFs;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointToolService;
import com.daquv.quvi.service.workspace.WorkspaceHtmlData;

/**
 * Purpose: invariant — a report runs a Data Endpoint that changes data only when its own stored document embeds that
 * endpoint, the caller owns both the report and the endpoint, and the caller's Tool Policy lets them call Data
 * Endpoints; anything else is refused before the endpoint is reached, whatever the screen sent. An embedded write
 * runs on the one call, with no ask before it.
 *
 * Rule: CR-C41
 */
class ReportCallsOnlyTheWritesItEmbedsTest {

    private static final long REPORT_ID = 42L;
    private final List<String> reached = new ArrayList<>();
    private ReportEndpointWrites writes;
    private McpDataEndpointToolService tools;
    private McpDataEndpointService endpoints;
    private ReportService reportService;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        Report report = Report.builder().userId("alice").title("orders").build();
        ReportRepository reports = mock(ReportRepository.class);
        when(reports.findById(REPORT_ID)).thenReturn(Optional.of(report));
        CanvasVirtualFs vfs = CanvasVirtualFs.empty();
        vfs.write("index.html", WorkspaceHtmlData.embed("<html><head></head><body></body></html>",
                Map.of("endpoint-close", Map.of("endpointId", "endpoint-close", "write", true))));
        TextStoreService text = mock(TextStoreService.class);
        when(text.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(REPORT_ID), "templateSource"))
                .thenReturn(vfs.serialize());

        endpoints = mock(McpDataEndpointService.class);
        when(endpoints.owns("alice", "endpoint-close")).thenReturn(true);
        when(endpoints.callWrite(anyString(), anyString(), any())).thenAnswer(i -> {
            reached.add(i.getArgument(0) + ":" + i.getArgument(1));
            return new McpDataEndpointService.WriteOutcome(i.getArgument(1), true, "ran", List.of(1L));
        });
        ObjectProvider<McpDataEndpointService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(endpoints);
        tools = mock(McpDataEndpointToolService.class);
        ObjectProvider<McpDataEndpointToolService> toolsProvider = mock(ObjectProvider.class);
        when(toolsProvider.getObject()).thenReturn(tools);
        reportService = mock(ReportService.class);
        when(reportService.draftView("draft-1", "alice")).thenReturn(Map.of("template_source", vfs.serialize()));
        writes = new ReportEndpointWrites(reports, text, reportService, provider, toolsProvider);
    }

    @Test
    void anEndpointTheDocumentEmbedsRunsForItsOwner() {
        Map<String, Object> outcome = writes.call(ReportEndpointWrites.Place.REPORT, String.valueOf(REPORT_ID),
                "endpoint-close", Map.of("id", "7"), "alice");

        assertThat(outcome.get("applied")).isEqualTo(true);
        assertThat(reached).containsExactly("alice:endpoint-close");
    }

    @Test
    void anEndpointTheDocumentDoesNotEmbedIsRefused() {
        assertThatThrownBy(() -> writes.call(ReportEndpointWrites.Place.REPORT, String.valueOf(REPORT_ID),
                "endpoint-other", Map.of(), "alice")).isInstanceOf(BusinessException.class)
                .hasMessageContaining("does not embed");
        assertThat(reached).isEmpty();
    }

    @Test
    void someoneTheReportIsSharedWithCannotRunItsWrites() {
        assertThatThrownBy(() -> writes.call(ReportEndpointWrites.Place.REPORT, String.valueOf(REPORT_ID),
                "endpoint-close", Map.of(), "bob")).isInstanceOf(BusinessException.class);
        assertThat(reached).isEmpty();
    }

    @Test
    void aCopiedDocumentCannotRunAWriteSomeoneElseMadeAndSharedWithItsNewOwner() {
        // 복사·가져오기는 문서를 그대로 옮긴다 — 품은 endpoint 가 남이 만들어 공유한 것이어도 보고서의 주인만 바뀐다.
        when(endpoints.owns("alice", "endpoint-close")).thenReturn(false);

        assertThatThrownBy(() -> writes.call(ReportEndpointWrites.Place.REPORT, String.valueOf(REPORT_ID),
                "endpoint-close", Map.of(), "alice")).isInstanceOf(BusinessException.class)
                .hasMessageContaining("only the person who made that Data Endpoint");
        assertThatThrownBy(() -> writes.call(ReportEndpointWrites.Place.DRAFT, "draft-1", "endpoint-close",
                Map.of(), "alice")).isInstanceOf(BusinessException.class);
        assertThat(reached).isEmpty();
    }

    @Test
    void aPersonWhoseToolPolicyClosesDataEndpointsCannotRunTheirWritesFromAReport() {
        doThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED, "closed")).when(tools).requireCallOpen("alice");

        assertThatThrownBy(() -> writes.call(ReportEndpointWrites.Place.REPORT, String.valueOf(REPORT_ID),
                "endpoint-close", Map.of(), "alice")).isInstanceOf(BusinessException.class);
        assertThat(reached).isEmpty();
    }
}
