package com.daquv.quvi.dto.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Pipeline 하나 — 목록에서는 {@code definition}·{@code runs}·{@code objects}·{@code streams} 가 비어 있다(DP-C2). 칸들은 마지막으로
 * 저장한 정의의 것이다. {@code state} 는 목록의 상태 하나 — WAITING·RUNNING, 그다음 OFF, 마지막 실행의 결과 순으로 먼저 맞는 것이다.
 * {@code definitionRevision} 은 저장·켬/끔마다 오른다 — 저장 카드는 띄울 때의 값을 들고 가 누를 때 견준다.
 */
public record PipelineView(
        Long id,
        String name,
        PipelineSourceKind sourceKind,
        Long targetDbSourceId,
        String targetDbSourceName,
        String targetSchema,
        String scheduleCron,
        boolean enabled,
        boolean sourceKeySet,
        String savedBy,
        OffsetDateTime savedAt,
        OffsetDateTime nextRunAt,
        int skippedCount,
        boolean running,
        RunView lastRun,
        PipelineDefinition definition,
        List<RunView> runs,
        List<ObjectView> objects,
        List<StreamView> streams,
        String state,
        Long upstreamPipelineId,
        String upstreamPipelineName,
        String operatorUserId,
        PipelineNotification notification,
        Integer freshnessMinutes,
        Long minutesSinceSuccess,
        boolean stale,
        long definitionRevision) {

    /** {@code trigger} 와 함께 시작 종류를 이룬다 — 누른 사람, replay 의 원래 실행·Stream, backfill 의 기간, 의존 실행의 앞 실행. */
    public record RunView(Long id, PipelineRunTrigger trigger, Long replayOfRunId, PipelineRunState state,
                          String runDate, String startedBy, OffsetDateTime startedAt, OffsetDateTime endedAt,
                          Long rowsLoaded, String failureReason, boolean replayable, List<StreamRunView> streams,
                          Long upstreamRunId, String targetStream, LocalDate periodFrom, LocalDate periodTo,
                          Long rowsFetched, Long rowsQuarantined, Long rowsFiltered, Long rowsRounded,
                          Long rowsNulled, Long slicesEmpty, String errorId) {
    }

    /** 실행 하나 안에서 Stream 하나가 한 일. {@code cursorValue} 는 이 실행이 옮긴 cursor 다. */
    public record StreamRunView(String table, PipelineRunState state, int rawPages, Long rowsFetched, Long rowsLoaded,
                                Long rowsQuarantined, Long rowsFiltered, Long rowsRounded, Long rowsNulled,
                                Long slicesEmpty, String cursorValue, String failureReason,
                                OffsetDateTime startedAt, OffsetDateTime endedAt, String errorId) {
    }

    public record RunPage(List<RunView> items, long total, int page, int size) {
    }

    /**
     * Stream 하나의 지금 — {@code addedFields}·{@code widened} 는 실행이 본 원천 모양의 바뀜(저장된 매핑에 없는 field, 넓힌 칸),
     * {@code generations} 는 되돌리기가 돌려놓을 수 있는 세대의 비켜 둔 시각(가장 늦은 것부터)이다.
     */
    public record StreamView(String table, SyncMode syncMode, List<String> keyColumns, String cursorColumn,
                             int columnCount, int notLoadedCount, int encryptedCount, String cursor,
                             List<String> addedFields, Map<String, Column> widened,
                             List<OffsetDateTime> generations, boolean adoptTable) {
    }

    /** {@code present} 는 대상을 마지막으로 읽은 때 보였는가 — 아직 읽지 않았으면 null. */
    public record ObjectView(Long id, Long pipelineId, String pipelineName, Long dbSourceId, String dbSourceName,
                             PipelineObjectKind kind, String schemaName, String objectName,
                             OffsetDateTime createdAt, String streamTable, OffsetDateTime setAsideAt,
                             Boolean present, Long rowCount, OffsetDateTime checkedAt, OffsetDateTime lastLoadAt) {
    }

    /** 격리한 레코드 하나 — {@code record} 는 싣지 않거나 암호화해 싣는 칸의 값을 가린 원문이다(DP-I16). */
    public record QuarantineView(Long id, Long runId, String streamTable, int page, int recordNo, String column,
                                 String reason, String record) {
    }
}
