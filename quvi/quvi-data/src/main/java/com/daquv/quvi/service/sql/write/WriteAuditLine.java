package com.daquv.quvi.service.sql.write;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.query.ExecutionRewrite;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.audit.AuditLogService;
import com.daquv.quvi.service.sql.SqlExecutor;
import com.daquv.quvi.util.JsonMappers;

import lombok.RequiredArgsConstructor;

/**
 * 읽기 전용이 아닌 문장을 ExecuteSql·Data Endpoint 가 받을 때마다 남는 Audit Log 한 줄 — 거절·물음·거절한 답·실행. 부른 자리가 조회를 남기든 말든
 * 남는다: 화면이 본 적 없는 쓰기일수록 이 줄 말고는 기록이 없다. 행위자는 정한 사람이고, 거절된 쓰기는 청한 사람이다.
 */
@Service
@RequiredArgsConstructor
public class WriteAuditLine {

    // 요약 칸의 한도 안에서 판정의 재료(결정·거절 줄·까닭)가 잘리지 않게, 긴 것(문장·분해·요약)은 이만큼에서 자른다.
    private static final int STATEMENT_CHARS = 600;
    private static final int BRIEF_CHARS = 300;

    private final AuditLogService auditLogService;

    /** @param row 거절한 SX-C6 의 줄 — 0 이면 표의 줄이 아닌 거절(쓰기를 돌릴 수 없는 transport) */
    public void refused(String requester, String target, String sql, int readOnlyRow, String readOnlyReason, int row,
                        String reason) {
        refused(requester, target, sql, readOnlyRow, readOnlyReason, row, reason, WriteTrail.NONE);
    }

    public void refused(String requester, String target, String sql, int readOnlyRow, String readOnlyReason, int row,
                        String reason, WriteTrail trail) {
        Map<String, Object> summary = base("refused", sql, readOnlyRow, readOnlyReason, trail);
        summary.put("refusedBy", row > 0 ? "SX-C6 row " + row : "transport");
        write(requester, target, false, reason, summary);
    }

    public void asked(String requester, String target, String sql, int readOnlyRow, String readOnlyReason,
                      Map<String, Object> writeBreakdown) {
        asked(requester, target, sql, readOnlyRow, readOnlyReason, writeBreakdown, WriteTrail.NONE);
    }

    /** @param writeBreakdown 저장한 쓰기를 부를 때의 가벼운 물음이면 null — 문장은 만들 때 물었다 */
    public void asked(String requester, String target, String sql, int readOnlyRow, String readOnlyReason,
                      Map<String, Object> writeBreakdown, WriteTrail trail) {
        Map<String, Object> summary = base("asked", sql, readOnlyRow, readOnlyReason, trail);
        if (writeBreakdown != null) {
            summary.put("writeBreakdown", outline(writeBreakdown));
        }
        write(requester, target, true, null, summary);
    }

    /** @param readOnlyReason 판정을 다시 해 읽은 것 — 쓰기로 다시 읽히지 않았으면 null */
    public void declined(String decidedBy, String target, String sql, int readOnlyRow, String readOnlyReason,
                         String declineReason) {
        declined(decidedBy, target, sql, readOnlyRow, readOnlyReason, declineReason, WriteTrail.NONE);
    }

    public void declined(String decidedBy, String target, String sql, int readOnlyRow, String readOnlyReason,
                         String declineReason, WriteTrail trail) {
        Map<String, Object> summary = base("declined", sql, readOnlyRow, readOnlyReason, trail);
        if (declineReason != null && !declineReason.isBlank()) {
            summary.put("declineReason", cut(declineReason.strip(), BRIEF_CHARS));
        }
        write(decidedBy, target, true, declineReason, summary);
    }

    /** 저장한 쓰기(Data Endpoint)를 사람이 승인했다 — 아무것도 돌지 않았다. 그 뒤의 호출은 묻지 않고 이 승인으로 돈다. */
    public void approvedToSave(String decidedBy, String target, String sql, int readOnlyRow, String readOnlyReason,
                               WriteTrail trail) {
        Map<String, Object> summary = base("approved", sql, readOnlyRow, readOnlyReason, trail);
        summary.put("outcome", Map.of("result", "saved, not run"));
        write(decidedBy, target, true, null, summary);
    }

    public void ran(String decidedBy, String target, DbType dbType, String sql, int readOnlyRow, String readOnlyReason,
                    SqlExecutor.WriteRun run) {
        ran(decidedBy, target, dbType, sql, List.of(), readOnlyRow, readOnlyReason, run, WriteTrail.NONE);
    }

    /** @param rewrites {@code sql} 이 돈 글이 되기까지 바뀐 것 — 줄의 문장은 쓴 그대로라 이것 없이는 무엇이 돌았는지 모른다 */
    public void ran(String decidedBy, String target, DbType dbType, String sql, List<ExecutionRewrite> rewrites,
                    int readOnlyRow, String readOnlyReason, SqlExecutor.WriteRun run, WriteTrail trail) {
        Map<String, Object> summary = base("approved", sql, readOnlyRow, readOnlyReason, trail);
        putRewrites(summary, rewrites);
        Map<String, Object> outcome = new LinkedHashMap<>();
        if (run.committed()) {
            outcome.put("result", "committed");
            outcome.put("rowsChanged", run.rowsChanged());
            summary.put("outcome", outcome);
            write(decidedBy, target, true, null, summary);
            return;
        }
        WriteErrorKind kind = WriteErrorKind.of(run.error(), dbType);
        outcome.put("result", "rolled back");
        outcome.put("failedStatement", run.failedAt() + 1);
        outcome.put("errorKind", kind.wire());
        if (run.error() instanceof SqlExecutor.RowsChangedOverCap over) {
            outcome.put("rowsChanged", over.changed());
            outcome.put("resultRowCap", over.cap());
        }
        summary.put("outcome", outcome);
        write(decidedBy, target, false, kind.wire() + ": " + run.error().getMessage(), summary);
    }

