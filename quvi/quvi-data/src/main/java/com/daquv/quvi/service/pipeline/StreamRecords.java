package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.Stream;
import com.daquv.quvi.dto.pipeline.PipelineSourceKind;
import com.daquv.quvi.entity.PipelineRunStream;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 한 Stream 의 레코드 간 변환이 읽는 다른 Stream 의 레코드(DP-I32). 다른 Stream 이 자기 단계를 거쳐 남긴 레코드를 준다 — 이번 실행이
 * 받은 원본에서, replay 이면 원본을 받은 실행의 원본에서, 이번 실행에 들지 않았거나 증분인 Stream 은 그 테이블에 있는 대로. 테이블에서
 * 읽은 행은 이 Stream 의 원본 곁에 남겨 replay 가 같은 행을 읽는다(DP-I6).
 */
final class StreamRecords implements RecordSteps.Others {

    // 읽은 테이블의 행을 원본에 두는 쪽의 크기 — 쪽 0 은 쪽 수다.
    private static final int KEPT_PAGE_ROWS = 5000;

    /** 그 Stream 의 테이블에 있는 대로의 행 — 칸 이름이 field 인 레코드. */
    interface Table {
        List<JsonNode> rows(Stream other);
    }

    private final ObjectMapper json;
    private final PipelineDefinitionStore store;
    private final PipelineSourceKind kind;
    private final PipelineDefinition def;
    private final Stream reader;
    private final Long runId;
    private final Long rawRun;
    private final boolean replay;
    private final Set<String> inRun;
    private final Function<String, PipelineRunStream> rawOf;
    private final Table table;
    private final long maxRows;
    private final Map<String, List<StepRow>> memo = new HashMap<>();

    /**
     * @param rawRun 원본을 읽을 실행 — replay 는 원본을 받은 실행, 아니면 이 실행
     * @param inRun  이 실행이 돌리는 Stream 들의 table 이름
     * @param rawOf  그 Stream 의 {@code rawRun} 에서의 원본 기록
     */
    StreamRecords(ObjectMapper json, PipelineDefinitionStore store, PipelineSourceKind kind, PipelineDefinition def,
                  Stream reader, Long runId, Long rawRun, boolean replay, Set<String> inRun,
                  Function<String, PipelineRunStream> rawOf, Table table, long maxRows) {
        this.json = json;
        this.store = store;
        this.kind = kind;
        this.def = def;
        this.reader = reader;
        this.runId = runId;
        this.rawRun = rawRun;
        this.replay = replay;
        this.inRun = inRun;
        this.rawOf = rawOf;
        this.table = table;
        this.maxRows = maxRows;
    }

    /** 이 Stream 이 다른 Stream 의 테이블을 있는 대로 읽는 경우 — 그 Stream 이 이번 실행에 들지 않았거나 증분이다(DP-I32 행 4·5). */
    static boolean readsTable(Stream other, boolean inRun) {
        return !inRun || other.syncModeOrDefault().incremental();
    }

    @Override
    public List<StepRow> records(String name) {
        return memo.computeIfAbsent(name, this::read);
    }

    private List<StepRow> read(String name) {
        Stream other = def.streamsOrEmpty().stream().filter(s -> name.equals(s.table())).findFirst()
                .orElseThrow(() -> new PipelineRunFailure("읽을 Stream " + name + " 이(가) 정의에 없습니다."));
        String kept = reader.table() + "#" + name;
        if (replay) {
            if (store.readPage(rawRun, kept, 0) != null) return keptRows(kept);
            return fromRaw(other, "replay");
        }
        if (readsTable(other, inRun.contains(name))) {
            List<StepRow> rows = new ArrayList<>();
            int no = 0;
            for (JsonNode row : table.rows(other)) rows.add(new StepRow(row, Map.of(), 0, ++no));
            keep(kept, rows);
            return rows;
        }
        return fromRaw(other, "run");
    }

