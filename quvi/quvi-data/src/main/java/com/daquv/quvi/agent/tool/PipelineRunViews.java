package com.daquv.quvi.agent.tool;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.settings.SettingAction;
import com.daquv.quvi.agent.tool.settings.SettingField;
import com.daquv.quvi.controller.PipelineController;
import com.daquv.quvi.dto.common.BaseResponse;
import com.daquv.quvi.dto.pipeline.PipelineRunState;
import com.daquv.quvi.dto.pipeline.PipelineView;

/**
 * ReadPipelines view runs·run·quarantine — Pipelines 화면의 실행 기록 탭과 격리된 행 탭을 그 화면과 같은 컨트롤러로. 격리된 행의
 * 원본은 컨트롤러가 이미 싣지 않거나 암호화해 싣는 칸을 가린 것이다.
 */
public class PipelineRunViews implements SettingAreaPart {

    static final String RUNS = "runs";
    static final String RUN = "run";
    static final String QUARANTINE = "quarantine";
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;

    private final PipelineController controller;

    public PipelineRunViews(PipelineController controller) {
        this.controller = controller;
    }

    @Override
    public String area() {
        return "pipelines";
    }

    @Override
    public List<SettingAction> views() {
        SettingField pipeline = SettingField.of("pipelineId", "integer").requiredOnAdd()
                .note("A Pipeline id from ReadPipelines");
        SettingField runId = SettingField.of("runId", "integer").requiredOnAdd()
                .note("A run id from view runs or a Pipeline's recent runs");
        return List.of(
                new SettingAction(RUNS, "One Pipeline's runs, newest first, filtered by result and by start date "
                        + "(KST, from and to inclusive): items with id, trigger (what started it), startedBy, "
                        + "startedAt, endedAt, state, rowsFetched, rowsLoaded, rowsQuarantined, rowsFiltered (records the "
                        + "Stream's row filter left out, not quarantined), rowsRounded and rowsNulled (loaded records in "
                        + "which a decimal column's overflow policy rounded a value or nulled it out), slicesEmpty (HTTP "
                        + "fetches a response rule ended with no records, allowed rather than failed), failureReason, errorId "
                        + "and replayable; total, page and size.", List.of(pipeline,
                        SettingField.of("state", "string").oneOf(Arrays.stream(PipelineRunState.values())
                                .map(Enum::name).toList()),
                        SettingField.of("from", "string").note("yyyy-MM-dd"),
                        SettingField.of("to", "string").note("yyyy-MM-dd"),
                        SettingField.of("page", "integer").note("0-based, default 0"),
                        SettingField.of("size", "integer").note("Default " + DEFAULT_SIZE + ", 1 to " + MAX_SIZE))),
                new SettingAction(RUN, "One run in full: what started it, its period or upstream run, and per Stream "
                        + "the state, raw pages, rows fetched, loaded, quarantined, filtered out by its row filter, rounded and "
                        + "nulled out by a decimal column's overflow policy, the "
                        + "cursor it moved, and the "
                        + "failure reason with its error id.", List.of(pipeline, runId)),
                new SettingAction(QUARANTINE, "Where one run quarantined records instead of loading them: per "
                        + "record its id, Stream, page, record number, the column and why it failed — not the record "
                        + "itself, which is customer data the Pipelines screen shows. EditPipelines op replay with "
                        + "that run id spreads them again from the raw.", List.of(pipeline, runId,
                        SettingField.of("stream", "string").note("A Stream's table; empty for every Stream"))));
    }

    @Override
    public String view(ToolState state, Long universeId, String view, Map<String, Object> filters,
                       Integer offset) {
        Long pipelineId = longOf(filters, "pipelineId");
        if (pipelineId == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "filters.pipelineId is required — a Pipeline id "
                    + "from ReadPipelines.");
        }
        try {
            return switch (view) {
                case RUNS -> {
                    int size = intOf(filters, "size", DEFAULT_SIZE);
                    if (size < 1 || size > MAX_SIZE) {
                        yield ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "size is 1 to " + MAX_SIZE + ".");
                    }
                    PipelineRunState runState = filters.get("state") == null ? null
                            : PipelineRunState.valueOf(String.valueOf(filters.get("state")).strip());
                    yield ReadToolResponse.read(view, offset, () -> dataOf(controller.runs(pipelineId, runState,
                            dateOf(filters, "from"), dateOf(filters, "to"), intOf(filters, "page", 0), size)));
                }
                case RUN, QUARANTINE -> {
                    Long runId = longOf(filters, "runId");
                    if (runId == null) {
                        yield ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "filters.runId is required — a run id "
                                + "from view runs.");
                    }
                    Object stream = filters.get("stream");
                    yield ReadToolResponse.read(view, offset, () -> RUN.equals(view)
                            ? dataOf(controller.run(pipelineId, runId))
                            : withoutRecords(dataOf(controller.quarantined(pipelineId, runId,
                                    stream == null || String.valueOf(stream).isBlank() ? null : String.valueOf(stream)))));
                }
                default -> throw new IllegalStateException(view);
            };
        } catch (IllegalArgumentException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "A filter of view " + view + " is not in its "
                    + "form: " + e.getMessage() + " — dates are yyyy-MM-dd, ids and page numbers integers.");
        }
    }

    // 격리된 레코드의 원문은 고객 데이터라 agent 에게 주지 않는다(DP-C1) — 어디서 왜 걸렸는지만.
    private static List<Map<String, Object>> withoutRecords(List<PipelineView.QuarantineView> rows) {
        if (rows == null) {
            return List.of();
        }
        return rows.stream().map(q -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", q.id());
            row.put("runId", q.runId());
            row.put("streamTable", q.streamTable());
            row.put("page", q.page());
            row.put("recordNo", q.recordNo());
            row.put("column", q.column());
            row.put("reason", q.reason());
            return row;
        }).toList();
    }

    private static Long longOf(Map<String, Object> filters, String key) {
        Object v = filters.get(key);
        if (v == null || String.valueOf(v).isBlank()) {
            return null;
        }
        return v instanceof Number n ? n.longValue() : Long.valueOf(String.valueOf(v).strip());
    }

    private static int intOf(Map<String, Object> filters, String key, int fallback) {
        Long v = longOf(filters, key);
        return v == null ? fallback : v.intValue();
    }

    private static LocalDate dateOf(Map<String, Object> filters, String key) {
        Object v = filters.get(key);
        try {
            return v == null || String.valueOf(v).isBlank() ? null : LocalDate.parse(String.valueOf(v).strip());
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(key + " `" + v + "`");
        }
    }

    private static <T> T dataOf(ResponseEntity<? extends BaseResponse<T>> response) {
        return response.getBody() == null ? null : response.getBody().getData();
    }
}
