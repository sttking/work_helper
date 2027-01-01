package com.daquv.quviagent.contract;

import java.util.List;

/**
 * The empty conversation's Starter Questions at {@code GET /api/starter-questions} — the same shape quvi-data's chat
 * screen reads. Nothing says where a line came from: to a person every line is just a first question.
 */
public final class StarterQuestionsApi {

    private StarterQuestionsApi() {
    }

    @WireRecord
    public record StarterQuestion(String question) {
    }

    /** {@code redrawable}: reading again may give other lines. Nothing here is drawn, so it is false. */
    @WireRecord
    public record StarterQuestionList(List<StarterQuestion> questions, boolean redrawable) {
    }
}
