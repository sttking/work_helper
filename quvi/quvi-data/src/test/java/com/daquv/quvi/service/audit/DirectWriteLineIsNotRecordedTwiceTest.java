package com.daquv.quvi.service.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.servlet.HandlerMapping;

import com.daquv.quvi.config.filter.AuditLogFilter;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.AuditLogQueryRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.report.ReportEndpointWrites;
import com.daquv.quvi.service.report.ReportEndpointWrites.Place;
import com.daquv.quvi.service.report.ReportService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Purpose: invariant — 채팅 확인 카드의 [승인]·[거절]과 보고서·초안 화면의 저장한 쓰기 부르기, Pipeline 파일 올리기는 한 번이 Audit Log 한 줄이다:
 * 그 요청을 받는 중에 남은 쓰기의 줄이 그 줄이고 공통 입구는 같은 누름을 한 줄 더 남기지 않는다. 그 줄 앞에서 거절된 누름(남의 보고서,
 * 문서가 품지 않은 Data Endpoint)은 공통 입구가 막힌 시도로 남긴다.
 *
 * Rule: AU-C3, AU-I3
 */
class DirectWriteLineIsNotRecordedTwiceTest {

    private final List<String> lines = new ArrayList<>();
    private AuditLogService audit;
    private AuditLogFilter entrance;

    @BeforeEach
    void setUp() {
        AuditLogWriter writer = mock(AuditLogWriter.class);
        doAnswer(i -> {
            AuditLog row = i.getArgument(0);
            return lines.add(row.getAction() + " allowed=" + row.isAllowed());
        }).when(writer).write(any());
        audit = new AuditLogService(mock(AuditLogQueryRepository.class), writer);
        entrance = new AuditLogFilter(audit, mock(AuditTargetNamer.class), mock(ConversationReadTargets.class));
    }

    // DispatcherServlet 이 하는 일 — 핸들러 패턴을 세우고 요청을 RequestContextHolder 에 묶는다.
    private void press(String path, String pattern, Runnable call) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v3" + path);
        request.setContextPath("/v3");
        entrance.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            req.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, pattern);
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes((HttpServletRequest) req));
            try {
                call.run();
            } catch (BusinessException e) {
                ((HttpServletResponse) res).setStatus(e.getHttpStatus().value());
            } finally {
                RequestContextHolder.resetRequestAttributes();
            }
        });
    }

    // WriteAuditLine 이 남기는 줄과 같은 자리 — 요청을 받는 중에 AuditLogService 로 남긴다.
    private Runnable writeLine(String decision) {
        return () -> audit.recordAs("user1", AuditLogService.ACTION_WRITE, "db", true, null,
                "{\"decision\":\"" + decision + "\"}");
    }

    @Test
    void aChatCardApprovalIsItsWriteLineAlone() throws Exception {
        press("/chat/write-cards/apply", "/chat/write-cards/apply", writeLine("approved"));

        assertThat(lines).containsExactly(AuditLogService.ACTION_WRITE + " allowed=true");
    }

    @Test
    void aChatCardDeclineIsItsWriteLineAlone() throws Exception {
        press("/chat/write-cards/decline", "/chat/write-cards/decline", writeLine("declined"));

        assertThat(lines).containsExactly(AuditLogService.ACTION_WRITE + " allowed=true");
    }

    @Test
    void aReportOrDraftScreensWriteCallIsItsWriteLineAlone() throws Exception {
        press("/report/9/endpoint-writes/e1", "/report/{id}/endpoint-writes/{endpointId}", writeLine("approved"));
        press("/canvas/drafts/d1/endpoint-writes/e1", "/canvas/drafts/{draftId}/endpoint-writes/{endpointId}",
                writeLine("approved"));

        assertThat(lines).hasSize(2).allMatch(line -> line.startsWith(AuditLogService.ACTION_WRITE + " "));
    }

    @Test
    void aSavedWriteCalledFromSomeoneElsesReportIsRecordedAtTheEntrance() throws Exception {
        ReportEndpointWrites writes = reportWrites(Report.builder().userId("user2").build());

        press("/report/9/endpoint-writes/e1", "/report/{id}/endpoint-writes/{endpointId}",
                () -> writes.call(Place.REPORT, "9", "e1", Map.of(), "user1"));

        assertThat(lines).containsExactly("POST /report/{id}/endpoint-writes/{endpointId} allowed=false");
    }

    @Test
    void aChatCardPressRefusedBeforeAnyLineIsRecordedAtTheEntrance() throws Exception {
        press("/chat/write-cards/apply", "/chat/write-cards/apply", () -> {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "only the person of this conversation can decide on its card");
        });

        assertThat(lines).containsExactly("POST /chat/write-cards/apply allowed=false");
    }

    @Test
    void aPipelineFileUploadIsItsOwnLineAloneAcceptedOrRefused() throws Exception {
        press("/pipelines/7/files", "/pipelines/{id}/files", () -> audit.recordAs("user1", "pipeline.file.upload",
                "pipeline=7 file=f1", true, null, "name=a.csv bytes=3 sha256=x"));
        press("/pipelines/7/files", "/pipelines/{id}/files", () -> audit.recordAs("user1", "pipeline.file.upload",
                "pipeline=7", false, "empty", "name=a.csv"));

        assertThat(lines).containsExactly("pipeline.file.upload allowed=true", "pipeline.file.upload allowed=false");
    }

    @Test
    void aPipelineFileUploadRefusedBeforeItsLineIsRecordedAtTheEntrance() throws Exception {
        press("/pipelines/7/files", "/pipelines/{id}/files", () -> {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "unreadable file");
        });

        assertThat(lines).containsExactly("POST /pipelines/{id}/files allowed=false");
    }

    @SuppressWarnings("unchecked")
    private static ReportEndpointWrites reportWrites(Report report) {
        ReportRepository reports = mock(ReportRepository.class);
        when(reports.findById(9L)).thenReturn(Optional.of(report));
        ObjectProvider<McpDataEndpointService> endpoints = mock(ObjectProvider.class);
        when(endpoints.getIfAvailable()).thenReturn(mock(McpDataEndpointService.class));
        return new ReportEndpointWrites(reports, mock(TextStoreService.class), mock(ReportService.class), endpoints,
                mock(ObjectProvider.class));
    }
}
