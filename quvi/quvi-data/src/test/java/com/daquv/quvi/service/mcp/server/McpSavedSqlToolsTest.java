package com.daquv.quvi.service.mcp.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.dbbrowse.DbBrowseSourceDto;
import com.daquv.quvi.dto.dbbrowse.SqlQueryResultDto;
import com.daquv.quvi.dto.listfolder.ListFolders;
import com.daquv.quvi.dto.savedsql.SavedSqlResponse;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.i18n.UiLanguage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.listfolder.FolderedList;
import com.daquv.quvi.service.listfolder.ListFolderScopes;
import com.daquv.quvi.service.listfolder.ListFolderService;
import com.daquv.quvi.service.savedsql.SavedSqlService;
import com.daquv.quvi.service.sl.SemanticAccessRuleService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the Saved SQL screen tools are the Saved SQL screen's own computation for the same person: the
 * list is what the person sees, with their folders and whether they may share, and carries no execution coordinate; a
 * Saved SQL opened from the list runs on its stored coordinate and nowhere else — a coordinate gone from the person's
 * Universe or an empty one in a Universe without exactly one DB Source runs nothing; a save names no DB Source, so the
 * server derives it as it does for a save with none designated; and a write the service would refuse for someone else's
 * item is refused before the person is asked; replacing the SQL of one is asked as what it is — the SQL saved now cannot
 * be brought back, and a shared one changes for everyone.
 *
 * Rule: MSF-SC7, CR-I21, MSF-SC22
 */
class McpSavedSqlToolsTest {

