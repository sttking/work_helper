package com.daquv.quvi.agent.tool;

import com.daquv.quvi.service.eval.GlobalEvalSettingsService;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.document.DocumentEntries;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.issue.IssueService;
import com.daquv.quvi.service.notification.NotificationSettingsService;
import com.daquv.quvi.service.prospector.ProspectorReadsService;
import com.daquv.quvi.service.prospector.ProspectorSettingsService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import com.daquv.quvi.service.eval.EvalRunComparisonService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.agent.tool.settings.SettingAreas;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 대화에 Universe 가 없으면 Universe 에 서는 도구는 모두 같은 code 와 같은 문장으로 거절한다.
 *          도구마다 문장이 다르면(한때 영어·한국어, "No Universe"·"no Universe" 가 섞였다) agent 가 같은 설정 누락을
 *          서로 다른 문제로 읽는다. 사용자가 비어 있는 대화도 도구마다 같은 한 문장이다.
 */
class NoUniverseIsOneAnswerAcrossToolsTest {

    private final SettingService settings = mock(SettingService.class);

    private final Map<String, AbstractToolHandler<ToolState, ?>> tools = tools();

    private Map<String, AbstractToolHandler<ToolState, ?>> tools() {
        // stub 없이 두면 mock 은 Long 에 0 을 돌려준다 — Universe 0 에 선 것처럼 보인다.
        when(settings.universeIdOf(anyString())).thenReturn(null);
        EvalRunService evalRuns = mock(EvalRunService.class);
        EvalCaseRepository evalCases = mock(EvalCaseRepository.class);
        Map<String, AbstractToolHandler<ToolState, ?>> t = new LinkedHashMap<>();
        t.put("listSuggestions", new ListSuggestionsHandler(mock(SuggestionReviewService.class), settings));
        t.put("listEvalRuns", new ReadEvalRunsHandler(evalRuns, settings));
        t.put("getTestStatus", new ReadEvalStatusHandler(evalRuns, settings, evalCases, mock(TextStoreService.class),
                EvalCaseVersionFixtures.oneVersion(1L, List.of()), mock(GlobalEvalSettingsService.class),
                mock(EvalRunComparisonService.class)));
        t.put("editIssues", new EditIssuesHandler(mock(IssueService.class), settings, 10));
        t.put("listDocuments", new ListDocumentsHandler(mock(DocumentEntries.class), mock(DocumentEntryService.class), settings,
                null, null));
        t.put("getSettings", new ReadSettingAreasHandler(settings, SettingAreas.none(), List.of(
                        new ProspectorReadsView(mock(ProspectorReadsService.class), mock(ProspectorSettingsService.class)),
                        new RecentNotificationsView(mock(NotificationSettingsService.class)))));
        return t;
    }

    private static final Map<String, Map<String, Object>> ARGS = Map.of(
            "editIssues", Map.of("op", "comment", "id", 1, "body", "hello"),
            "getSettings", Map.of("area", "prospector", "view", "reads"));

    @Test
    void aUserWithoutAUniverseGetsOneAnswerFromEveryTool() throws Exception {
        AgentState state = new AgentState();
        state.setUserId("user1");

        assertThat(answers(state)).allSatisfy((tool, response) -> {
            assertThat(ToolResponse.errorCode(response)).as(tool).isEqualTo(ToolResponse.NOT_CONFIGURED);
            assertThat(response).as(tool).isEqualTo(UniverseScope.notConfigured(state));
        });
    }

    @Test
    void aConversationWithoutAUserGetsOneAnswerFromEveryTool() throws Exception {
        AgentState state = new AgentState();

        assertThat(answers(state)).allSatisfy((tool, response) ->
                assertThat(response).as(tool).isEqualTo(UniverseScope.notConfigured(state)));
    }

    private Map<String, String> answers(AgentState state) throws Exception {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, AbstractToolHandler<ToolState, ?>> e : tools.entrySet()) {
            out.put(e.getKey(), e.getValue().execute(state, e.getKey(), ARGS.getOrDefault(e.getKey(), Map.of())));
        }
        return out;
    }
}
