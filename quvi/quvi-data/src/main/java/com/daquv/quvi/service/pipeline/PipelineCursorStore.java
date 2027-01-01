package com.daquv.quvi.service.pipeline;

import com.daquv.quvi.dto.pipeline.PipelineDefinition.Column;
import com.daquv.quvi.dto.pipeline.PipelineDefinition.NeutralType;
import com.daquv.quvi.entity.PipelineCursor;
import com.daquv.quvi.repository.PipelineCursorRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.Locale;
import java.util.Optional;

/**
 * Stream 마다의 cursor(DP-I13). 옮기는 것은 그 Stream 의 적재가 바꿔 끼운 뒤뿐이라, 실패한 Stream 의 cursor 는 제자리다. 같은
 * Pipeline 의 실행은 겹치지 않으므로(실행 중 표시) 한 행을 두고 다투는 쓰기가 없다.
 */
@Component
@RequiredArgsConstructor
public class PipelineCursorStore {

    private final PipelineCursorRepository repo;

    public Optional<String> read(Long pipelineId, String streamTable) {
        return repo.findByPipelineIdAndStreamTable(pipelineId, streamTable).map(PipelineCursor::getCursorValue);
    }

    public void move(Long pipelineId, String streamTable, String value, Long runId) {
        PipelineCursor c = repo.findByPipelineIdAndStreamTable(pipelineId, streamTable)
                .orElseGet(() -> PipelineCursor.builder().pipelineId(pipelineId).streamTable(streamTable).build());
        c.setCursorValue(value);
        c.setPipelineRunId(runId);
        c.setUpdatedAt(LocalDateTime.now());
        repo.save(c);
    }

    public void clear(Long pipelineId, String streamTable) {
        repo.findByPipelineIdAndStreamTable(pipelineId, streamTable).ifPresent(repo::delete);
    }

    /**
     * 옛 cursor 를 지우고, 테이블에 일부만 있어 다음 실행이 처음부터 받아야 한다고 적는다 — 값이 빈 행이 그 표시다. {@link #move} 나
     * {@link #clear} 가 지운다.
     */
    public void markRefill(Long pipelineId, String streamTable, Long runId) {
        move(pipelineId, streamTable, null, runId);
    }

    public boolean needsRefill(Long pipelineId, String streamTable) {
        return repo.findByPipelineIdAndStreamTable(pipelineId, streamTable)
                .filter(c -> c.getCursorValue() == null).isPresent();
    }

    public void deleteAll(Long pipelineId) {
        repo.deleteByPipelineId(pipelineId);
    }

    /**
     * 둘 중 칸 type 으로 견줘 큰 것 — 하나가 비었으면 다른 하나. 둘 다 저장하는 모양({@link #normalized})이어야 한다.
     *
     * @throws PipelineRunFailure 한쪽이 칸 type 으로 읽히지 않을 때 — 어느 쪽을 골라도 레코드를 건너뛰거나 다시 싣는다
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static String larger(Column cursorColumn, String a, String b) {
        if (a == null) return b;
        if (b == null) return a;
        return ((Comparable) valueOf(cursorColumn, a)).compareTo(valueOf(cursorColumn, b)) >= 0 ? a : b;
    }

    /** {@code value} 가 {@code cursor} 보다 큰가 — 같은 값은 이미 실은 것이다. 둘 다 저장하는 모양이어야 한다. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static boolean past(Column cursorColumn, String value, String cursor) {
        return ((Comparable) valueOf(cursorColumn, value)).compareTo(valueOf(cursorColumn, cursor)) > 0;
    }

    /**
     * 사람이 적은 cursor(처음 값)를 저장하는 모양으로 — 칸의 format 으로 적었든 저장하는 모양으로 적었든 읽는다. 저장하는 모양은
     * {@link RecordTransformer#textOf}: 수는 그 숫자, 날짜는 ISO, 시각은 초까지 적은 ISO.
     *
     * @throws PipelineRunFailure 칸 type 으로 읽히지 않을 때
     */
    public static String normalized(Column cursorColumn, String text) {
        if (text == null) return null;
        Object typed = RecordTransformer.convertText(cursorColumn, text);
        return RecordTransformer.textOf(typed != null ? typed : valueOf(cursorColumn, text));
    }

