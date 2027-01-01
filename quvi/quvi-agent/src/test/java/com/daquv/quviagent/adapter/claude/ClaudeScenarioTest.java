package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.adapter.AttachedNote;
import com.daquv.quviagent.adapter.BackgroundTask;
import com.daquv.quviagent.adapter.SayMode;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.UserQuestion;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.Words;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * boundary — 어댑터와 사이드카 사이의 wire. 사이드카 시험이 읽는 것과 같은 예제 파일을 가짜 통로로 재생해, 어댑터가 쓴 줄이 예제의
 * 요청과 같고 사이드카의 줄이 정규화 이벤트로 나옴을 본다. 합류·질문 대기·중지·한도가 각각 한 턴을 지난다.
 * Rule: AGH-C9, AGH-C10
 */
class ClaudeScenarioTest {

    private static final String LIMIT_TEXT = "You've hit your weekly limit · resets Dec 20, 10pm (Asia/Seoul)";
    private static final String OVERLOADED = "API Error: 529 {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}";

    private List<String> play(String scenario) throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read(scenario));
        return run.events.described();
    }

    @Test
    void aMessageJoinsAWorkflowAndTheToolCallAndTheAnswerComeOutAsEvents() throws Exception {
        assertThat(play("turn-join")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'list the tables'",
                "item.started t1 agentMessage msg_1 ''",
                "item.delta t1 msg_1 'Let me '",
                "item.delta t1 msg_1 'look.'",
                "item.completed t1 agentMessage msg_1 'Let me look.'",
                "item.started t1 toolCall toolu_1 ListTables running",
                "untaken.changed t1",
                "item.completed t1 toolCall toolu_1 ListTables completed 'a,b,c'",
                "item.completed t1 userMessage u2 joined=true 'and the columns'",
                "untaken.changed t1",
                "item.started t1 agentMessage msg_2 ''",
                "item.completed t1 agentMessage msg_2 'Three tables.'",
                "usage t1 120/30/150",
                "turn.completed t1 COMPLETED");
    }

    // The files go as a note in the text: Claude must hand it over and give it back letter for letter.
    @Test
    void theFilesOfWordsThatJoinComeBackWithThem() throws Exception {
        String whole = AttachedNote.with("and the columns", List.of("a \"b\".png"));
        String quoted = JsonMappers.DEFAULT.writeValueAsString(whole);
        List<JsonNode> steps = new ArrayList<>();
        for (JsonNode step : WireScenarios.read("turn-join")) {
            steps.add(JsonMappers.DEFAULT.readTree(step.toString().replace("\"and the columns\"", quoted)));
        }
        ScenarioRunner run = new ScenarioRunner();
        run.run(steps);
        assertThat(run.events.described()).contains("item.completed t1 userMessage u2 joined=true '" + whole + "'");
    }

    // 말을 걷어내기 전에 묻는 쪽이 있다 — 아직 대화에 없는 말을 모르면 그 말째 걷어낸다.
    @Test
    void wordsClaudeHasNotTakenYetAreKnownToWaitUntilItTakesThem() throws Exception {
        List<JsonNode> steps = WireScenarios.read("turn-join");
        int told = 0;
        while (!"joined".equals(steps.get(told).path("out").path("mode").asText())) {
            told++;
        }
        ScenarioRunner run = new ScenarioRunner();
        run.run(steps.subList(0, told + 1));
        assertThat(run.session.untakenWords()).containsExactly("and the columns");

        run.run(steps.subList(told + 1, steps.size()));
        assertThat(run.session.untakenWords()).isEmpty();
    }

    @Test
    void aSidecarThatDoesNotSayItTakesTheInstructionsIsNotTrustedWithThemAlone() throws Exception {
        List<JsonNode> open = WireScenarios.read("turn-instructions").subList(0, 2);
        ScenarioRunner current = new ScenarioRunner();
        current.run(open);
        assertThat(current.session.takesInstructions()).isTrue();

        ObjectNode reply = open.get(1).deepCopy();
        ((ObjectNode) reply.get("out")).remove("takesInstructions");
        ScenarioRunner older = new ScenarioRunner();
        older.run(List.of(open.get(0), reply));
        assertThat(older.session.takesInstructions()).isFalse();
    }

    @Test
    void theInstructionsGoToTheSidecarWithTheTurnsToken() throws Exception {
        assertThat(play("turn-instructions")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'hello'",
                "turn.completed t1 COMPLETED",
                "turn.started t2",
                "item.completed t2 userMessage u2 joined=false 'and now?'",
                "turn.completed t2 COMPLETED");
    }

    @Test
    void theToolsTurnedOffGoToTheSidecarWithTheTurnsToken() throws Exception {
        assertThat(play("turn-tools-off")).contains("turn.completed t1 COMPLETED", "turn.completed t2 COMPLETED");
    }

    @Test
    void aModelChosenAfterTheSessionOpenedGoesWithTheNextTurnsToken() throws Exception {
        assertThat(play("turn-model")).contains("turn.completed t1 COMPLETED", "turn.completed t2 COMPLETED");
    }

    @Test
    void aSidecarThatStaysOnAnEarlierTokenForItsBackgroundWorkIsBelieved() throws Exception {
        ScenarioRunner swapped = new ScenarioRunner();
        swapped.run(WireScenarios.read("turn-model"));
        assertThat(swapped.session.keptEarlierToken()).isFalse();

        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("turn-background-token"));
        assertThat(run.session.keptEarlierToken()).isTrue();
        assertThat(run.events.described()).contains("turn.completed t2 COMPLETED");
    }

    @Test
    void aQuestionHoldsTheWorkflowUntilItIsAnswered() throws Exception {
        assertThat(play("turn-question")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'which universe should I use?'",
                "item.started t1 question toolu_q 'Which universe?' [Sales, Ops]",
                "item.completed t1 question toolu_q 'Which universe?' [Sales, Ops]",
                "item.started t1 agentMessage msg_2 ''",
                "item.completed t1 agentMessage msg_2 'Using Ops.'",
                "usage t1 120/30/150",
                "turn.completed t1 COMPLETED");
    }

    @Test
    void theTextToReadBeforePickingComesWithItsOptionAsWritten() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("turn-question-preview"));
        List<UserQuestion.Option> options = run.events.events.stream()
                .filter(OrchestratorEvent.EntryStarted.class::isInstance)
                .map(e -> ((OrchestratorEvent.EntryStarted) e).entry())
                .filter(Entry.Question.class::isInstance)
                .map(e -> ((Entry.Question) e).questions().get(0).options()).findFirst().orElseThrow();

        assertThat(options.get(0).preview()).startsWith("Subject: Monthly report\n\nHello,").contains("\n  - Sales by region\n");
        assertThat(options.get(1).preview()).isNull();
    }

    @Test
    void aPlainMessageWhileAQuestionWaitsLeavesTheCardOpen() throws Exception {
        assertThat(play("turn-question-said")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'which universe should I use?'",
                "item.started t1 question toolu_q 'Which universe?' [Sales, Ops]",
                "untaken.changed t1",
                "item.completed t1 question toolu_q 'Which universe?' [Sales, Ops] async",
                "item.completed t1 userMessage u2 joined=true 'how many tables are there?'",
                "untaken.changed t1",
                "turn.completed t1 COMPLETED");
    }

    @Test
    void aStoppedWorkflowEndsAsInterruptedAndTheSessionStays() throws Exception {
        assertThat(play("turn-interrupt")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'run the long report'",
                "item.started t1 agentMessage msg_1 ''",
                "item.delta t1 msg_1 'Working'",
                "turn.completed t1 INTERRUPTED");
    }

    @Test
    void aWeeklyLimitIsALimitEventWithItsResetTimeBeforeTheWorkflowEnds() throws Exception {
        assertThat(play("turn-limit-quota")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'summarise the sales'",
                "item.started t1 agentMessage msg_1 ''",
                "item.completed t1 agentMessage msg_1 '" + LIMIT_TEXT + "'",
                "limit t1 QUOTA retryable=false resetAt=2026-12-20T13:00:00Z",
                "turn.completed t1 FAILED error=" + LIMIT_TEXT);
    }

    @Test
    void anOverloadIsRetryable() throws Exception {
        assertThat(play("turn-limit-overloaded")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'summarise the sales'",
                "limit t1 UNAVAILABLE retryable=true resetAt=null",
                "turn.completed t1 FAILED error=" + OVERLOADED);
    }

    @Test
    void aSubAgentIsATaskEntryAndItsCallsHangOnIt() throws Exception {
        assertThat(play("turn-subagent")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'scan every table'",
                "item.started t1 toolCall toolu_a Agent running",
                "item.started t1 task task_1 'scan tables' run parent=toolu_a",
                "item.started t1 toolCall toolu_s1 ListTables running parent=task_1",
                "item.completed t1 toolCall toolu_s1 ListTables completed 'a,b' parent=task_1",
                "item.completed t1 task task_1 'scan tables' ok parent=toolu_a",
                "item.completed t1 toolCall toolu_a Agent completed 'found two'",
                "turn.completed t1 COMPLETED");
    }

    @Test
    void whatACallLeftInTheBackgroundIsNotASubAgentAndACommandTheCallWaitsForIsOnlyTheCall() throws Exception {
        assertThat(play("turn-background-work")).filteredOn(line -> line.contains(" task ")).containsExactly(
                "item.started t1 task b2 'lint' run parent=toolu_2 background",
                "item.started t1 task b3 'build' run parent=toolu_3 background",
                "item.completed t1 task b2 'lint' fail parent=toolu_2 background",
                "item.started t1 task w1 'write the spec' run parent=toolu_4 background",
                "item.completed t1 task w1 'write the spec' ok parent=toolu_4 background");
    }

    @Test
    void theOrchestratorsOwnPlanIsTheTurnsOnePlanAndASubAgentsIsNot() throws Exception {
        assertThat(play("turn-plan")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'write the report'",
                "item.completed t1 plan plan-t1 [Read the tables=in_progress, Write the report=pending]",
                "item.completed t1 plan plan-t1 [Read the tables=completed, Write the report=in_progress]",
                "turn.completed t1 COMPLETED");
    }

    @Test
    void whatTheAdapterDoesNotKnowIsNoticedNotDropped() throws Exception {
        assertThat(play("turn-unknown-and-compaction")).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'keep going'",
                "notice t1 debug 'claude: tool_progress'",
                "item.completed t1 compaction c1 '90000 → 12000 tokens'",
                "turn.completed t1 COMPLETED");
    }

    @Test
    void aNewAdapterOpenedOnTheSameSessionTakesTheWorkflowOverWhereItWasLeft() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("reattach"));
        assertThat(run.events.described()).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'write the summary'",
                "item.started t1 agentMessage msg_1 ''",
                "item.delta t1 msg_1 'First '",
                // the first agent is gone here; the second one opens on the same session id and is handed the rest,
                // under an id of its own: the number alone does not say it is the same turn
                "item.delta t2 msg_1 'second.'",
                "item.completed t2 agentMessage msg_1 'First second.'",
                "usage t2 120/30/150",
                "turn.completed t2 COMPLETED");
        assertThat(run.launcher.specs).hasSize(2);
        assertThat(run.launcher.processes.get(0).destroyed()).as("the first agent's channel was let go").isTrue();
    }

    @Test
    void aNewAdapterThatNamesTheLastNumberWrittenDownIsHandedEverythingAfterIt() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("takeover"));
        assertThat(run.events.described()).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'write the summary'",
                "item.started t1 agentMessage msg_1 ''",
                "item.delta t1 msg_1 'First '",
                // the first agent wrote down up to the third: the fourth was told to it and comes again
                "item.delta t2 msg_1 'First '",
                "item.delta t2 msg_1 'second.'",
                "item.completed t2 agentMessage msg_1 'First second.'",
                "usage t2 120/30/150",
                "turn.completed t2 COMPLETED");
    }

    @Test
    void aSessionOpenedOnARecordIsAskedItsStateAndClosed() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("open-resume-close"));
        assertThat(run.events.described()).containsExactly(
                "turn.started t1",
                "item.completed t1 userMessage u1 joined=false 'where were we'",
                "turn.completed t1 COMPLETED");
        assertThat(run.session.orchestratorSessionId()).isEqualTo("5d0c9c0e-6b1f-4a8e-9a53-0f1e2d3c4b5a");
    }

    @Test
    void whatTheSidecarAddsLaterIsReadAndWhatItDoesNotKnowIsNoticed() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        List<JsonNode> open = WireScenarios.read("turn-join").subList(0, 2);
        run.run(open);
        for (JsonNode step : WireScenarios.read("forward-compat")) {
            run.process.feed(step.get("out").toString());
            run.fed++;
        }
        run.settle();
        assertThat(run.events.described()).containsExactly(
                "turn.started t1",
                "item.completed t1 agentMessage m1 'x'",
                "notice t1 debug 'unknown item type: hologram'",
                "notice t1 debug 'unknown wire event: future.thing'",
                "turn.completed t1 COMPLETED");
    }

    @Test
    void aNoticeTheSidecarNamesIsTheAgentsOwnSentenceAndOneWithoutANameStandsAsItCame() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("turn-join").subList(0, 2));
        for (String line : List.of("{\"type\":\"turn.started\",\"turnId\":\"t1\"}",
                "{\"type\":\"notice\",\"turnId\":\"t1\",\"level\":\"warn\",\"code\":\"untaken\",\"count\":2,\"text\":\"x\"}",
                "{\"type\":\"notice\",\"turnId\":\"t1\",\"level\":\"warn\",\"code\":\"background_ended\",\"text\":\"x\"}",
                "{\"type\":\"notice\",\"turnId\":\"t1\",\"level\":\"warn\",\"text\":\"from an older sidecar\"}")) {
            run.process.feed(line);
            run.fed++;
        }
        run.settle();

        assertThat(run.events.described()).contains(
                "notice t1 warn '" + Words.english("notice.untaken", "count", 2) + "'",
                "notice t1 warn '" + Words.english("notice.backgroundEnded") + "'",
                "notice t1 warn 'from an older sidecar'");
    }

    @Test
    void anAnswerToAQuestionNobodyAskedIsRefusedAsAnUnknownId() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("turn-join").subList(0, 2));
        JsonNode refusal = WireScenarios.read("requests-refused").stream().map(s -> s.path("out"))
                .filter(o -> o.path("code").asText().equals("unknown_question")).findFirst().orElseThrow();

        CompletableFuture<Void> call = CompletableFuture.runAsync(() -> run.session.answer("nobody-asked", Answer.ofText("x")));
        String written = run.process.awaitWritten();
        String id = JsonMappers.DEFAULT.readTree(written).get("id").asText();
        run.process.feed(((ObjectNode) refusal.deepCopy()).put("id", id).toString());

        assertThatThrownBy(() -> {
            try {
                call.get();
            } catch (ExecutionException e) {
                throw e.getCause();
            }
        }).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("nobody-asked");
    }

    @Test
    void sayReportsWhetherTheMessageStartedOrJoinedTheWorkflow() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("turn-join").subList(0, 2));
        CompletableFuture<SayMode> started = CompletableFuture.supplyAsync(() -> run.session.say(new UserInput("a")));
        String first = run.process.awaitWritten();
        run.process.feed("{\"type\":\"said\",\"id\":\"" + id(first) + "\",\"mode\":\"started\"}");
        assertThat(started.get()).isEqualTo(SayMode.STARTED);
        CompletableFuture<SayMode> joined = CompletableFuture.supplyAsync(() -> run.session.say(new UserInput("b")));
        String second = run.process.awaitWritten();
        run.process.feed("{\"type\":\"said\",\"id\":\"" + id(second) + "\",\"mode\":\"joined\"}");
        assertThat(joined.get()).isEqualTo(SayMode.JOINED);
    }

    private static String id(String line) throws Exception {
        return JsonMappers.DEFAULT.readTree(line).get("id").asText();
    }

    @Test
    void wordsWithdrawnBeforeClaudeTookThemStandNowhere() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("turn-withdraw"));

        assertThat(run.withdrawals).isEqualTo(Map.of("r5", true, "r6", false));
        assertThat(run.session.canWithdraw()).isTrue();
        assertThat(run.session.untakenWords()).isEmpty();
        assertThat(run.events.described().toString()).doesNotContain("and the columns");
    }

    @Test
    void theWorkClaudeKeepsRunningIsNamedTaskByTaskAndOneOfItIsStopped() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("turn-background-stop"));

        assertThat(run.tasks).isEqualTo(new BackgroundTask.Running(List.of(new BackgroundTask("b1", "local_bash", "build", null,
                null, 1790000000000L, null, null, null, null, null)), 0));
        assertThat(run.stops).isEqualTo(Map.of("gone", false, "b1", true));
        assertThat(run.session.hasBackgroundWork()).isFalse();
    }

    // A sandbox with work in it keeps its image, so its sidecar can be older than this agent for as long as the work runs.
    @Test
    void anOlderSidecarsWorkIsOnlyCounted() throws Exception {
        ScenarioRunner run = new ScenarioRunner();
        run.run(WireScenarios.read("turn-background-stop").subList(0, 12));
        CompletableFuture<BackgroundTask.Running> told = CompletableFuture.supplyAsync(() -> run.session.backgroundTasks());
        run.process.feed("{\"type\":\"error\",\"id\":\"" + id(run.process.awaitWritten())
                + "\",\"code\":\"unknown_op\",\"message\":\"unknown op tasks\"}");

        assertThat(told.get()).isEqualTo(new BackgroundTask.Running(List.of(), 1));
    }
}
