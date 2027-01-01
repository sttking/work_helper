package com.daquv.quvi.agent.tool;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.issue.IssueAnswerRequest;
import com.daquv.quvi.dto.issue.IssueDto;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — <b>Universe 의 답을 기다리는 질문이 상한에 닿으면 agent 는 질문을 더 열지 못한다. 같은 target(공백·대소문자
 * 무시)의 질문이 기다리거나 답을 받았으면 다시 열지 못하고, 그 질문 번호와 받은 답을 돌려받는다.</b> 답 없이 닫힌 질문은 사람이
 * 잘못된 질문으로 닫았을 때만 그렇다고 듣는다 — 일을 마침으로 닫힌 것(연결된 Branch 의 merge 등)은 그대로 듣는다. 열린 질문은 대화하는 사람이
 * agent 를 거쳐 연 것으로 남고, 사람 없이 돈 turn(Conversation Trigger)이 연 질문은 실행 계정이 아니라 그 run 을 연 쪽으로 남는다.
 *
 * Rule: SUR-I3 · SUR-I4 · SUR-C3 · ISS-I9
 */
class QuestionStopsAtTheCapAndNeverReasksTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 931_001L;
    private static final String OPERATOR = "survey-operator";

    @Autowired private IssueService issueService;

    @Test
    void 상한에_닿으면_열지_않는다() throws Exception {
        EditIssuesHandler handler = handler(2);

        String first = whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN.TXN_AMT")));
        String second = whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN.FEE_AMT")));
        String third = whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN.TAX_AMT")));

        assertThat(first).doesNotContain(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(second).doesNotContain(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(third).contains(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(issueService.countOpenQuestions(UNIVERSE)).isEqualTo(2);
    }

    @Test
    void 같은_target_은_다시_열지_않고_받은_답을_돌려준다() throws Exception {
        EditIssuesHandler handler = handler(10);
        whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN.TXN_AMT")));
        IssueDto opened = issueService.questionsOn(UNIVERSE, "TXN.TXN_AMT").get(0);

        String whileWaiting = whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args(" txn.txn_amt ")));
        issueService.answer(new IssueService.Actor("answerer", UNIVERSE, false), opened.id(),
                new IssueAnswerRequest(List.of("천원"), null, null));
        String afterAnswer = whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN . TXN_AMT")));
        String other = whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN.FEE_AMT")));

        assertThat(whileWaiting).contains(ToolResponse.PRECONDITION_NOT_MET)
                .contains("#" + opened.id() + " is waiting");
        assertThat(afterAnswer).contains(ToolResponse.PRECONDITION_NOT_MET)
                .contains("#" + opened.id() + " was answered: 천원");
        assertThat(other).doesNotContain(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(issueService.questionsOn(UNIVERSE, "TXN.TXN_AMT")).hasSize(1);
    }

    @Test
    void 저장될_때_잘리는_길이를_넘는_target_도_다시_열지_않는다() throws Exception {
        EditIssuesHandler handler = handler(10);
        String longTarget = "TXN.COL_001 · ".repeat(40).strip();

        String first = whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args(longTarget)));
        String second = whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args(longTarget.toLowerCase())));

        assertThat(longTarget.length()).isGreaterThan(300);
        assertThat(first).doesNotContain(ToolResponse.PRECONDITION_NOT_MET);
        assertThat(second).contains(ToolResponse.PRECONDITION_NOT_MET).contains("is waiting");
        assertThat(issueService.countOpenQuestions(UNIVERSE)).isEqualTo(1);
    }

    @Test
    void 답_없이_닫힌_질문은_닫힌_까닭대로_알린다() throws Exception {
        EditIssuesHandler handler = handler(10);
        whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN.DISC_AMT")));
        whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN.VAT_AMT")));
        IssueService.Actor person = new IssueService.Actor("answerer", UNIVERSE, false);
        Long wrong = issueService.questionsOn(UNIVERSE, "TXN.DISC_AMT").get(0).id();
        Long done = issueService.questionsOn(UNIVERSE, "TXN.VAT_AMT").get(0).id();
        issueService.close(person, wrong, "NOT_PLANNED", null);
        issueService.close(person, done, "COMPLETED", null);

        assertThat(whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN.DISC_AMT"))))
                .contains("#" + wrong + " was closed without an answer (a person judged the question wrong)");
        assertThat(whenSuccess("EditIssues", handler.execute(state(), "EditIssues", args("TXN.VAT_AMT"))))
                .contains("#" + done + " was closed as done without an answer")
                .doesNotContain("judged the question wrong");
    }

    @Test
    void 대화하는_사람이_agent_를_거쳐_연_것으로_남는다() throws Exception {
        handler(10).execute(state(), "EditIssues", args("ACCOUNT.CLOSE_YN"));

        IssueDto q = issueService.get(UNIVERSE, issueService.questionsOn(UNIVERSE, "ACCOUNT.CLOSE_YN").get(0).id());

        assertThat(q.createdBy()).isEqualTo(OPERATOR);
        assertThat(q.assigneeId()).isNull();
        assertThat(q.question().source()).isEqualTo(EditIssuesHandler.SOURCE);
        assertThat(q.question().runId()).isEqualTo("wf-survey-1");
        assertThat(q.events()).first().satisfies(e -> assertThat(e.viaAgent()).isTrue());
    }

    @Test
    void Trigger_turn_이_연_질문도_turn_이_돌아간_사람이_agent_를_거쳐_연_것으로_남는다() throws Exception {
        AgentState unattended = state();
        unattended.setWorkflowType(WorkflowType.BOT_TRIGGER);

        handler(10).execute(unattended, "EditIssues", args("ACCOUNT.OPEN_DT"));

        IssueDto q = issueService.get(UNIVERSE, issueService.questionsOn(UNIVERSE, "ACCOUNT.OPEN_DT").get(0).id());
        assertThat(q.createdBy()).isEqualTo(OPERATOR);
        assertThat(q.question().source()).isEqualTo(EditIssuesHandler.SOURCE);
        assertThat(q.question().runId()).isEqualTo("wf-survey-1");
    }

    private EditIssuesHandler handler(int cap) {
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(OPERATOR)).thenReturn(UNIVERSE);
        return new EditIssuesHandler(issueService, settings, cap);
    }

    private static AgentState state() {
        AgentState state = new AgentState();
        state.setUserId(OPERATOR);
        state.setActingUserId(OPERATOR);
        state.setWorkflowId("wf-survey-1");
        return state;
    }

    private static Map<String, Object> args(String target) {
        return Map.of("op", "create", "kind", "QUESTION", "target", target, "header", "단위",
                "title", target + " 의 단위는?", "options", List.of(Map.of("label", "원"), Map.of("label", "천원")));
    }
}
