package com.daquv.quvi.service.issue;

import com.daquv.quvi.util.ProductZone;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** QuFeed Issue 와 그 댓글의 글 — 보낼 때 남기는 쪽과 응답이 남기는 쪽이 같은 꼴로 쓴다. */
public final class QuFeedIssueText {

    private static final ZoneId KST = ProductZone.ZONE;
    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private QuFeedIssueText() {
    }

    public static String kst(long epochSecond) {
        return AT.format(Instant.ofEpochSecond(epochSecond).atZone(KST));
    }

    /** @param triggerName null 이면 싣지 않는다 */
    public static String threadTitle(String recipient, String triggerName) {
        return "Notification — " + recipient
                + (triggerName == null || triggerName.isBlank() ? "" : " · " + triggerName.strip());
    }

    /** @param triggerId null 이면 Trigger 의 turn 밖에서 보낸 알림의 Issue 다 */
    public static String threadBody(String recipient, String triggerId, String triggerName) {
        String from = triggerId == null ? "Conversation Trigger 밖에서 보낸 알림"
                : "Conversation Trigger " + (triggerName == null || triggerName.isBlank() ? "" : triggerName.strip() + " ")
                        + "(" + triggerId + ")";
        return "[Notification] 받는 곳 " + recipient + " · " + from
                + "\n\n이 받는 곳에 나간 알림이 한 줄씩 댓글로 쌓이고, 받은 사람이 [응답하기] 로 남긴 응답도 댓글이 된다.";
    }

    /**
     * @param subject null 이면 싣지 않는다 — 응답이 여는 쪽은 알림의 제목·글을 모른다
     * @param sql     null 이면 싣지 않는다
     */
    public static String body(String recipient, long sentAt, String caller, String subject, String message,
                              List<String> columns, List<Object[]> rows, String sql) {
        StringBuilder body = new StringBuilder("[Notification] 받는 곳 ").append(recipient)
                .append(" · 보낸 시각 ").append(kst(sentAt))
                .append(" · Notification 을 부른 사람 ").append(caller);
        if (subject != null && !subject.isBlank()) {
            body.append("\n\n[제목] ").append(subject.strip());
        }
        if (message != null && !message.isBlank()) {
            body.append("\n\n[글]\n").append(message.strip());
        }
        if (rows != null && !rows.isEmpty()) {
            body.append("\n\n[근거 표]\n").append(table(columns, rows));
        }
        if (sql != null && !sql.isBlank()) {
            body.append("\n\n[SQL Query]\n").append(sql);
        }
        return body.toString();
    }

    public static String table(List<String> columns, List<Object[]> rows) {
        StringBuilder sb = new StringBuilder(String.join(" | ", columns));
        for (Object[] row : rows) {
            sb.append('\n');
            for (int i = 0; i < row.length; i++) {
                if (i > 0) {
                    sb.append(" | ");
                }
                sb.append(row[i] == null ? "" : row[i].toString());
            }
        }
        return sb.toString();
    }
}
