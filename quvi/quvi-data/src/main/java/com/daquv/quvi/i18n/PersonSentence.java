package com.daquv.quvi.i18n;

/**
 * quvi-data 가 실패·중단한 turn 에서 사람(고객·직접 호출자)에게 쓰는 문장 — 한 문장의 두 언어판을 한 자리에 둔다.
 *
 * <p>함정: 응답의 {@code errorId}·{@code errorCode} 는 문장을 알아보는 것({@link #isAnyOf}·{@link #startsAnyOf})으로 붙는다.
 * 한 언어판만 고치거나 판정을 한 언어로 좁히면 그 언어의 turn 에서 신호가 빠진다. 운영자 화면(콘솔 대화 화면·TUI)의 영어 문장은
 * 여기 두지 않는다 — 그쪽은 언어를 고르지 않는다.
 */
public enum PersonSentence {

    UNEXPECTED_FAILURE("처리 중 오류가 발생했습니다. 같은 증상이 계속되면 관리자에게 문의해 주세요.",
            "Something went wrong while processing. If it keeps happening, contact your administrator."),
    // 질의 agent 가 상한에 닿아 답을 못 낸 turn — 원인은 질문이 아니라 quvi-data 가 짠 SQL 이라 사용자에게 할 일을 시키지 않는다.
    QUERY_FAILURE("죄송합니다. 요청하신 내용을 조회하지 못했습니다.",
            "Sorry, I could not look up what you asked for."),
    /** 문장 끝에 붙는 오류 ID — {@code %s} 자리에 ID 가 선다. */
    ERROR_ID(" (오류 ID: %s)", " (Error ID: %s)"),
    OUTPUT_LIMIT("LLM 응답이 출력 한도에 걸려 답을 끝내지 못했습니다. 질문 범위를 좁혀 다시 물어봐 주세요. 같은 증상이 계속되면 관리자에게 문의해 주세요.",
            "The LLM response hit its output limit before the answer was finished. Narrow the question and ask again. "
                    + "If it keeps happening, contact your administrator."),
    CONTEXT_OVERFLOW("질문을 처리하는 데 필요한 내용이 LLM 이 한 번에 읽을 수 있는 양을 넘었습니다. 기간이나 항목을 좁혀 다시 질문해 주세요. "
            + "같은 증상이 계속되면 새 대화에서 질문하거나 관리자에게 문의해 주세요.",
            "Processing this question needs more than the LLM can read at once. Narrow the period or the items and ask again. "
                    + "If it keeps happening, ask in a new chat or contact your administrator."),
    DB_CONNECTION_FAILED("데이터베이스에 연결하지 못해 조회를 실행하지 못했습니다. 같은 증상이 계속되면 관리자에게 문의해 주세요.",
            "Could not connect to the database, so the query did not run. If it keeps happening, contact your administrator."),
    DB_CONNECTION_INACTIVE("비활성 상태인 DB Source 입니다. 관리자가 이 DB Source 를 다시 활성화해야 질의할 수 있습니다.",
            "This DB Source is inactive. An administrator has to reactivate it before you can query it."),
    STOPPED_BY_USER("사용자에 의해 중단되었습니다.", "Stopped by the user."),
    REQUEST_STOPPED("요청이 중단되었습니다.", "The request was stopped."),
    ALL_SQL_FAILED("SQL 실행이 모두 실패했습니다.", "Every SQL run failed."),
    // 답의 표는 받았는데 그 뒤 LLM 응답이 끝내 빈 turn 의 답 — 표가 답이고, 빠진 것은 설명뿐이라고 알린다.
    TABLES_WITHOUT_EXPLANATION("조회 결과를 함께 드립니다. 결과를 설명하는 글은 만들지 못했습니다.",
            "The lookup results come with this answer. I could not write an explanation of them."),
    /** 뒤에 받지 못한 파일 이름들이 붙는다. */
    ATTACHMENT_NOT_DELIVERED("첨부 파일을 받지 못해 질문을 처리하지 않았습니다: ",
            "The question was not processed because an attachment could not be received: "),
    NOT_AUTHENTICATED("인증되지 않은 사용자입니다.", "You are not signed in.");

    private final String ko;
    private final String en;

    PersonSentence(String ko, String en) {
        this.ko = ko;
        this.en = en;
    }

    /** null 이면 한국어 — 언어를 싣지 않은 경로(언어를 모르는 호출자·손으로 만든 state)는 종전 문장을 받는다. */
    public String in(UiLanguage language) {
        return language == UiLanguage.EN ? en : ko;
    }

    /** 어느 언어판이든 이 문장 그대로인가. */
    public boolean isAnyOf(String text) {
        return text != null && (text.equals(ko) || text.equals(en));
    }

    /** 어느 언어판이든 이 문장으로 시작하는가 — 오류 ID 처럼 뒤에 붙는 것이 있는 문장용. */
    public boolean startsAnyOf(String text) {
        return text != null && (text.startsWith(ko) || text.startsWith(en));
    }
}
