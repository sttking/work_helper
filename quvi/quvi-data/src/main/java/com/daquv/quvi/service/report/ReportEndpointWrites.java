package com.daquv.quvi.service.report;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.daquv.quvi.entity.Report;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.canvas.CanvasVirtualFs;
import com.daquv.quvi.service.mcp.server.McpDataEndpointService;
import com.daquv.quvi.service.mcp.server.McpDataEndpointToolService;
import com.daquv.quvi.service.workspace.WorkspaceHtmlData;

import lombok.RequiredArgsConstructor;

/**
 * 보고서 화면이 부르는 쓰기 Data Endpoint — 그 보고서(저장본·초안)의 문서가 품은 endpoint 만, 그 보고서와 endpoint 의 주인만 부른다.
 * 문장은 만들 때 승인했으므로 부르면 묻지 않고 그 사람으로 돈다.
 *
 * <p>계약: 문서가 품었는지는 저장된 문서에서 다시 읽는다 — 화면의 판정은 우회할 수 있다. 보고서 JS 가 보는 사람의 다른 endpoint 를
 * 부르지 못하게 하는 것은 이 확인이다.
 */
@Service
@RequiredArgsConstructor
public class ReportEndpointWrites {

    /** 부른 문서가 선 자리. */
    public enum Place { REPORT, DRAFT }

    private final ReportRepository reportRepository;
    private final TextStoreService textStoreService;
    private final ReportService reportService;
    // 데이터 표면이 꺼진 배포에는 Data Endpoint 가 없다.
    private final ObjectProvider<McpDataEndpointService> endpoints;
    private final ObjectProvider<McpDataEndpointToolService> endpointTools;

    public Map<String, Object> call(Place place, String key, String endpointId, Map<String, String> params,
                                    String userId) {
        McpDataEndpointService service = requireEmbedded(place, key, endpointId, userId);
        endpointTools.getObject().requireCallOpen(userId);
        return service.callWrite(userId, endpointId, params == null ? Map.of() : params).toMap();
    }

    private McpDataEndpointService requireEmbedded(Place place, String key, String endpointId, String userId) {
        McpDataEndpointService service = endpoints.getIfAvailable();
        if (service == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "this deployment has no Data Endpoints");
        }
        List<String> embedded = place == Place.REPORT ? embeddedInReport(key, userId) : embeddedInDraft(key, userId);
        if (endpointId == null || !embedded.contains(endpointId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "this report's document does not embed that Data Endpoint, so it may not call it");
        }
        // 문서가 제 주인의 endpoint 만 품는다고 기대지 않는다 — 복사·가져오기는 남이 만들어 공유한 endpoint 를 품은 채 주인을 바꾼다.
        if (!service.owns(userId, endpointId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "only the person who made that Data Endpoint can run it from a report");
        }
        return service;
    }

    // 공유받은 보고서는 부르지 못한다 — 첫 단계는 주인만 쓰기를 부른다.
    private List<String> embeddedInReport(String key, String userId) {
        Long reportId;
        try {
            reportId = Long.valueOf(key);
        } catch (NumberFormatException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "not a report id: " + key);
        }
        Report report = reportRepository.findById(reportId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (!Objects.equals(report.getUserId(), userId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "only the owner of a report can run a Data Endpoint that changes data from it");
        }
        String source = textStoreService.read(TextStoreEntityType.CUSTOM_REPORT, String.valueOf(reportId),
                "templateSource");
        return idsOf(source);
    }

    // 초안의 주인 확인은 초안 문서를 읽는 자리가 한다 — 남의 초안이면 던진다.
    private List<String> embeddedInDraft(String draftId, String userId) {
        Object source = reportService.draftView(draftId, userId).get("template_source");
        return idsOf(source instanceof String s ? s : null);
    }

    private static List<String> idsOf(String serializedVfs) {
        if (serializedVfs == null || serializedVfs.isBlank()) {
            return List.of();
        }
        return WorkspaceHtmlData.endpointIdsOf(CanvasVirtualFs.fromSerialized(serializedVfs).snapshot()
                .get("index.html"));
    }
}
