package com.daquv.quvi.agent.tool;

import java.time.LocalDateTime;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.issue.IssueEventDto;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.issue.IssueService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — EditIssues 의 comment 는 달린 코멘트를 타임라인이 보이는 모습(id·본문·작성자·시각)으로 돌려줘, 모델이 방금 단
 *          코멘트를 응답에서 확인한다. 번호만 돌려주면 달렸다는 근거가 없어 같은 코멘트를 되풀이해 달 수 있다(2026-11-04 같은
 *          코멘트 10개).
 *
 * Rule: ISS-A1
 */
class IssueCommentReturnsThePostedCommentTest {

    private final IssueService issues = mock(IssueService.class);
    private final SettingService settings = mock(SettingService.class);
    private final EditIssuesHandler handler = new EditIssuesHandler(issues, settings, 10);

    @Test
    void response_carriesTheCommentThatWasPosted() throws Exception {
        AgentState state = new AgentState();
        state.setUserId("op");
        when(settings.universeIdOf("op")).thenReturn(3L);
        when(issues.comment(any(), eq(15L), eq("EditEval passed 18/18")))
                .thenReturn(new IssueEventDto(46L, "COMMENTED", "op", "Minsu", true, null, null,
                        "EditEval passed 18/18", LocalDateTime.of(2026, 11, 4, 18, 24, 26)));

        String response = whenSuccess("EditIssues", handler.execute(state, "EditIssues",
                Map.of("op", "comment", "id", 15, "body", "EditEval passed 18/18")));

        JsonNode data = new ObjectMapper().readTree(response).path("data");
        assertThat(data.path("id").asLong()).isEqualTo(46);
        assertThat(data.path("body").asText()).isEqualTo("EditEval passed 18/18");
        assertThat(data.path("actorName").asText()).isEqualTo("Minsu");
        assertThat(data.path("createdAt").asText()).startsWith("2026-11-04");
    }
}
