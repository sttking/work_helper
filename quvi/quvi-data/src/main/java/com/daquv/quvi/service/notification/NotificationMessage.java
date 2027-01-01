package com.daquv.quvi.service.notification;

import java.util.List;

/**
 * 통로에 넘기는 알림 한 건. 이것을 통로의 형식(메일은 HTML, Webhook 은 본문 템플릿)으로 바꾸는 것은 통로 어댑터의 일이다.
 *
 * @param recipients 통로가 알아듣는 받는 곳 — 메일 통로는 이메일 주소(받는 사람), Webhook 통로는 Alias 하나
 * @param cc         메일 참조. 없으면 null — 메일 통로만 쓴다
 * @param bcc        메일 숨은 참조. 없으면 null — 메일 통로만 쓴다
 * @param text       부른 쪽이 쓴 글 — 쓴 대로 나간다(Webhook 통로는 뒤에 보류·끊김 줄을 붙인다). null 허용
 * @param evidence   근거 표 — 비지 않는다
 * @param held       직전 알림 뒤 이 받는 곳에 보내지 않은 알림의 사유별 건수. 없으면 null
 * @param event      부른 쪽이 넘긴 사건. 없으면 null
 * @param response   받은 사람이 근거 표에 응답하는 자리. 없으면 null
 * @param downloads  로그인해 받는 파일 링크. 없으면 null — 메일 통로만 싣는다
 * @param actor      이 알림을 보낸 것({@link NotificationContent#actor}). null 이면 {@code system} — Webhook 통로만 쓴다
 * @param mailStyle  그 Universe 의 메일 서식. null 이면 기본 서식 — 메일 통로만 쓴다
 * @param language   글 둘레 고정 문구의 언어 코드({@code SeedPromptLanguage#code}). null 이면 한국어
 */
public record NotificationMessage(List<String> recipients, String subject, String text, Table evidence, Table held,
                                  NotificationContent.Event event, NotificationContent.Response response,
                                  NotificationContent.Downloads downloads, List<String> cc, List<String> bcc,
                                  String actor, NotificationMailStyle mailStyle, String language) {

    public NotificationMessage(List<String> recipients, String subject, String text, Table evidence, Table held,
                               NotificationContent.Event event, NotificationContent.Response response,
                               NotificationContent.Downloads downloads, List<String> cc, List<String> bcc,
                               String actor, NotificationMailStyle mailStyle) {
        this(recipients, subject, text, evidence, held, event, response, downloads, cc, bcc, actor, mailStyle, null);
    }

    public NotificationMessage(List<String> recipients, String subject, String text, Table evidence, Table held,
                               NotificationContent.Event event, NotificationContent.Response response,
                               NotificationContent.Downloads downloads, List<String> cc, List<String> bcc,
                               String actor) {
        this(recipients, subject, text, evidence, held, event, response, downloads, cc, bcc, actor, null);
    }

    public NotificationMessage(List<String> recipients, String subject, String text, Table evidence, Table held,
                               NotificationContent.Event event, NotificationContent.Response response,
                               NotificationContent.Downloads downloads, List<String> cc, List<String> bcc) {
        this(recipients, subject, text, evidence, held, event, response, downloads, cc, bcc, null);
    }

    public NotificationMessage(List<String> recipients, String subject, String text, Table evidence, Table held,
                               NotificationContent.Event event, NotificationContent.Response response,
                               NotificationContent.Downloads downloads) {
        this(recipients, subject, text, evidence, held, event, response, downloads, null, null);
    }

    public NotificationMessage(List<String> recipients, String subject, String text, Table evidence, Table held,
                               NotificationContent.Event event, NotificationContent.Response response) {
        this(recipients, subject, text, evidence, held, event, response, null);
    }

    public NotificationMessage(List<String> recipients, String subject, String text, Table evidence, Table held,
                               NotificationContent.Event event) {
        this(recipients, subject, text, evidence, held, event, null);
    }

    public NotificationMessage(List<String> recipients, String subject, String text, Table evidence, Table held) {
        this(recipients, subject, text, evidence, held, null, null);
    }

    /**
     * @param title     비면 제목 없이 싣는다
     * @param truncated 행 상한에서 끊겼는가
     */
    public record Table(String title, List<String> columns, List<Boolean> numeric, List<Object[]> rows, boolean truncated) {
    }

    NotificationFrameText frame() {
        return NotificationFrameText.of(language);
    }

    /** 근거 표 앞에 보류 건수 표를 둔 순서 — 메일처럼 표를 차례로 싣는 통로가 쓴다. */
    public List<Table> tables() {
        return held == null ? List.of(evidence) : List.of(held, evidence);
    }
}