    /** 승인한 쓰기가 엔진에 닿기 전·도중에 끊겼다 — 연결·transport 의 실패. */
    public void failed(String decidedBy, String target, DbType dbType, String sql, int readOnlyRow,
                       String readOnlyReason, Throwable error) {
        failed(decidedBy, target, dbType, sql, List.of(), readOnlyRow, readOnlyReason, error, WriteTrail.NONE);
    }

    public void failed(String decidedBy, String target, DbType dbType, String sql, List<ExecutionRewrite> rewrites,
                       int readOnlyRow, String readOnlyReason, Throwable error, WriteTrail trail) {
        Map<String, Object> summary = base("approved", sql, readOnlyRow, readOnlyReason, trail);
        putRewrites(summary, rewrites);
        WriteErrorKind kind = WriteErrorKind.of(error, dbType);
        summary.put("outcome", Map.of("result", "not run", "errorKind", kind.wire()));
        write(decidedBy, target, false, kind.wire() + ": " + error.getMessage(), summary);
    }

    private static Map<String, Object> base(String decision, String sql, int readOnlyRow, String readOnlyReason,
                                            WriteTrail trail) {
        WriteTrail known = trail == null ? WriteTrail.NONE : trail;
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("decision", decision);
        known.into(summary);
        if (readOnlyRow > 0) {
            summary.put("judgedBy", "SX-C3 row " + readOnlyRow);
        }
        if (readOnlyReason != null) {
            summary.put("readOnlyCheck", cut(readOnlyReason, BRIEF_CHARS));
        }
        summary.put("statement", cut(known.masked(sql), STATEMENT_CHARS));
        return summary;
    }

    private static void putRewrites(Map<String, Object> summary, List<ExecutionRewrite> rewrites) {
        if (rewrites != null && !rewrites.isEmpty()) {
            summary.put("rewrites", rewrites);
        }
    }

    // 한 문장에 한 줄 — 동사·대상과, 사람이 먼저 보는 것(바깥 효과·권한·못 읽은 조각)이 있는지만. 전부는 물음이 들고 있다.
    @SuppressWarnings("unchecked")
    private static List<String> outline(Map<String, Object> writeBreakdown) {
        List<String> lines = new ArrayList<>();
        if (writeBreakdown == null || !(writeBreakdown.get("statements") instanceof List<?> statements)) {
            return lines;
        }
        for (Object entry : statements) {
            if (!(entry instanceof Map<?, ?> raw)) {
                continue;
            }
            Map<String, Object> s = (Map<String, Object>) raw;
            StringBuilder line = new StringBuilder(String.valueOf(s.getOrDefault("action", "raw")));
            if (s.get("target") instanceof List<?> targets && !targets.isEmpty()) {
                line.append(' ').append(targets);
            }
            if (Boolean.TRUE.equals(s.get("every_row"))) {
                line.append(" every_row");
            }
            for (String key : List.of("outside_effects", "permission", "raw")) {
                if (s.get(key) instanceof List<?> list && !list.isEmpty()) {
                    line.append(' ').append(key);
                }
            }
            if (s.get("scale") != null) {
                line.append(" scale=").append(s.get("scale"));
            }
            lines.add(line.toString());
        }
        if (writeBreakdown.get("scale") != null && lines.size() == 1) {
            lines.set(0, lines.get(0) + " scale=" + writeBreakdown.get("scale"));
        }
        return lines;
    }

    private void write(String actor, String target, boolean allowed, String reason, Map<String, Object> summary) {
        String text = JsonMappers.DEFAULT.valueToTree(summary).toString();
        if (text.length() > AuditLog.MAX_SUMMARY_LENGTH) {
            // 판정의 재료가 앞에 있다 — 넘치면 문장을 더 줄여 그 재료를 남긴다.
            summary.put("statement", cut(String.valueOf(summary.get("statement")), STATEMENT_CHARS / 4));
            text = JsonMappers.DEFAULT.valueToTree(summary).toString();
        }
        if (text.length() > AuditLog.MAX_SUMMARY_LENGTH && summary.get("rewrites") instanceof List<?> rewrites) {
            // 그래도 넘치면 바뀐 것의 목록이 길다 — 잘린 JSON 대신 몇 건이었는지만 남기고 결과(outcome)를 지킨다.
            summary.remove("rewrites");
            summary.put("rewritesOmitted", rewrites.size());
            text = JsonMappers.DEFAULT.valueToTree(summary).toString();
        }
        auditLogService.recordAs(actor, AuditLogService.ACTION_WRITE, target, allowed, reason, text);
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return null;
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }
}