    // 테이블에서 읽은 행 — 쪽 0 은 쪽 수, 쪽 1.. 은 한 줄에 행 하나인 JSON 이다.
    private void keep(String kept, List<StepRow> rows) {
        int pages = (rows.size() + KEPT_PAGE_ROWS - 1) / KEPT_PAGE_ROWS;
        for (int p = 0; p < pages; p++) {
            StringBuilder body = new StringBuilder();
            for (StepRow r : rows.subList(p * KEPT_PAGE_ROWS, Math.min(rows.size(), (p + 1) * KEPT_PAGE_ROWS))) {
                body.append(r.node().toString()).append('\n');
            }
            store.writePage(runId, kept, p + 1, body.toString());
        }
        store.writePage(runId, kept, 0, String.valueOf(pages));
    }

    private List<StepRow> keptRows(String kept) {
        int pages = Integer.parseInt(store.readPage(rawRun, kept, 0).strip());
        List<StepRow> rows = new ArrayList<>();
        for (int p = 1; p <= pages; p++) {
            String body = store.readPage(rawRun, kept, p);
            if (body == null) throw new PipelineRunFailure("실행 " + rawRun + " 의 읽은 테이블 원본을 열 수 없어 replay 하지 않습니다.");
            for (JsonNode node : RecordTransformer.recordNodes(json, body, p, false, null)) {
                rows.add(new StepRow(node, Map.of(), 0, rows.size() + 1));
            }
        }
        return rows;
    }

    private List<StepRow> fromRaw(Stream other, String why) {
        PipelineRunStream raw = rawOf.apply(other.table());
        if (raw == null || !raw.isRawComplete()) {
            throw new PipelineRunFailure("Stream " + other.table() + " 의 원본이 " + (replay ? "실행 " + rawRun + " 에 없거나 " : "")
                    + "끝까지 받지 못한 것이라 " + (replay ? "replay 하지 않습니다." : "읽지 않습니다."));
        }
        boolean fromHttp = kind != PipelineSourceKind.DB;
        String recordsPath = PipelineStreams.recordsPath(kind,
                kind == PipelineSourceKind.HTTP ? PipelineStreams.http(def.http(), other) : null, other);
        RecordTransformer filter = new RecordTransformer(json, List.of(), List.of(), List.of(), recordsPath,
                other.rowFilter(), other.readsBlankTextAsNull(), !fromHttp);
        boolean carriesValue = other.columnsOrEmpty().stream().anyMatch(PipelineDefinition.Column::carriesSliceValue);
        List<StepRow> rows = new ArrayList<>();
        for (int page = 1; page <= raw.getRawPages(); page++) {
            String body = store.readPage(rawRun, other.table(), page);
            if (body == null) {
                throw new PipelineRunFailure("Stream " + other.table() + " 의 원본 " + page + "쪽을 열 수 없어 읽지 않습니다.");
            }
            Map<String, String> values = carriesValue ? store.readPageValues(rawRun, other.table(), page) : Map.of();
            int no = 0;
            for (JsonNode node : RecordTransformer.recordNodes(json, body, page, fromHttp, recordsPath)) {
                no++;
                try {
                    if (filter.passesRowFilter(node)) rows.add(new StepRow(node, values, page, no));
                } catch (RecordExpression.Unevaluable e) {
                    // 그 Stream 이 싣지 못하는 레코드는 다른 Stream 도 읽지 않는다.
                }
                if (rows.size() > maxRows) {
                    throw new PipelineRunFailure("Stream " + other.table() + " 의 레코드가 Stream 하나의 상한(" + maxRows
                            + "건)을 넘어 읽지 않습니다.");
                }
            }
        }
        if (other.recordStepsOrEmpty().isEmpty()) return rows;
        StreamRecords nested = new StreamRecords(json, store, kind, def, other, runId, rawRun, replay, inRun, rawOf,
                table, maxRows);
        return new RecordSteps(other.recordStepsOrEmpty(), !fromHttp, other.readsBlankTextAsNull(), maxRows)
                .apply(rows, nested).rows();
    }
}
