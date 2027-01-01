package com.daquv.quvi.service.notification;

import java.time.Instant;
import java.util.List;

/**
 * 부른 쪽이 만든 알림 내용 — 제목·글은 쓴 대로 나간다. 근거 표는 반드시 있어야 하고, 행 상한({@link NotificationGate#maxEvidenceRows})
 * 은 문이 적용한다.
 *
 * @param source   부른 기능의 이름(최근 알림에 남는다) — 예: {@code SendNotification}
 * @param evidence 근거. null 이거나 행이 없으면 보내지 않는다
 * @param event    알림을 낳은 사건 — Webhook 통로의 {@code {{event.name}}}·{@code {{subscription.id}}}·{@code {{fired_at}}} 이
 *                 된다. 사건이 없는 부르기(SendNotification)는 null
 * @param response 받은 사람이 그 알림에 응답하는 자리 — 받는 곳마다 다르다. 근거가 agent 답의 표가 아니면(MCP Event·Issue 알림) null
 * @param downloads 받은 사람이 로그인해 받는 파일 링크 — 받는 곳마다 다르다(파일은 받는 곳이 허락해야 싣는다). 없으면 null
 * @param actor    이 알림을 보낸 것 — 통로가 남기는 Audit Log 줄의 행위자다. 사람이 직접 부른 것이면 그 사람, 아니면 보낸 기능의
 *                 이름이다. 문을 부르는 신원({@code callerUserId})을 적지 않는다: 그 신원은 조건을 돌릴 범위를 정할 뿐이고, 규칙을
 *                 저장한 운영자·Trigger 의 Operator 는 이 발송을 하지 않았다. null 이면 {@code system} 으로 남는다
 */
public record NotificationContent(String source, String subject, String text, Evidence evidence, Event event,
                                  Response response, Downloads downloads, String actor) {

    public NotificationContent(String source, String subject, String text, Evidence evidence, Event event,
                               Response response, Downloads downloads) {
        this(source, subject, text, evidence, event, response, downloads, null);
    }

    public NotificationContent(String source, String subject, String text, Evidence evidence, Event event,
                               Response response) {
        this(source, subject, text, evidence, event, response, null);
    }

    public NotificationContent(String source, String subject, String text, Evidence evidence, Event event) {
        this(source, subject, text, evidence, event, null);
    }

    public NotificationContent(String source, String subject, String text, Evidence evidence) {
        this(source, subject, text, evidence, null, null);
    }

    public NotificationContent withResponse(Response response) {
        return new NotificationContent(source, subject, text, evidence, event, response, downloads, actor);
    }

    public NotificationContent withDownloads(Downloads links) {
        return new NotificationContent(source, subject, text, evidence, event, response, links, actor);
    }

    public NotificationContent withActor(String actor) {
        return new NotificationContent(source, subject, text, evidence, event, response, downloads, actor);
    }

    /** 글을 받은 사람이 메일에서 읽은 대로, 서식 태그 없이. 글이 없으면 null */
    public String plainText() {
        return text == null ? null : NotificationMailText.plain(text);
    }

    /**
     * @param url {@link NotificationResponseLink} 가 낸 링크
     */
    public record Response(String url) {
    }

    /**
     * 메일 끝에 다는 링크. 근거 행과 agent 가 만든 파일은 quvi-data 가 서명했고 로그인한 그 Universe 사람에게만 열린다. 보고서 링크는
     * 서명하지 않는다 — 여는 사람이 그 보고서를 볼 수 있는지는 공유가 정하고, 기한이 없다.
     *
     * @param rowsXlsx 근거 답의 행 전부(여는 사람의 권한). 다시 돌릴 수 없는 답이면 null 이다 — 물은 사람 말고는 못 연다
     * @param fileName agent 가 만든 파일. 없거나 받는 곳이 파일을 받지 않으면 null
     * @param reportUrl agent 가 저장한 보고서. 없거나 받는 곳에 보고서를 열 계정이 없으면 null
     */
    public record Downloads(String rowsXlsx, String rowsCsv, String fileName, String fileUrl, String reportTitle,
                            String reportUrl) {

        public Downloads(String rowsXlsx, String rowsCsv, String fileName, String fileUrl) {
            this(rowsXlsx, rowsCsv, fileName, fileUrl, null, null);
        }

        public Downloads withoutFile() {
            return new Downloads(rowsXlsx, rowsCsv, null, null, reportTitle, reportUrl);
        }

        public Downloads withoutReport() {
            return new Downloads(rowsXlsx, rowsCsv, fileName, fileUrl, null, null);
        }

        public Downloads withReport(String title, String url) {
            return new Downloads(rowsXlsx, rowsCsv, fileName, fileUrl, title, url);
        }

        boolean isEmpty() {
            return rowsXlsx == null && fileUrl == null;
        }

        boolean hasReport() {
            return reportUrl != null;
        }
    }

    /** @param firedAt 사건이 난 때(MCP Event 면 조건을 확인한 시각) — 보낸 시각이 아니다 */
    public record Event(String name, String subscriptionId, Instant firedAt) {
    }

    /**
     * 근거 표 하나. 같은 SQL·같은 행이면 같은 근거다(중복 판정).
     *
     * @param sql       이 행을 낸 SQL — 중복 판정에만 쓰고 어디에도 싣지 않는다
     * @param rows      상한보다 많이 넘겨도 된다 — 문이 자르고 끊겼다고 적는다. 값은 이미 받는 사람에게 나가도 되는 꼴이어야 한다
     * @param rowCount  결과의 전체 행 수 — {@code rows} 가 일부만이면 그보다 크다
     * @param reference 사람이 근거를 다시 찾아갈 좌표(예: {@code answer wf-1 #0}) — 최근 알림에 남는다. null 허용
     */
    public record Evidence(String sql, List<String> columns, List<Boolean> numeric, List<Object[]> rows, long rowCount,
                           String reference) {
    }
}
