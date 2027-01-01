package com.daquv.quvi.service.report;

import com.daquv.quvi.dto.savedsql.SavedSqlDetailResponse;
import com.daquv.quvi.dto.report.ChipUsageReference;
import com.daquv.quvi.dto.report.ReportDatasetPageDto;
import com.daquv.quvi.dto.report.ReportDetailResponse;
import com.daquv.quvi.dto.report.DatasetInfo;
import com.daquv.quvi.dto.report.SqlEditGrade;
import com.daquv.quvi.dto.report.SqlEditPreviewRequest;
import com.daquv.quvi.dto.report.SqlEditPreviewResponse;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.savedsql.FormatFieldResolver;
import com.daquv.quvi.service.savedsql.SavedSqlBindingService;
import com.daquv.quvi.service.savedsql.SavedSqlParameters;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * chip SQL 수정의 <b>검사(preview)</b> — 사용자가 상세 모달에서 고친 SQL 이 보고서를 깨뜨리는지
 * 판정하고, 새 데이터를 저장 전 미리보기용으로만 적재한다.
 *
 * <p><b>아무것도 확정하지 않는다.</b> 보고서의 정식 스냅샷·datasetsJson·view spec·Saved SQL 은 그대로
 * 두고, 새 SQL 의 실행 결과만 별도 draft namespace 에 쌓는다. 확정은 사용자가 저장 버튼을 눌러
 * 기존 update 경로를 탈 때 일어난다 — 그래서 "저장 안 하고 나가기"가 곧 되돌리기다.
 *
 * <p>등급 판정 자체에는 LLM 을 쓰지 않는다. 새 SQL 을 1회 실행해 얻은 결과 헤더가 컬럼 집합의
 * 유일한 근거이며(정적 SQL 파싱은 {@code SELECT *}·별칭 없는 표현식에서 컬럼을 확정할 수 없다),
 * 그 1회 실행은 어차피 필요한 새 데이터를 함께 만들어 준다.
 *
 * <p>대상은 <b>저장된 보고서만</b>이다. 미저장 보고서는 chip 이 아직 서버에 없어 "무엇을 고치는지"
 * 의 기준점이 없다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReportSqlEditService {

    private final ReportCrudService crudService;
    private final ReportService reportService;
    private final ReportDataStorageService dataStorageService;
    private final ReportWorkflowTracker workflowTracker;
    private final ReportDocumentRecorder documentRecorder;
    private final SavedSqlBindingService savedSqlBindingService;
    private final ReportDatasetSource reportDatasetSource;
    private final ReportDatasetRunner datasetRunner;
    private final ObjectMapper objectMapper;
    private final FormatFieldResolver formatFieldResolver;

    /**
     * @param actorId 부른 사람 — 실행과 draft 의 주인이다. 문장·좌표는 보고서 소유자로 풀리므로
     *                (대리 편집) 여기서 도는 SQL 은 소유자의 접속으로 나가되 셰이핑은 부른 사람의 것이다
     */
    public SqlEditPreviewResponse preview(SqlEditPreviewRequest request, String actorId,
                                          boolean operator) {
        validate(request);
        Long reportId = request.getReportId();
        int idx = request.getDatasetIndex();

        ReportActor ownerSeat = ReportActor.ownerOf(
                crudService.requireWritable(reportId, new ReportActor(actorId, operator)));
        String userId = ownerSeat.userId();
        ReportDetailResponse detail = crudService.getDetail(reportId, ownerSeat);
        DatasetInfo current = reportService.resolveDatasetInfo(detail, idx);
        if (current == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "데이터셋을 찾을 수 없습니다.");
        }

        String workflowId = UUID.randomUUID().toString();
        // 이 턴이 다룬 보고서는 소유자의 것이고, 턴을 돌린 사람은 부른 사람이다 — 대리 편집에서
        // 둘이 갈리므로 주체(보고서)와 행위자(신원)를 각각 적는다.
        return workflowTracker.runSync(workflowId, actorId,
                "REPORT_SQL_EDIT_PREVIEW: reportId=" + reportId + " idx=" + idx,
                "SqlEditPreview",
                nodeId -> {
                    documentRecorder.recordSubject(workflowId, reportId);
                    SqlEditPreviewResponse response =
                            doPreview(request, userId, actorId, workflowId, detail, current);
                    if (response != null) response.setWorkflowId(workflowId);
                    return response;
                });
    }

    private SqlEditPreviewResponse doPreview(SqlEditPreviewRequest request, String userId,
                                              String actorId, String workflowId,
                                              ReportDetailResponse detail,
                                              DatasetInfo current) {
        Long reportId = request.getReportId();
        int idx = request.getDatasetIndex();
        boolean declared = request.getSqlTemplate() != null && !request.getSqlTemplate().isBlank();
        String newSql = declared ? boundSqlOf(request) : request.getSql().trim();

        List<String> oldColumns = resolveOldColumns(reportId, idx, current);

        String editDraftId = (request.getEditDraftId() != null && !request.getEditDraftId().isBlank())
                ? request.getEditDraftId() : newEditDraftId();
        // 남의 draft id 면 SQL 을 돌리기 전에 끊는다 — 저장 자리도 막지만, 거기서 끊기면 실행한 행 칸이 묵을 때까지 남는다.
        dataStorageService.requireDraftWritableBy(editDraftId, actorId);

        // 실행 실패는 여기서 끝낸다 — 돌지 않는 SQL 이 화면 상태로 들어가 저장까지 흘러가면,
        // 사용자는 저장 후 빈 보고서를 보고서야 알게 된다(silent fallback 금지).
        ReportDatasetRunner.Run executed = execute(newSql, actorId, workflowId, current);
        SqlEditImpactAnalyzer.Result impact;
        String columnMetadata;
        DatasetInfo preview;
        // 실행한 결과를 draft 에 싣기 전에 끊기면 그 행 칸을 버린다 — 안 그러면 결과 전체만 한 행이 묵을 때까지 남는다.
        try {
            List<String> newColumns = executed.exec().rows().columns().stream()
                    .map(ColumnHeader::name)
                    .filter(n -> n != null && !n.isBlank())
                    .toList();
            if (newColumns.isEmpty()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "수정한 SQL 이 컬럼을 반환하지 않습니다.");
            }

            String templateSource = request.getTemplateSource() != null
                    ? request.getTemplateSource() : detail.getTemplateSource();
            impact = SqlEditImpactAnalyzer.analyze(oldColumns, newColumns, templateSource);

            columnMetadata = mergeColumnMetadata(current.getColumnMetadata(), newColumns);

            // draft 의 주인은 부른 사람이다 — 미리보기 행을 화면(iframe)이 다시 가져갈 때 draft 소유자
            // 검사를 지나야 해서, 대리 편집에서 소유자 이름으로 담아 두면 정작 부른 사람이 못 읽는다.
            preview = persistPreviewRows(editDraftId, actorId, idx, current, newSql, columnMetadata, executed);
        } catch (RuntimeException e) {
            executed.discard();
            throw e;
        }

        log.info("[sql-edit-preview] reportId={} idx={} grade={} removed={} added={} rows={} draft={}",
                reportId, idx, impact.grade(), impact.removed(), impact.added(),
                executed.totalRows(), editDraftId);

        return SqlEditPreviewResponse.builder()
                .grade(impact.grade())
                .removedColumns(impact.removed())
                .addedColumns(impact.added())
                .keptColumns(impact.kept())
                .references(flattenReferences(impact.brokenReferences()))
                .rowCount(executed.totalRows())
                .columnMetadata(columnMetadata)
                .editDraftId(editDraftId)
                // 선언으로 고쳤으면 날짜 자리를 사람이 직접 정했다 — 사라진 날짜 값을 짐작할 일이 없다.
                .formatFieldWarning(declared ? null : formatFieldWarning(current, newSql, userId))
                .boundSql(newSql)
                .notices(reportService.maskedColumnsNotices(List.of(preview), actorId))
                .build();
    }

    // 저장 때(ReportSavedSqlCoordinator)와 같은 판정이다 — 여기서 통과한 선언이 저장에서 거절되지 않는다.
    private String boundSqlOf(SqlEditPreviewRequest request) {
        String template = request.getSqlTemplate().trim();
        try {
            String fields = SavedSqlParameters.parseDeclared(objectMapper, request.getParameters(), template,
                    formatFieldResolver.catalogNames()).formatFieldsJson(objectMapper);
            return formatFieldResolver.resolve(template, fields, null);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "파라미터가 SQL 과 맞지 않습니다: " + e.getMessage());
        }
    }

    private void validate(SqlEditPreviewRequest request) {
        boolean noTemplate = request == null || request.getSqlTemplate() == null || request.getSqlTemplate().isBlank();
        if (request == null || (noTemplate && (request.getSql() == null || request.getSql().isBlank()))) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "SQL 이 비어 있습니다.");
        }
        if (request.getReportId() == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "보고서를 저장한 후 SQL 을 수정할 수 있습니다.");
        }
        if (request.getDatasetIndex() < 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "잘못된 인덱스입니다.");
        }
    }

    /**
     * 수정 전 컬럼 집합. 스냅샷 헤더가 권위 — 0행이어도 스키마가 보존되므로 실제로 흘렀던 컬럼을
     * 그대로 말해준다. 스냅샷이 비어 있는 보고서(저장 실패·import 직후)만 컬럼 메타로 폴백한다.
     */
    private List<String> resolveOldColumns(Long reportId, int idx, DatasetInfo current) {
        try {
            ReportDatasetPageDto page = dataStorageService.getDatasetPage(reportId, idx, 0, 1);
            if (page != null && page.getColumns() != null && !page.getColumns().isEmpty()) {
                return page.getColumns().stream()
                        .map(ColumnHeader::name)
                        .filter(n -> n != null && !n.isBlank())
                        .toList();
            }
        } catch (Exception e) {
            log.warn("[sql-edit-preview] 스냅샷 헤더 조회 실패 — 컬럼 메타로 폴백 (reportId={}, idx={}): {}",
                    reportId, idx, e.getMessage());
        }
        return columnsFromMetadata(current.getColumnMetadata());
    }

    /**
     * 편집 중인 SQL 의 검사 실행. <b>고친 SQL 이 저장 후 도는 소스에서 돌린다</b> — 다른 소스에서
     * 검사하면 통과한 SQL 이 저장 후 실패하거나, 더 나쁘게는 이름이 같은 다른 테이블을 읽어 통과한다.
     *
     * <p>도는 신원은 부른 사람이다 — 대리 편집에서 소유자로 돌리면 운영자가 소유자의 행 가시성으로
     * 조회한 결과를 보게 된다.
     */
    private ReportDatasetRunner.Run execute(String sql, String actorId,
            String workflowId, DatasetInfo current) {
        // 기존 Saved SQL 의 좌표를 쓰면 안 된다 — 수정을 적용하면 chip 이 그 Saved SQL 을 놓고, 저장이 새 Saved SQL
        // 을 만들며 좌표를 고친 SQL 로 다시 정한다(ReportDatasetSource#forSave). 옛 좌표는 저장된 보고서 어디에도 남지 않는다.
        var dbcOpt = reportDatasetSource.forRun(editedDataset(current, sql), actorId);
        if (dbcOpt.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 dataset 의 실행 좌표를 정할 수 없어 SQL 을 검사할 수 없습니다"
                            + " (Universe 가 DB Source 를 하나도 안 들었습니다).");
        }
        try {
            // refresh·save 와 동일한 federation 단일 경로 — federation(첨부 표 조인) SQL 이 main DB 로
            // 직행해 실패하던 회귀를 검사 경로에서도 반복하지 않는다.
            return datasetRunner.run(sql, dbcOpt.get(), workflowId, actorId);
        } catch (BusinessException e) {
            // 4xx 는 호출자가 할 일을 적은 거절이라 그 문장을 그대로, 5xx 는 handler 가 정해진 문구와 오류 ID 로 바꾼다. DB 의 문장
            // 거부도 이 문장을 쓴다 — cause 를 파고들면 Masking·Access Rule 때문에 실행기가 뺀 원문이 다시 나간다.
            if (!e.getHttpStatus().is4xxClientError()) throw e;
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "SQL 실행에 실패했습니다: " + e.getMessage(), e);
        } catch (Exception e) {
            // pool 고갈·적재·결과 처리 실패는 DB 의 거부가 아니다 — 원문(내부 주소·파일 경로)은 오류 ID 를 단 로그에만 남긴다.
            throw new BusinessException(ExceptionMessage.INTERNAL_ERROR,
                    "SQL 실행에 실패했습니다: " + rootMessage(e), e);
        }
    }

    // 좌표는 문장으로도 유도되므로 고친 SQL 을 실은 사본으로 묻는다 — 저장하면 박힐 좌표가 그 SQL 로 정해진다.
    private static DatasetInfo editedDataset(DatasetInfo current, String sql) {
        DatasetInfo edited = new DatasetInfo();
        edited.setSqlQuery(sql);
        if (current != null) {
            edited.setSourceWorkflowId(current.getSourceWorkflowId());
            edited.setSourceIndex(current.getSourceIndex());
            edited.setSourceSqlEdited(current.getSourceSqlEdited());
        }
        return edited;
    }

    /**
     * 검사 결과 행을 편집용 draft namespace 에 적재. 해당 idx 슬롯 하나만 채운 sparse list 로 쓴다 —
     * draft 저장은 namespace 를 통째로 비우고 다시 쓰므로, 보고서의 정식 스냅샷이나 pre-save draft
     * 와 <b>같은 namespace 를 공유하면 나머지 chip 데이터가 지워진다</b>. 그래서 편집 전용 id 를 따로 쓴다.
     */
    private DatasetInfo persistPreviewRows(String editDraftId, String userId, int idx, DatasetInfo current,
                                     String newSql, String columnMetadata, ReportDatasetRunner.Run executed) {
        DatasetInfo preview = new DatasetInfo();
        preview.setLabel(current.getLabel());
        preview.setUserQuestion(current.getUserQuestion());
        preview.setSqlQuery(newSql);
        preview.setColumnMetadata(columnMetadata);
        executed.applyTo(preview);

        List<DatasetInfo> sparse = new ArrayList<>();
        for (int i = 0; i < idx; i++) sparse.add(null);
        sparse.add(preview);
        dataStorageService.saveDatasetsByDraft(editDraftId, userId, sparse);
        return preview;
    }

    /**
     * 새 컬럼 구성에 맞춘 컬럼 메타. 유지된 컬럼은 기존 항목(라벨 포함)을 그대로 살리고, 새 컬럼은
     * 라벨 없이 컬럼명만 싣는다 — SQL 직접 편집에는 한글 라벨을 만들 근거가 없다(라벨은 원래
     * 자연어→SQL 결과에서 온다). 라벨이 필요하면 사용자가 자연어 수정으로 요청한다.
     */
    private String mergeColumnMetadata(String oldMetadataJson, List<String> newColumns) {
        Map<String, JsonNode> oldByKey = new LinkedHashMap<>();
        if (oldMetadataJson != null && !oldMetadataJson.isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(oldMetadataJson);
                if (root != null && root.isArray()) {
                    for (JsonNode n : root) {
                        String col = n.path("column").asText(null);
                        if (col != null && !col.isBlank()) {
                            oldByKey.putIfAbsent(col.toLowerCase(Locale.ROOT), n);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("[sql-edit-preview] 기존 columnMetadata 파싱 실패 — 라벨 없이 재구성: {}",
                        e.getMessage());
            }
        }

        ArrayNode out = objectMapper.createArrayNode();
        for (String col : newColumns) {
            JsonNode prior = oldByKey.get(col.toLowerCase(Locale.ROOT));
            if (prior != null && prior.isObject()) {
                out.add(prior.deepCopy());
            } else {
                ObjectNode node = objectMapper.createObjectNode();
                node.put("column", col);
                node.put("label", col);
                out.add(node);
            }
        }
        try {
            return objectMapper.writeValueAsString(out);
        } catch (Exception e) {
            log.warn("[sql-edit-preview] columnMetadata 직렬화 실패: {}", e.getMessage());
            return oldMetadataJson;
        }
    }

    private List<String> columnsFromMetadata(String metadataJson) {
        List<String> out = new ArrayList<>();
        if (metadataJson == null || metadataJson.isBlank()) return out;
        try {
            JsonNode root = objectMapper.readTree(metadataJson);
            if (root == null || !root.isArray()) return out;
            for (JsonNode n : root) {
                String col = n.path("column").asText(null);
                if (col != null && !col.isBlank()) out.add(col);
            }
        } catch (Exception e) {
            log.warn("[sql-edit-preview] columnMetadata 파싱 실패: {}", e.getMessage());
        }
        return out;
    }

    /**
     * 날짜 override 가 끊길 가능성 경고. Saved SQL 의 사용자 조작 가능 필드(DATE / DATE_RANGE)가 잡고
     * 있던 원본 날짜 값이 새 SQL 에서 사라졌으면 알린다. {@code SERVER_RELATIVE} 는 애초에
     * 클라이언트가 override 할 수 없으므로 대상이 아니다.
     *
     * <p>텍스트 대조라 오탐·미탐이 있다. 여기서는
     * "저장하면 날짜 선택기가 죽을 수 있다"를 미리 보여주는 것이 목적이다.
     */
    private String formatFieldWarning(DatasetInfo current, String newSql, String userId) {
        if (current.getBookmarkId() == null) return null;
        try {
            SavedSqlDetailResponse bookmark =
                    savedSqlBindingService.getBookmark(current.getBookmarkId(), userId);
            String json = bookmark != null ? bookmark.getFormatFieldsJson() : null;
            if (json == null || json.isBlank()) return null;
            JsonNode arr = objectMapper.readTree(json);
            if (arr == null || !arr.isArray() || arr.isEmpty()) return null;

            List<String> lost = new ArrayList<>();
            for (JsonNode f : arr) {
                String type = f.path("type").asText("");
                if (!"DATE".equals(type) && !"DATE_RANGE".equals(type)) continue;
                String original = f.path("originalValue").asText(null);
                if (original == null || original.isBlank()) continue;
                // DATE_RANGE 의 값은 ["start","end"] JSON 이라 문자열 그대로는 SQL 에 없다 — 끝마다 본다.
                List<String> values = new ArrayList<>();
                JsonNode range = "DATE_RANGE".equals(type) ? readArray(original) : null;
                if (range != null) {
                    for (JsonNode v : range) values.add(v.asText());
                } else {
                    values.add(original);
                }
                for (String v : values) {
                    if (!v.isBlank() && !newSql.contains(v)) lost.add(v);
                }
            }
            if (lost.isEmpty()) return null;
            return "수정한 SQL 에서 날짜 값 " + String.join(", ", lost)
                    + " 을(를) 찾을 수 없습니다. 저장하면 보고서의 날짜 선택기가 동작하지 않을 수 있습니다.";
        } catch (Exception e) {
            log.warn("[sql-edit-preview] format field 경고 판정 실패 (bookmarkId={}): {}",
                    current.getBookmarkId(), e.getMessage());
            return null;
        }
    }

    private JsonNode readArray(String json) {
        try {
            JsonNode node = objectMapper.readTree(json);
            return node != null && node.isArray() ? node : null;
        } catch (Exception e) {
            return null;
        }
    }

    private List<SqlEditPreviewResponse.ColumnUsage> flattenReferences(
            Map<String, List<ChipUsageReference>> byColumn) {
        List<SqlEditPreviewResponse.ColumnUsage> out = new ArrayList<>();
        if (byColumn == null) return out;
        for (Map.Entry<String, List<ChipUsageReference>> e : byColumn.entrySet()) {
            for (ChipUsageReference r : e.getValue()) {
                out.add(new SqlEditPreviewResponse.ColumnUsage(
                        e.getKey(), r.file(), r.line(), r.snippet()));
            }
        }
        return out;
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) cur = cur.getCause();
        String msg = cur.getMessage();
        return (msg == null || msg.isBlank()) ? cur.getClass().getSimpleName() : msg;
    }

    private static String newEditDraftId() {
        return "draft-edit-" + UUID.randomUUID().toString().substring(0, 8);
    }
}
