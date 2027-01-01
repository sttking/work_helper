package com.daquv.quvi.service.audit;

import java.io.IOException;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import com.daquv.quvi.dto.audit.AuditLogCondition;
import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.repository.AuditLogQueryRepository;
import com.daquv.quvi.service.sql.TableExportWriter;

import lombok.RequiredArgsConstructor;

/**
 * Audit Log 의 줄을 그대로 담은 CSV·xlsx 파일 — 읽는 사람의 범위({@link AuditLogReadScope})로, 오래된 줄부터, 저장된 칸 전부를 싣는다.
 * 요약하거나 접지 않는다: 에이전트의 요약 없이 기록을 확인하는 길이다.
 */
@Component
@RequiredArgsConstructor
public class AuditLogFile {

    /** 한 파일의 줄 상한 — 다른 내려받기와 같다. 넘으면 앞의 이만큼만 싣고 파일명에 {@code _first<상한>} 을 단다. */
    public static final int MAX_ROWS = 100_000;

    private static final int BATCH_ROWS = 500;
    private static final String NAME = "audit_log";

    /**
     * 파일의 칸과 그 순서 — 칸 목록은 여기 하나다. 줄에 칸이 늘면 여기에 더한다(머리글은 ReadAuditLog 의 필드 이름과 같다). 이미 있는
     * 칸의 이름·순서를 바꾸면 파일을 칸 위치로 받아 가는 밖의 시스템이 조용히 다른 칸을 읽는다 — 새 칸은 끝에 붙인다.
     */
    public static final List<Column> COLUMNS = List.of(
            new Column("auditLogId", AuditLog::getAuditLogId),
            new Column("loggedAt", row -> row.getLoggedAt() == null ? null
                    : row.getLoggedAt().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)),
            new Column("actor", AuditLog::getActor),
            new Column("action", AuditLog::getAction),
            new Column("actionKind", row -> AuditActionKind.of(row.getAction(), row.getRequestSummary()).name()),
            new Column("target", AuditLog::getTarget),
            new Column("allowed", AuditLog::isAllowed),
            new Column("reason", AuditLog::getReason),
            new Column("requestSummary", AuditLog::getRequestSummary),
            new Column("clientIp", AuditLog::getClientIp),
            new Column("channel", AuditLog::getChannel),
            new Column("requestId", AuditLog::getRequestId),
            new Column("userAgent", AuditLog::getUserAgent),
            new Column("tokenId", AuditLog::getTokenId),
            new Column("actingClient", AuditLog::getActingClient),
            new Column("universeId", AuditLog::getUniverseId));

    public record Column(String name, Function<AuditLog, Object> value) {}

    /** 계약: {@code body} 는 한 번 부른다 — 임시 파일을 그 안에서 지우므로, 부르지 않으면 파일이 남는다. */
    public record Made(String fileName, String contentType, StreamingResponseBody body) {}

    private final AuditLogQueryRepository queryRepository;
    private final AuditLogReadScope readScope;

    /**
     * 요청 thread 에서 부른다(읽는 사람과 그 범위를 그 신원으로 정한다). 읽는 역할이 없으면 NOT_AUTHORIZED 로 거절한다.
     *
     * @param format {@code csv} 또는 {@code xlsx}
     */
    // 한 transaction 으로 감싸지 않는다 — 묶음마다 따로 읽어야 읽은 줄이 persistence context 에 쌓이지 않는다. 감싸면 상한까지의 줄
    // 전부가 응답이 끝날 때까지 힙에 남는다.
    public Made make(AuditLogCondition filters, String format) {
        AuditLogCondition condition = readScope.narrow(filters);
        // writer 는 생기는 순간 임시 파일을 쥔다 — 거절이 먼저다.
        TableExportWriter writer = TableExportWriter.of(format, NAME);
        try {
            boolean truncated = writeRows(condition, writer);
            String fileName = NAME + (truncated ? "_first" + MAX_ROWS : "") + "." + writer.extension();
            return new Made(fileName, writer.contentType(), out -> {
                try {
                    writer.finish(out);
                } catch (RuntimeException | IOException e) {
                    writer.discard();
                    throw e;
                }
            });
        } catch (RuntimeException e) {
            writer.discard();
            throw e;
        }
    }

    // 상한보다 한 줄 더 있으면 잘린 것이다 — 그 줄은 싣지 않는다.
    private boolean writeRows(AuditLogCondition condition, TableExportWriter writer) {
        try {
            writer.onHeader(COLUMNS.stream().map(c -> new ColumnHeader(c.name(), null, null, null)).toList());
            return writeBatches(condition, writer);
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            // 파일 writer 의 칸 쓰기는 checked 예외를 선언만 한다 — 임시 파일 쓰기 실패다.
            throw new IllegalStateException("Audit Log 파일을 쓰지 못했다", e);
        }
    }

    private boolean writeBatches(AuditLogCondition condition, TableExportWriter writer) throws Exception {
        int written = 0;
        AuditLog last = null;
        while (written < MAX_ROWS) {
            List<AuditLog> batch = queryRepository.oldestFirst(condition, last, Math.min(BATCH_ROWS, MAX_ROWS - written));
            if (batch.isEmpty()) {
                return false;
            }
            List<Object[]> rows = new ArrayList<>(batch.size());
            for (AuditLog line : batch) {
                rows.add(COLUMNS.stream().map(c -> c.value().apply(line)).toArray());
            }
            writer.onBatch(rows);
            written += batch.size();
            last = batch.get(batch.size() - 1);
        }
        return !queryRepository.oldestFirst(condition, last, 1).isEmpty();
    }
}
