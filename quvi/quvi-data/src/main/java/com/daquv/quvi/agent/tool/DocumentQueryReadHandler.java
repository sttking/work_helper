package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Supplier;

import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.CancelMessages;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.ListDocumentsArgs;
import com.daquv.quvi.controller.DocumentController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.Document;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentQueryService;
import com.daquv.quvi.service.sql.StatementCancelBinding;
import com.daquv.quvi.util.CancelScope;

/**
 * ListDocuments 의 Document Query view 셋 — 이 대화의 Version 의 문장 목록, 문장 하나와 그 Document 의 색인 상태, 저장 없는 시험
 * 실행. Semantic Layer 화면의 Document 탭과 같은 컨트롤러를 불러 역할·범위 판정이 화면과 같다.
 */
public class DocumentQueryReadHandler {

    static final int DEFAULT_LIMIT = 30;
    static final int MAX_LIMIT = 100;
    // 앞 문서 본문은 산문 통째라 한 건이 창을 다 먹을 수 있다 — 계약과 모양을 보는 데는 앞부분이면 된다.
    static final int SAMPLE_CHARS = 2000;

    private final DocumentController documents;
    private final DocumentQueryService queries;
    private final SettingService settingService;

    public DocumentQueryReadHandler(DocumentController documents, DocumentQueryService queries,
                                    SettingService settingService) {
        this.documents = documents;
        this.queries = queries;
        this.settingService = settingService;
    }