    /** 대상 테이블에서 읽은 cursor 칸의 가장 큰 값을 저장하는 모양으로 — 대상이 비었으면 비어 있다. */
    public static Optional<String> fromTarget(Object v) {
        if (v == null) return Optional.empty();
        if (v instanceof BigDecimal d) return Optional.of(d.stripTrailingZeros().toPlainString());
        if (v instanceof Timestamp t) return Optional.of(RecordTransformer.textOf(t.toLocalDateTime()));
        if (v instanceof Date d) return Optional.of(d.toLocalDate().toString());
        if (v instanceof OffsetDateTime t) return Optional.of(RecordTransformer.textOf(t.toLocalDateTime()));
        return Optional.of(RecordTransformer.textOf(v));
    }

    /**
     * {@code ${cursor}} 에 싣는 실행 변수 — 원천이 그 칸을 주는 모양으로. format 이 있는 날짜·시각 칸은 원천에서 그 format 의 글이라
     * 글로, 나머지는 주소·inline 문장에는 저장하는 모양의 글로, bind 에는 칸 type 의 값으로 싣는다(PostgreSQL 은 {@code bigint >
     * varchar} 를 거절한다). 비었으면 비운 채다.
     */
    public static RunVariables carry(RunVariables vars, Column cursorColumn, String cursor) {
        if (cursorColumn == null || cursor == null) return vars;
        Object v = valueOf(cursorColumn, cursor);
        String format = cursorColumn.format();
        boolean formatted = format != null && !format.isBlank()
                && (cursorColumn.type() == NeutralType.DATE || cursorColumn.type() == NeutralType.TIMESTAMP);
        if (formatted) {
            String text = DateTimeFormatter.ofPattern(format).format((TemporalAccessor) v);
            return vars.withCursor(text, text);
        }
        Object bound = switch (cursorColumn.type()) {
            case TEXT -> cursor;
            case INTEGER, BIGINT -> ((BigDecimal) v).longValueExact();
            case DECIMAL -> v;
            case DOUBLE -> ((BigDecimal) v).doubleValue();
            case BOOLEAN -> v;
            // java.time 을 받지 않는 드라이버가 남아 있다 — JDBC 의 날짜·시각 type 으로 싣는다.
            case DATE -> Date.valueOf((LocalDate) v);
            case TIMESTAMP -> Timestamp.valueOf((LocalDateTime) v);
        };
        return vars.withCursor(cursor, bound);
    }

    // 저장하는 모양의 글을 견줄 값으로. 수는 BigDecimal 로 견준다 — 대상의 MAX 는 드라이버마다 Long·BigDecimal 로 온다. 날짜 칸은
    // 시각 글도 읽는다: Oracle 의 DATE 는 MAX 가 Timestamp 로 온다.
    private static Object valueOf(Column c, String text) {
        try {
            String t = text.trim();
            return switch (c.type()) {
                case TEXT -> text;
                case INTEGER, BIGINT, DECIMAL, DOUBLE -> new BigDecimal(t);
                case BOOLEAN -> switch (t.toLowerCase(Locale.ROOT)) {
                    case "true", "1" -> Boolean.TRUE;
                    case "false", "0" -> Boolean.FALSE;
                    default -> throw new IllegalArgumentException();
                };
                case DATE -> t.length() > 10 ? LocalDateTime.parse(t.replace(' ', 'T')).toLocalDate() : LocalDate.parse(t);
                case TIMESTAMP -> t.length() == 10 ? LocalDate.parse(t).atStartOfDay()
                        : LocalDateTime.parse(t.replace(' ', 'T'));
            };
        } catch (RuntimeException e) {
            // 값은 적지 않는다 — 실패 사유는 agent 에게도 간다.
            throw new PipelineRunFailure("cursor 칸 '" + c.name() + "' 의 값을 " + SourceShape.typeName(c)
                    + " 로 읽지 못해 cursor 를 견줄 수 없습니다 — 처음 값은 칸의 format 이나 ISO 로 적습니다.");
        }
    }
}
