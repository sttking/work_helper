package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;

/**
 * invariant — 사람에게 묻는 호출은 <b>고쳐서 다시 부를 수 있는 사유와 함께 거절되거나, 질문 하나도 빠짐없이 서서 답을 기다린다.</b>
 * 거절된 호출은 아무것도 묻지 않는다. 서는 질문에는 구조를 못 그리는 쪽이 그대로 묻고 답할 수 있는 글이 늘 따라붙고, 질문 카드의
 * 답 글이 그대로 모델이 받는 결과다. 턴이 멈춰 풀린 질문도 끝이 기록된다(알림이 읽힌다). quvi-data 의 {@code AskUserQuestionTest} 와 같은 주장이다.
 */
class AskUserQuestionToolTest {

    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();
    private final WorkflowControl control = new WorkflowControl("wf-1", events::add);

    private static UserQuestion.Option opt(String label, String description) {
        return new UserQuestion.Option(label, description);
    }

    private static UserQuestion pick(String header, String question, boolean multi, UserQuestion.Option... options) {
        return new UserQuestion(header, question, List.of(options), multi);
    }

    private static Map<String, Object> args(UserQuestion... questions) {
        return JsonMappers.DEFAULT.convertValue(Map.of("questions", List.of(questions)),
                new TypeReference<Map<String, Object>>() {});
    }

    private String call(Map<String, Object> arguments) {
        return new AskUserQuestionTool().execute(control, "ask-1", AskUserQuestionTool.NAME, arguments);
    }

    @Test
    void aCallThatCannotBeShownIsRefusedWithAReasonAndAsksNothing() {
        String oneOption = call(args(pick("기준일", "어느 날짜?", false, opt("출고일", null))));
        String noQuestions = call(Map.of());
        String longHeader = call(args(new UserQuestion("아주아주아주긴머리말입니다", "무엇?", null, false)));
        String multiWithoutOptions = call(args(new UserQuestion("대상", "무엇?", null, true)));
        String fiveQuestions = call(args(new UserQuestion("a", "1?", null, false), new UserQuestion("b", "2?", null, false),
                new UserQuestion("c", "3?", null, false), new UserQuestion("d", "4?", null, false),
                new UserQuestion("e", "5?", null, false)));

        assertThat(oneOption).contains("INVALID_ARGUMENT").contains("questions[0].options");
        assertThat(noQuestions).contains("INVALID_ARGUMENT").contains("questions is required");
        assertThat(longHeader).contains("INVALID_ARGUMENT").contains("header");
        assertThat(multiWithoutOptions).contains("INVALID_ARGUMENT").contains("multiSelect");
        assertThat(fiveQuestions).contains("INVALID_ARGUMENT").contains("At most 4");
        assertThat(events).as("거절된 호출은 아무것도 묻지 않는다").isEmpty();
    }

    @Test
    void anAcceptedQuestionStandsWithItsTextAndTheCardsAnswerIsTheResult() throws Exception {
        CompletableFuture<String> result = CompletableFuture.supplyAsync(() -> call(args(
                pick(" 기준일 ", "어느 날짜 기준으로 집계할까요?", false,
                        opt("출고일 (권장)", "출고가 일어난 날"), opt("수주일", null)),
                new UserQuestion("대상", "어느 지점인가요?", null, false))));

        Entry.Question asked = awaitQuestion();
        assertThat(asked.questions()).hasSize(2);
        assertThat(asked.questions().get(0).header()).as("앞뒤 공백은 걷는다").isEqualTo("기준일");
        assertThat(asked.prompt()).isEqualTo(
                "[기준일] 어느 날짜 기준으로 집계할까요?\n"
                        + "1) 출고일 (권장) — 출고가 일어난 날\n"
                        + "2) 수주일\n\n"
                        + "[대상] 어느 지점인가요?");
        assertThat(asked.options()).as("질문이 여럿이면 글만 읽는 쪽에 선택지 칸을 싣지 않는다").isEmpty();

        String text = "기준일: 출고일 (권장)\n대상: 강남";
        assertThat(control.answer("ask-1", Answer.ofCard(text, List.of(
                new Answer.Part(List.of("출고일 (권장)"), null), new Answer.Part(List.of(), "강남"))))).isTrue();

        assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(text);
        assertThat(events).filteredOn(OrchestratorEvent.EntryCompleted.class::isInstance)
                .extracting(e -> (Entry.Question) ((OrchestratorEvent.EntryCompleted) e).entry())
                .singleElement().satisfies(done -> assertThat(done.answer()).isEqualTo(text));
    }

    @Test
    void wordsSaidInsteadEndTheCallUnansweredAndLeaveTheCardOpen() throws Exception {
        CompletableFuture<String> result = CompletableFuture.supplyAsync(() -> call(args(
                new UserQuestion("대상", "어느 지점인가요?", null, false))));
        awaitQuestion();

        control.leaveOpen();

        assertThat(result.get(10, TimeUnit.SECONDS)).isEqualTo(Answer.NOT_YET);
        assertThat(events).filteredOn(OrchestratorEvent.EntryCompleted.class::isInstance)
                .extracting(e -> (Entry.Question) ((OrchestratorEvent.EntryCompleted) e).entry())
                .singleElement().satisfies(done -> {
                    assertThat(done.answer()).isNull();
                    assertThat(done.async()).as("it can still be answered").isTrue();
                });
    }

    @Test
    void aQuestionReleasedByAStoppedTurnIsEndedWithoutAnAnswer() throws Exception {
        CompletableFuture<String> result = CompletableFuture.supplyAsync(() -> call(args(
                new UserQuestion("대상", "어느 지점인가요?", null, false))));
        awaitQuestion();

        control.cancel();
        result.get(10, TimeUnit.SECONDS);

        assertThat(events).filteredOn(OrchestratorEvent.EntryCompleted.class::isInstance)
                .extracting(e -> (Entry.Question) ((OrchestratorEvent.EntryCompleted) e).entry())
                .singleElement().satisfies(done -> assertThat(done.answer()).isNull());
    }

    @Test
    void aMultiSelectQuestionSaysSoInItsText() {
        String text = UserQuestions.renderText(List.of(
                pick("항목", "어떤 항목을 볼까요?", true, opt("매출", null), opt("비용", null))));

        assertThat(text).endsWith("(여러 개 선택 가능)");
    }

    @Test
    void theToolIsAdvertisedUnderQuvisNameWithItsLimits() {
        var definition = AskUserQuestionTool.definition();

        assertThat(definition.getName()).isEqualTo("AskUserQuestion");
        assertThat(definition.getDescription()).startsWith("Asks the user and stops there");
        assertThat(JsonMappers.DEFAULT.valueToTree(definition.getParameters()).at("/properties/questions/maxItems").asInt())
                .isEqualTo(UserQuestions.MAX_QUESTIONS);
    }

    private Entry.Question awaitQuestion() throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        while (System.currentTimeMillis() < until) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Question q) {
                    return q;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no question was asked");
    }
}
