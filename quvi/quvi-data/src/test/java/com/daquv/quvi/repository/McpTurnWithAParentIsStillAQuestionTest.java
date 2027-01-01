package com.daquv.quvi.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;

/**
 * Purpose: invariant — 밖의 agent 가 연 MCP turn 은 자기 앞 turn 을 부모로 실어 보내도 사람의 질의다. 질문 수·Anomaly Watch 의
 * 점검과 질의 수·Prospector 와 Detection 읽기 후보에 그대로 든다. Orchestrator 가 맡긴 하위 실행(부모 밑의 NL2SQL)은 여전히 들지
 * 않는다.
 * Rule: MSF-ID14
 */
class McpTurnWithAParentIsStillAQuestionTest extends BaseIntegrationTest {

    private static final Long UNIVERSE = 990_074L;
    private static final String USER = "mcp-user-1";
    private static final LocalDateTime FROM = LocalDateTime.of(2026, 10, 1, 0, 0);
    private static final LocalDateTime UNTIL = LocalDateTime.of(2026, 11, 1, 0, 0);
    private static final LocalDateTime AT = LocalDateTime.of(2026, 10, 20, 10, 5);
    private static final List<WorkflowStatus> COMPLETED = List.of(WorkflowStatus.completed);

    @Autowired private WorkflowRepository workflows;
    @Autowired private AnalysisEvidenceQueryRepository evidence;

    private void save(String id, String type, String parentId) {
        workflows.saveAndFlush(Workflow.builder().workflowId(id).parentWorkflowId(parentId).universeId(UNIVERSE)
                .userId(USER).workflowType(type).workflowStart(AT).workflowEnd(AT.plusMinutes(1))
                .workflowStatus(WorkflowStatus.completed).build());
    }

    @Test
    void anMcpTurnNamingItsEarlierTurnAsParentIsCounted() {
        save("mcp-first", WorkflowType.MCP, null);
        save("mcp-follow-up", WorkflowType.MCP, "mcp-first");
        save("chat-turn", WorkflowType.NL2SQL, null);
        save("chat-turn-sub", WorkflowType.NL2SQL, "chat-turn");

        assertThat(workflows.findUserTurns(UNIVERSE, FROM, UNTIL, WorkflowType.USER_QUESTION, PageRequest.of(0, 100)))
                .extracting(Workflow::getWorkflowId)
                .containsExactlyInAnyOrder("mcp-first", "mcp-follow-up", "chat-turn");
        assertThat(workflows.countUserTurnsByUser(UNIVERSE, FROM, UNTIL, WorkflowType.USER_QUESTION, USER))
                .extracting(r -> ((Number) r[1]).longValue()).containsExactly(3L);
        assertThat(workflows.countUserTurnsByHour(UNIVERSE, FROM, UNTIL, WorkflowType.USER_QUESTION, USER))
                .extracting(r -> ((Number) r[4]).longValue()).containsExactly(3L);
        assertThat(workflows.findTopLevelTurnsEndedAfter(UNIVERSE, WorkflowType.USER_QUESTION, COMPLETED, FROM))
                .extracting(Workflow::getWorkflowId)
                .containsExactlyInAnyOrder("mcp-first", "mcp-follow-up", "chat-turn");
        assertThat(workflows.findRecentTopLevelUserTurnsEndedAfter(UNIVERSE, WorkflowType.USER_QUESTION, COMPLETED,
                FROM, PageRequest.of(0, 100)))
                .extracting(Workflow::getWorkflowId)
                .containsExactlyInAnyOrder("mcp-first", "mcp-follow-up", "chat-turn");
        assertThat(evidence.countQuestions(null, LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 31), USER,
                AnalysisEvidenceQueryRepository.CHANNEL_QUESTIONS))
                .extracting(AnalysisEvidenceQueryRepository.QuestionCount::questions).containsExactly(3L);
    }
}
