package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.controller.DbSourceController;
import com.daquv.quvi.controller.UniverseController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.universe.UniverseNameDto;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentEntries;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.log.LogSourceService;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.tool.ToolName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.OutputSchemaConformance.assertConforms;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — what an operator tool returns on success fits the output schema it declares, for the tools whose
 *          success no other handler test reaches: GetLog, ReadUniverses, ListDocuments and the Suggest pairs of the
 *          editing tools.
 *
 * Rule: MSF-C10
 */
class ResultsWithoutOtherTestsFitTheirSchemaTest {

    private static final String USER = "operator-1";

    private final AgentState state = state();

    private static AgentState state() {
        AgentState s = new AgentState();
        s.setUserId(USER);
        s.setVersionId(7L);
        return s;
    }

    @Test
    void getLog() throws Exception {
        LogSourceService logs = mock(LogSourceService.class);
        when(logs.read(any(), anyInt())).thenReturn(new LogSourceService.LogReadResult("quvi", "line 1\nline 2", 2,
                true, 40, 42, null, null));
        GetLogHandler handler = new GetLogHandler(logs, new ReadBudget(4096, TokenEstimator.fixed(1)));

        assertConforms("GetLog", handler.execute(state, "GetLog", Map.of("sourceName", "quvi", "command", "tail -2")));
    }

    @Test
    void readUniverses() throws Exception {
        UniverseController universes = mock(UniverseController.class);
        when(universes.listNames()).thenReturn(ResponseEntity.ok(SuccessResponse.success(
                List.of(new UniverseNameDto(1L, "Sales")))));
        ReadUniversesHandler handler = new ReadUniversesHandler(universes, mock(DbSourceController.class));

        assertConforms("ReadUniverses", handler.execute(state, "ReadUniverses", Map.of("view", "universes")));
    }

    @Test
    void listDocuments() throws Exception {
        DocumentEntries entries = mock(DocumentEntries.class);
        when(entries.standing(1L, 7L)).thenReturn(List.of());
        DocumentEntryService entryService = mock(DocumentEntryService.class);
        when(entryService.citationIssues(1L, 7L)).thenReturn(Map.of());
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(USER)).thenReturn(1L);
        ListDocumentsHandler handler = new ListDocumentsHandler(entries, entryService, settings, null, null);

        assertConforms("ListDocuments", handler.execute(state, "ListDocuments", Map.of()));
    }

    @Test
    void everySuggestPairOfAnEditingTool() throws Exception {
        AgentSuggestionService suggestions = mock(AgentSuggestionService.class);
        Suggestion queued = new Suggestion(Suggestion.Source.QUVI_BOT, 0, 1L, "wf-1", USER, "EditTable",
                Map.of("tableName", "ACCT"), "ACCT", "the description is wrong", null, List.of(),
                Suggestion.Status.PENDING, null, null, null, null, LocalDateTime.now());
        when(suggestions.suggestEdit(any(), any(), any(), any(), any())).thenReturn(queued);
        SettingService settings = mock(SettingService.class);
        when(settings.universeIdOf(anyString())).thenReturn(1L);
        List<String> pairs = List.of(ToolName.SUGGEST_ADD_EXPRESSION, ToolName.SUGGEST_EDIT_EXPRESSION,
                        ToolName.SUGGEST_DELETE_EXPRESSION, ToolName.SUGGEST_EDIT_COLUMN, ToolName.SUGGEST_EDIT_TABLE,
                        ToolName.SUGGEST_ADD_JOIN, ToolName.SUGGEST_EDIT_JOIN, ToolName.SUGGEST_DELETE_JOIN,
                        ToolName.SUGGEST_ADD_CONTEXT, ToolName.SUGGEST_EDIT_CONTEXT, ToolName.SUGGEST_DELETE_CONTEXT)
                .stream().map(ToolName::wire).toList();
        SuggestEditHandler handler = new SuggestEditHandler(suggestions, settings, pairs);

        for (String tool : pairs) {
            assertConforms(tool, handler.execute(state, tool, Map.of("reason", "the description is wrong")));
        }
    }
}