    String list(ToolState state) {
        List<DocumentQueryDtos.View> views = dataOf(documents.list(state.getVersionId()));
        List<UniverseSourceDto> sources = dataOf(documents.sources());
        Map<Long, String> labels = new LinkedHashMap<>();
        List<Map<String, Object>> sourceRows = new ArrayList<>();
        for (UniverseSourceDto s : sources == null ? List.<UniverseSourceDto>of() : sources) {
            labels.put(s.getUniverseSourceId(), s.getLabel());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("universeSourceId", s.getUniverseSourceId());
            row.put("label", s.getLabel());
            row.put("dbType", s.getDbType());
            row.put("active", s.isActive());
            sourceRows.add(row);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DocumentQueryDtos.View v : views == null ? List.<DocumentQueryDtos.View>of() : views) {
            Map<String, Object> row = summary(v);
            row.put("dbSource", labels.get(v.universeSourceId()));
            rows.add(row);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documentQueries", rows);
        data.put("dbSources", sourceRows);
        return ToolResponse.success(data);
    }

    String get(ToolState state, ListDocumentsArgs args) {
        if (args.id() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "id is required — an id from view documentQueries");
        }
        DocumentQueryDtos.View view = dataOf(documents.get(args.id(), state.getVersionId()));
        List<DocumentQueryDtos.DocumentView> all = dataOf(documents.documents(args.id(), state.getVersionId()));
        List<DocumentQueryDtos.DocumentView> ordered = new ArrayList<>(all == null ? List.of() : all);
        // 손볼 차례 — 생성이 실패한 것, 아직 쓰지 않은 것, 쓴 것, 그리고 은퇴한 것.
        ordered.sort(Comparator.comparingInt(DocumentQueryReadHandler::attention)
                .thenComparing(DocumentQueryDtos.DocumentView::name, Comparator.nullsLast(Comparator.naturalOrder())));
        int offset = args.offset() == null ? 0 : Math.max(0, args.offset());
        int limit = args.limit() == null ? DEFAULT_LIMIT : Math.max(1, Math.min(MAX_LIMIT, args.limit()));
        Map<String, Integer> counts = new TreeMap<>();
        for (DocumentQueryDtos.DocumentView d : ordered) {
            counts.merge("RETIRED".equals(d.state()) ? "RETIRED" : String.valueOf(d.indexState()), 1, Integer::sum);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DocumentQueryDtos.DocumentView d : ordered.subList(Math.min(offset, ordered.size()),
                Math.min(offset + limit, ordered.size()))) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("name", d.name());
            row.put("state", d.state());
            row.put("retiredReason", d.retiredReason());
            row.put("indexState", d.indexState());
            row.put("indexFailureKind", d.indexFailureKind());
            row.put("indexError", d.indexError());
            row.put("nextAttemptAt", d.nextAttemptAt());
            row.put("written", d.written());
            row.put("drifted", d.drifted());
            row.values().removeIf(Objects::isNull);
            rows.add(row);
        }
        Map<String, Object> data = summary(view);
        data.put("sql", view.sql());
        data.put("documentCounts", counts);
        data.put("documentsTotal", ordered.size());
        data.put("documentsOffset", offset);
        if (offset + rows.size() < ordered.size()) {
            data.put("nextOffset", offset + rows.size());
        }
        data.put("documents", rows);
        return ToolResponse.success(data);
    }

    String trialRun(ToolState state, ListDocumentsArgs args) {
        if (args.sql() == null || args.sql().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "sql is required — the SELECT to try");
        }
        return cutByTurnStop(state, () -> tryOut(state, args));
    }

    /**
     * 시험 실행은 고객 DB 에 sample·열거·앞 문서 읽기를 낸다 — {@code op} 가 이 스레드에서 내는 문장을 turn 의 중지에 묶어, 중지가
     * DB 에서 도는 문장을 그 자리에서 끊게 한다. 플래그만으로는 결과나 실행 시간 상한이 올 때까지 연결을 문다.
     */
    static String cutByTurnStop(ToolState state, Supplier<String> op) {
        CancelScope turnCancel = state.agentContext().getCancelScope();
        try (CancelScope.Registration bound = StatementCancelBinding.bind(turnCancel)) {
            return op.get();
        } catch (RuntimeException e) {
            // 중지가 끊은 실행은 문장의 오류가 아니다 — 오류로 알리면 문장을 고쳐 다시 돌릴 거리로 읽힌다.
            if (turnCancel != null && turnCancel.isCancelled()) {
                return ToolResponse.error(ToolResponse.INTERNAL_ERROR, CancelMessages.OPERATOR);
            }
            throw e;
        }
    }

    private String tryOut(ToolState state, ListDocumentsArgs args) {
        DocumentQueryDtos.SaveRequest request = new DocumentQueryDtos.SaveRequest(null, null, args.sql(),
                args.universeSourceId(), null, null);
        DocumentQueryDtos.Preview preview;
        if (args.id() != null) {
            Long universeId = UniverseScope.universeIdOf(state, settingService);
            if (universeId == null) {
                return UniverseScope.notConfigured(state);
            }
            // 화면의 미리보기는 기존 문장을 모른다 — 은퇴할 수는 그 문장을 짚어야 나온다. 문장이 이 Version 에 있는지는 컨트롤러가 잰다.
            documents.get(args.id(), state.getVersionId());
            preview = queries.previewEdit(universeId, state.getVersionId(), args.id(), request, state.getUserId());
        } else {
            if (args.universeSourceId() == null) {
                return ToolResponse.error(ToolResponse.MISSING_ARGUMENT,
                        "universeSourceId is required for a new statement — from view documentQueries dbSources");
            }
            preview = dataOf(documents.preview(state.getVersionId(), request));
        }
        return ToolResponse.success(previewData(preview));
    }

    /** 카드도 같은 모양으로 시험 실행을 싣는다. */
    static Map<String, Object> previewData(DocumentQueryDtos.Preview p) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("keyColumns", p.keyColumns());
        data.put("hasUpdatedAt", p.hasUpdatedAt());
        data.put("contextColumns", p.contextColumns());
        data.put("documents", p.documents());
        data.put("documentsCapped", p.documentsCapped());
        data.put("duplicateKeys", p.duplicateKeys());
        data.put("nullKeyRows", p.nullKeyRows());
        data.put("retiring", p.retiring());
        data.put("warnings", p.warnings());
        List<Map<String, Object>> samples = new ArrayList<>();
        for (DocumentQueryDtos.Sample s : p.samples() == null ? List.<DocumentQueryDtos.Sample>of() : p.samples()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", s.key());
            if (s.error() != null) {
                row.put("error", s.error());
            } else if (s.body() != null && s.body().length() > SAMPLE_CHARS) {
                row.put("body", s.body().substring(0, SAMPLE_CHARS));
                row.put("bodyCut", true);
                row.put("bodyChars", s.body().length());
            } else {
                row.put("body", s.body());
            }
            samples.add(row);
        }
        data.put("samples", samples);
        data.values().removeIf(Objects::isNull);
        return data;
    }

    private static Map<String, Object> summary(DocumentQueryDtos.View v) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("id", v.id());
        row.put("name", v.name());
        row.put("description", v.description());
        row.put("universeSourceId", v.universeSourceId());
        row.put("operator", v.operatorUserId());
        row.put("keyColumns", v.keyColumns());
        row.put("hasUpdatedAt", v.hasUpdatedAt());
        row.put("lastRunStatus", v.lastRunStatus());
        row.put("lastRunMessage", v.lastRunMessage());
        row.put("lastRunAt", v.lastRunAt());
        row.put("standingDocuments", v.standingDocuments());
        row.put("retiredDocuments", v.retiredDocuments());
        row.values().removeIf(Objects::isNull);
        return row;
    }

    private static int attention(DocumentQueryDtos.DocumentView d) {
        if ("RETIRED".equals(d.state())) return 3;
        if (Document.INDEX_FAILED.equals(d.indexState())) return 0;
        return Document.INDEX_INDEXED.equals(d.indexState()) ? 2 : 1;
    }

    static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
