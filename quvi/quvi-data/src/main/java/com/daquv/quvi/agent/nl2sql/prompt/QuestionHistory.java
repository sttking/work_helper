package com.daquv.quvi.agent.nl2sql.prompt;

/** 되물음 답 이력의 한 건 — Suggestion 과 Prospector 가 읽는 모양이다. */
public final class QuestionHistory {

    private QuestionHistory() {}

    /**
     * 답변이 확정된 되물음 한 건. {@code question} 은 사람이 읽는 글(머리글·번호·선택지 포함)이고, {@code plain} 은 질문 문장만이다 —
     * retrieval 질의에는 머리글·번호가 잡음이라 문장만 합류시킨다.
     */
    public record Answered(String question, String answer, String plain) {
        public Answered(String question, String answer) {
            this(question, answer, question);
        }
    }
}