    private static final String USER = "user1";
    private static final McpPersonDecision.Words EN = new McpPersonDecision.Words(UiLanguage.EN);
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 9, 0);

    private final SavedSqlService savedSql = mock(SavedSqlService.class);
    private final DbBrowseService dbBrowse = mock(DbBrowseService.class);
    private final ListFolderService folders = mock(ListFolderService.class);
    private final ListFolderScopes scopes = mock(ListFolderScopes.class);
    private final UniverseShareGate shareGate = mock(UniverseShareGate.class);
    private final SettingService settings = mock(SettingService.class);
    private final SemanticAccessRuleService accessRules = mock(SemanticAccessRuleService.class);
    /** The DB Source each run of the editor's gate was sent to. */
    private final List<Long> ranOn = new ArrayList<>();

    private static SavedSqlResponse item(long id, String title, Long coordinate, boolean mine) {
        return new SavedSqlResponse(id, title, "SELECT * FROM orders", coordinate, false, mine, mine ? null : "Kim",
                AT, AT);
    }

    private void list(SavedSqlResponse... items) {
        when(savedSql.list(USER)).thenReturn(List.of(items));
    }

    private void sources(long... ids) {
        List<DbBrowseSourceDto> list = new ArrayList<>();
        for (long id : ids) {
            list.add(new DbBrowseSourceDto(id, "db" + id, true));
        }
        when(dbBrowse.listSources(USER)).thenReturn(list);
        when(dbBrowse.query(eq(USER), any(), anyString(), any())).thenAnswer(i -> {
            ranOn.add(i.getArgument(1));
            return new SqlQueryResultDto(List.of(), List.<Object[]>of(new Object[]{"East"}), false, false, List.of(),
                    null, List.of());
        });
    }

    private JsonNode run(long id) {
        return new McpSavedSqlTools.RunTool(savedSql, dbBrowse).call(USER, Map.of("id", id));
    }

    @Test
    void theListIsTheScreensListWithFoldersAndNoCoordinate() {
        list(item(1, "Mine", 2L, true), item(2, "Shared", 3L, false));
        when(scopes.scopeOf(FolderedList.SAVED_SQL, USER, false)).thenReturn(null);
        when(folders.view(any())).thenReturn(new ListFolders(List.of(new ListFolders.Folder("f1", "Monthly")),
                Map.of("1", "f1")));
        when(shareGate.isSharer(USER)).thenReturn(true);
        when(settings.universeIdOf(USER)).thenReturn(7L);
        when(accessRules.hasRulesInUniverse(7L)).thenReturn(true);

        JsonNode data = new McpSavedSqlTools.ListTool(savedSql, folders, scopes, shareGate, settings, accessRules).call(USER, Map.of());

        assertThat(data.path("items")).extracting(i -> i.path("title").asText()).containsExactly("Mine", "Shared");
        assertThat(data.path("items").get(1).path("sharedBy").asText()).isEqualTo("Kim");
        assertThat(data.path("items").get(1).path("mine").asBoolean()).isFalse();
        assertThat(data.path("items")).allSatisfy(i -> assertThat(i.has("universeSourceId")).isFalse());
        assertThat(data.path("folders").path("folders").get(0).path("name").asText()).isEqualTo("Monthly");
        assertThat(data.path("folders").path("assign").path("1").asText()).isEqualTo("f1");
        assertThat(data.path("mayShare").asBoolean()).isTrue();
        assertThat(data.path("accessRulesInUse").asBoolean()).isTrue();
    }

    @Test
    void foldersThatCannotBeReadLeaveTheListStanding() {
        list(item(1, "Mine", 2L, true));
        when(scopes.scopeOf(FolderedList.SAVED_SQL, USER, false))
                .thenThrow(new BusinessException(ExceptionMessage.NOT_FOUND));

        JsonNode data = new McpSavedSqlTools.ListTool(savedSql, folders, scopes, shareGate, settings, accessRules).call(USER, Map.of());

        assertThat(data.path("items")).hasSize(1);
        assertThat(data.path("folders").isNull()).isTrue();
    }

    @Test
    void anOpenedSavedSqlRunsOnItsStoredCoordinateNotAnotherSource() {
        list(item(1, "On two", 2L, true));
        sources(1, 2, 99);

        JsonNode data = run(1);

        assertThat(data.path("ran").asBoolean()).isTrue();
        assertThat(data.path("rows").get(0).get(0).asText()).isEqualTo("East");
        assertThat(ranOn).containsExactly(2L);
    }

    @Test
    void aCoordinateGoneFromTheUniverseRunsNothing() {
        list(item(1, "Gone", 7L, true));
        sources(1, 99);

        JsonNode data = run(1);

        assertThat(data.path("ran").asBoolean()).isFalse();
        assertThat(data.path("notRun").asText()).isEqualTo(McpSavedSqlTools.NOT_RUN_SOURCE_GONE);
        assertThat(data.path("savedOn").asLong()).isEqualTo(7L);
        assertThat(ranOn).isEmpty();
    }

    @Test
    void anEmptyCoordinateRunsOnlyWhereTheUniverseHasOneDbSource() {
        list(item(1, "Old", null, true));
        sources(5);
        assertThat(run(1).path("ran").asBoolean()).isTrue();
        assertThat(ranOn).containsExactly(5L);

        ranOn.clear();
        sources(5, 6);
        JsonNode data = run(1);
        assertThat(data.path("ran").asBoolean()).isFalse();
        assertThat(data.path("notRun").asText()).isEqualTo(McpSavedSqlTools.NOT_RUN_SOURCE_UNKNOWN);
        assertThat(ranOn).isEmpty();
    }

    @Test
    void aSavedSqlThePersonDoesNotSeeIsNotRun() {
        list(item(1, "Mine", 2L, true));
        sources(2);

        assertThatThrownBy(() -> run(8)).isInstanceOf(BusinessException.class);
        assertThat(ranOn).isEmpty();
    }

    @Test
    void aSaveNamesNoDbSource() {
        List<SavedSqlSaveRequest> saved = new ArrayList<>();
        when(savedSql.save(any(), eq(USER))).thenAnswer(i -> {
            saved.add(i.getArgument(0));
            return item(3, "Monthly", 2L, true);
        });

        JsonNode data = new McpSavedSqlTools.SaveTool(savedSql).call(USER, Map.of("title", "Monthly",
                "sql", "SELECT 1", "workflowId", "wf-1", "index", 2, "sqlEdited", true));

        assertThat(saved).singleElement().satisfies(request -> {
            assertThat(request.getUniverseSourceId()).isNull();
            assertThat(request.getTitle()).isEqualTo("Monthly");
            assertThat(request.getWorkflowId()).isEqualTo("wf-1");
            assertThat(request.getSourceIndex()).isEqualTo(2);
            assertThat(request.getSqlEdited()).isTrue();
        });
        assertThat(data.path("id").asLong()).isEqualTo(3);
        assertThat(data.has("universeSourceId")).isFalse();
    }

    @Test
    void someoneElsesItemIsRefusedBeforeAskingToChangeIt() {
        list(item(1, "Theirs", 2L, false));

        for (McpScreenTool tool : List.of(new McpSavedSqlTools.DeleteTool(savedSql),
                new McpSavedSqlTools.ShareTool(savedSql), new McpSavedSqlTools.UpdateTool(savedSql))) {
            assertThatThrownBy(() -> tool.question(USER, Map.of("id", 1, "title", "x", "sql", "SELECT 1"), EN))
                    .as(tool.name()).isInstanceOf(BusinessException.class);
        }
    }

    @Test
    void theQuestionNamesWhatIsWritten() {
        list(item(1, "Monthly sales", 2L, true));

        assertThat(new McpSavedSqlTools.DeleteTool(savedSql).question(USER, Map.of("id", 1), EN).message())
                .startsWith("Deletes the Saved SQL 'Monthly sales'.").contains("cannot be undone");
        assertThat(new McpSavedSqlTools.UpdateTool(savedSql).question(USER,
                Map.of("id", 1, "title", "Sales by month", "sql", "SELECT * FROM orders"), EN).message())
                .contains("Monthly sales → Sales by month");
        assertThat(new McpSavedSqlTools.SaveTool(savedSql).question(USER, Map.of("title", "Monthly", "sql", "SELECT 1"),
                EN).message()).contains("'Monthly'");
    }

    @Test
    void replacingTheSqlSaysItCannotBeBroughtBackAndWhoElseGetsIt() {
        SavedSqlResponse shared = new SavedSqlResponse(2L, "Team sales", "SELECT * FROM orders", 2L, true, true, null,
                AT, AT);
        list(item(1, "Monthly sales", 2L, true), shared);
        McpSavedSqlTools.UpdateTool update = new McpSavedSqlTools.UpdateTool(savedSql);

        assertThat(update.question(USER, Map.of("id", 1, "title", "Monthly sales", "sql", "SELECT 1"), EN).message())
                .contains("'Monthly sales'", "cannot be brought back").contains("SELECT 1").doesNotContain("shared");
        assertThat(update.question(USER, Map.of("id", 2, "title", "Sales", "sql", "SELECT 1"), EN).message())
                .contains("'Team sales'", "cannot be brought back", "shared with this Universe", "Sales", "SELECT 1");
    }

    @Test
    void anIdIsAWholePositiveNumber() {
        for (Object bad : List.of(0, -1, 1.5, "1; DROP", "abc", true)) {
            assertThatThrownBy(() -> McpSavedSqlTools.id(Map.of("id", bad))).as(String.valueOf(bad))
                    .isInstanceOf(BusinessException.class);
        }
        assertThat(McpSavedSqlTools.id(Map.of("id", 5_000_000_000L))).isEqualTo(5_000_000_000L);
        assertThat(McpSavedSqlTools.id(Map.of("id", "12"))).isEqualTo(12L);
    }
}
