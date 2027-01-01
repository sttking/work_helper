package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.Report;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.canvas.CanvasVirtualFs;
import com.daquv.quvi.service.mcp.server.McpDataEndpointStore;
import com.daquv.quvi.service.report.ReportDataSlots.ValueSlot;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.savedsql.SavedSqlParameters;
import com.daquv.quvi.service.workspace.WorkspaceHtmlData;
import com.daquv.quvi.util.Hashes;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.util.concurrent.Striped;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.locks.Lock;

/**
 * 보고서 화면이 값을 넣어 다시 읽는 dataset — 그 dataset 이 선언한 파라미터에만 값을 받아, 저장 SQL 을 보는 사람으로 돌리고 그
 * 사람의 값 칸에 둔다. 소유자의 canonical 스냅샷과 보는 사람의 칸은 건드리지 않는다.
 *
 * <p>계약: 값이 선언에 맞지 않으면 아무것도 돌지 않고 거절한다 — 기본값이나 저장된 행으로 대신하지 않는다. 화면은 그 값으로 그린
 * 행이라고 믿고 그리기 때문이다. 같은 값이 다시 오면(페이지를 이어 읽는 요청) 돌지 않고 칸을 읽고, 다른 값이 오면 칸을 바꿔 쓴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportDatasetValues {

    // 화면은 한 dataset 의 페이지를 이어 읽는다 — 첫 페이지가 채우는 동안 같은 칸의 다음 요청이 SQL 을 다시 돌리지 않게 한다.
    private static final Striped<Lock> FILL_LOCKS = Striped.lazyWeakLock(1024);

    // 여러 서버가 같은 칸을 다투어도 요청 하나가 SQL 을 끝없이 돌리지 않는다 — 다 쓰면 오류로 답한다.
    private static final int MAX_RUNS = 3;

    private final ReportService reportService;
    private final ReportCrudService crudService;
    private final ReportDataStorageService dataStorageService;
    private final SavedSqlBindingService savedSqlBindingService;
    private final ReportDatasetSource reportDatasetSource;
    private final ReportDatasetRunner datasetRunner;
    private final ReportDatasetMasker datasetMasker;
    private final McpDataEndpointStore endpointStore;
    private final ObjectMapper objectMapper;

    /**
     * 화면이 보낸 값 — 이름 → 값의 JSON 객체 글자. 비었거나 없으면 빈 map 이고 그때는 값 없이 읽는다.
     *
     * @throws BusinessException 객체가 아니거나 값이 글자·숫자가 아니다
     */
    public Map<String, String> parse(String paramsJson) {
        if (paramsJson == null || paramsJson.isBlank()) {
            return Map.of();
        }
        try {
            JsonNode node = objectMapper.readTree(paramsJson);
            return SavedSqlParameters.overrides(objectMapper, node);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, e.getMessage());
        } catch (Exception e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "'params' must be a JSON object");
        }
    }

    /** 저장된 보고서의 dataset 을 이 값으로 — 볼 수 있는 사람이면 누구나, 그 사람으로 돈다. */
    public ReportDatasetPageDto reportPage(Long reportId, String userId, int datasetIdx, int page, int size,
                                           boolean operator, Map<String, String> values) {
        Report report = crudService.requireVisible(reportId, new ReportActor(userId, operator));
        ReportDetailResponse detail = crudService.getDatasetFields(reportId, new ReportActor(userId, operator));
        DatasetInfo ds = reportService.resolveDatasetInfo(detail, datasetIdx);
        if (ds == null) {
            throw new BusinessException(ExceptionMessage.NOT_FOUND);
        }
        Instant written = dataStorageService.snapshotWrittenAt(reportId);
        // 소유자가 dataset 을 고치거나 갱신하면 같은 값이어도 다시 돈다 — 값 칸이 옛 문장·옛 시점의 행으로 남지 않는다.
        String definition = detail.getDatasetsJson() + "|" + detail.getSqlQuery() + "|" + detail.getBookmarkId()
                + "|" + written;
        ValueSlot slot = new ValueSlot(String.valueOf(reportId), userId, datasetIdx);
        return datasetMasker.forViewer(
                read(slot, stamp(definition, values), reportId, page, size,
                        () -> run(ds, report.getUserId(), userId, report.getUniverseId(), values)),
                datasetMasker.isOperator(userId));
    }

    /**
     * 저장 전 초안의 dataset 을 이 값으로 — 초안의 주인만. 초안의 dataset 은 Data Endpoint 에서 왔으므로 그 endpoint 의 저장 SQL 과
     * 선언을 쓴다. endpoint 에서 오지 않은 dataset 은 선언이 없다.
     */
    public ReportDatasetPageDto draftPage(String draftId, String userId, int datasetIdx, int page, int size,
                                          Map<String, String> values) {
        reportService.verifyDraftOwnership(draftId, userId);
        String endpointId = endpointAt(draftId, datasetIdx);
        Optional<McpDataEndpointStore.Endpoint> endpoint = endpointId == null ? Optional.empty()
                : endpointStore.load(endpointId, userId);
        Long bookmarkId = endpoint.map(McpDataEndpointStore.Endpoint::bookmarkId).orElse(null);
        DatasetInfo ds = new DatasetInfo();
        ds.setEndpointId(endpointId);
        ds.setBookmarkId(bookmarkId);
        // endpoint 를 고치면 id 는 그대로 문장만 바뀌고 초안의 시각도 움직이지 않는다 — 고친 시각이 없으면 옛 문장의 행이 남는다.
        String definition = endpointId + "|" + bookmarkId + "|"
                + endpoint.map(McpDataEndpointStore.Endpoint::updatedAt).orElse(null)
                + "|" + dataStorageService.draftWrittenAt(draftId);
        ValueSlot slot = new ValueSlot(ReportDataStorageService.DRAFT_VALUE_KEY + draftId, userId, datasetIdx);
        return datasetMasker.forViewer(
                read(slot, stamp(definition, values), null, page, size,
                        () -> run(ds, userId, userId, null, values)),
                datasetMasker.isOperator(userId));
    }

    private interface Execution {
        DatasetInfo run();
    }

    /** 이 지문의 행만 낸다 — 칸이 다른 값의 것이면 돌려서 채운 뒤 읽는다. */
    private ReportDatasetPageDto read(ValueSlot slot, String stamp, Long reportId, int page, int size,
                                      Execution execution) {
        Optional<ReportDatasetPageDto> filled = dataStorageService.getValueRunPage(slot, stamp, reportId, page, size);
        if (filled.isPresent()) {
            return filled.get();
        }
        Lock lock = FILL_LOCKS.get(slot.entityId());
        lock.lock();
        try {
            filled = dataStorageService.getValueRunPage(slot, stamp, reportId, page, size);
            // 채운 행은 락을 쥔 채 읽는다. 락은 이 서버 안에서만 서므로 다른 서버가 그 사이 칸을 바꿨으면 다시 돈다.
            for (int run = 0; filled.isEmpty() && run < MAX_RUNS; run++) {
                dataStorageService.saveValueRun(slot, stamp, execution.run());
                filled = dataStorageService.getValueRunPage(slot, stamp, reportId, page, size);
            }
        } finally {
            lock.unlock();
        }
        return filled.orElseThrow(() -> new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                "other values kept replacing the rows of this dataset"));
    }

    // 이름 순으로 적는다 — 같은 값을 다른 순서로 보내도 같은 칸을 읽는다.
    private String stamp(String definition, Map<String, String> values) {
        try {
            return Hashes.sha256Hex(definition + "|" + objectMapper.writeValueAsString(new TreeMap<>(values)), 16);
        } catch (Exception e) {
            throw new IllegalStateException("values are not serializable", e);
        }
    }

    /**
     * 문장과 좌표는 {@code ownerId} 로 풀고 도는 것은 {@code viewerId} 다(공유 보고서의 다시 실행과 같다).
     *
     * @throws BusinessException 선언이 없는 dataset, 선언에 맞지 않는 값, 돌지 않은 SQL — 어느 것도 빈 행으로 삼키지 않는다
     */
    private DatasetInfo run(DatasetInfo ds, String ownerId, String viewerId, Long universeId,
                            Map<String, String> values) {
        if (Boolean.TRUE.equals(ds.getFromAttachment()) || ds.getBookmarkId() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "this dataset declares no parameters, so it takes no values");
        }
        // 값의 판정이 실행보다 먼저다 — 맞지 않는 값은 여기서 던지고 아무것도 돌지 않는다.
        String sql = savedSqlBindingService.resolveBoundSql(ds.getBookmarkId(), ownerId, values);
        DbSource target = reportDatasetSource.target(ds, ownerId, universeId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "nothing tells which DB Source this dataset runs on"));
        String workflowId = UUID.randomUUID().toString();
        ReportDatasetRunner.Run run = datasetRunner.run(sql, target, universeId, workflowId, viewerId);
        DatasetInfo out = new DatasetInfo();
        out.setLabel(ds.getLabel());
        out.setColumnMetadata(ds.getColumnMetadata());
        run.applyTo(out);
        log.info("[report-values] dataset 을 값으로 다시 실행 (bookmarkId={}, viewer={}, names={})",
                ds.getBookmarkId(), viewerId, values.keySet());
        return out;
    }

    // 초안의 문서가 적어 둔 endpoint → dataset 번호에서 이 번호의 endpoint 를 찾는다. 없으면 null.
    private String endpointAt(String draftId, int datasetIdx) {
        String view = dataStorageService.readDraftView(draftId);
        if (view == null || view.isBlank()) {
            return null;
        }
        try {
            String source = objectMapper.readTree(view).path("template_source").asText(null);
            String html = source == null ? null : CanvasVirtualFs.fromSerialized(source).read("index.html");
            for (Map.Entry<String, Integer> e : WorkspaceHtmlData.datasetIndexOf(html).entrySet()) {
                if (e.getValue() == datasetIdx) {
                    return e.getKey();
                }
            }
        } catch (Exception e) {
            log.warn("[report-values] 초안의 문서를 읽지 못했다 (draftId={}): {}", draftId, e.toString());
        }
        return null;
    }
}
