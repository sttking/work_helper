package com.daquv.quvi.service.issue;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * agent 의 Notification 이 한 받는 곳에 나간 그대로 — 그 받는 곳의 QuFeed Issue 에 남긴 댓글 줄이 글과 따로 든다(text store
 * ISSUE_EVENT, "sent"). 댓글 글은 상한에서 잘리지만 이것은 행을 다 든다(보낸 근거 표가 이미 근거 표 최대 행에서 끊긴 것이다).
 *
 * @param columns     표에 보인 열 이름
 * @param columnNames {@code columns} 와 같은 순서의 SQL 열 이름 — 라벨이 붙은 열도 SQL 이름으로 찾게
 * @param rows        알림에 실린 행
 * @param rowCount    근거 답의 전체 행 수
 * @param sentAt      보낸 시각(KST)
 * @param caller      알림을 부른 사람 — 행은 이 사람의 권한으로 본 것이다
 */
public record QuFeedSent(String subject, String message, List<String> columns, List<String> columnNames,
                         List<List<String>> rows, long rowCount, String recipient, LocalDateTime sentAt,
                         String workflowId, String caller) {

    public static List<List<String>> cells(List<Object[]> rows) {
        List<List<String>> out = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            List<String> r = new ArrayList<>(row.length);
            for (Object v : row) {
                r.add(v == null ? null : String.valueOf(v));
            }
            out.add(r);
        }
        return out;
    }

    public QuFeedSent withSentAt(LocalDateTime at) {
        return new QuFeedSent(subject, message, columns, columnNames, rows, rowCount, recipient, at, workflowId, caller);
    }

    public boolean truncated() {
        return rows != null && rowCount > rows.size();
    }
}
