package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.dto.savedsql.SavedSqlBindingSaveRequest;
import com.daquv.quvi.dto.savedsql.SavedSqlSaveRequest;
import com.daquv.quvi.entity.SavedSql;
import com.daquv.quvi.entity.SavedSqlSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.DataEndpointShareTargetRepository;
import com.daquv.quvi.repository.DataEndpointToolNameRepository;
import com.daquv.quvi.repository.DashboardConfigRepository;
import com.daquv.quvi.repository.ReportRepository;
import com.daquv.quvi.repository.SavedSqlRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.DbSourceService;
import com.daquv.quvi.service.dbbrowse.DbBrowseService;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.report.ReportAttachmentRows;
import com.daquv.quvi.service.report.ReportCrudService;
import com.daquv.quvi.service.report.ReportDatasetSource;
import com.daquv.quvi.service.report.ReportExportImportService;
import com.daquv.quvi.service.signal.SignalEventRecorder;
import com.daquv.quvi.service.sl.manifest.SemanticService;
import com.daquv.quvi.service.universe.UniverseService;
import com.daquv.quvi.service.universe.UniverseShareGate;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.service.federation.federationsql.StatementSourcePlanner;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 저장해 두고 나중에 혼자 다시 실행할 SQL 은 자립 문장이어야 한다. 같은 turn 의 extraction 이
 * load 해 둔 표를 읽는 assembly SQL 은 저장 시점에 거부된다 — 저장되면 report 가 돌릴 때마다 그 표가 없어 비어 있는
 * dataset 이 된다. 같은 turn 의 extraction SQL 은 source 하나에 그대로 가는 문장이라 저장된다. 만들기만이 아니라
 * 이미 있는 Saved SQL 의 문장을 고치는 길과 보고서 번들을 가져오는 길도 같은 거부를 지난다 — 한 길이라도 빠지면 그리로
 * 조립 문장이 들어온다. 두 거부 모두 답변에서 저장하는 길과 DB Source 마다 CTE 를 두는 길을 함께 말한다 — 한쪽만 말하면
 * 사용자는 다른 길이 있는 줄 모른다.
 *
 * 그 Version 의 semantic table 이름은 적재 이름의 꼴이어도 적재 표가 아니라 저장된다 — 두 이름공간은 따로다.
 *
 * Rule: FED-I13.1, FED-I7
 */
class AssemblySqlIsNotSavedTest {

    private static final String TURN = "wf-federated";
    private static final String EXTRACTION = "SELECT branch_id, SUM(amount) AS sales FROM sales GROUP BY branch_id";
    private static final String ASSEMBLY = "SELECT s.branch_id, s.sales, t.target FROM sales s JOIN targets t ON s.branch_id = t.branch_id";
    private static final String READS_LOADS =
            "SELECT s.branch_id FROM federation_sales s JOIN federation_targets t ON s.branch_id = t.branch_id";

    private final Nl2sqlResultStorageService storage = mock(Nl2sqlResultStorageService.class);
    private final SemanticService semanticService = mock(SemanticService.class);
    private final SelfStandingSqlGuard guard = new SelfStandingSqlGuard(storage, semanticService);

    {
        when(storage.readDependentStatements(TURN)).thenReturn(Set.of(1));
        when(storage.readStatements(TURN)).thenReturn(Map.of(0, EXTRACTION, 1, ASSEMBLY));
        when(storage.readCanonicalStatements(TURN)).thenReturn(Map.of(0, EXTRACTION, 1, ASSEMBLY));
    }

    @Test
    void theAssemblySqlOfATurnIsRefused() {
        assertThatThrownBy(() -> guard.requireSelfStanding("user1", TURN, null, "  " + ASSEMBLY.toLowerCase() + " ;"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("답변에서 보고서 데이터셋으로 저장")
                .hasMessageContaining("DB Source 마다 CTE");
    }

    @Test
    void theAssemblySqlNamedByItsIndexIsRefused() {
        assertThatThrownBy(() -> guard.requireSelfStanding("user1", TURN, 1, ASSEMBLY))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void anExtractionSqlOfTheSameTurnIsSaved() {
        assertThatCode(() -> guard.requireSelfStanding("user1", TURN, 0, EXTRACTION)).doesNotThrowAnyException();
    }

    @Test
    void aSqlWithoutATurnIsSaved() {
        assertThatCode(() -> guard.requireSelfStanding("user1", null, null, ASSEMBLY)).doesNotThrowAnyException();
    }

    @Test
    void aSqlReadingTablesATurnLoadedIsRefusedEvenWithoutTheTurn() {
        assertThatThrownBy(() -> guard.requireSelfStanding("user1", null, null,
                "SELECT s.branch_id FROM federation_sales s JOIN federation_targets t ON s.branch_id = t.branch_id"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("federation_sales")
                .hasMessageContaining("답변에서 보고서 데이터셋으로 저장")
                .hasMessageContaining("DB Source 마다 CTE");
    }

    @Test
    void aSemanticTableOfTheVersionIsNotALoadedTableWhateverItIsNamed() {
        when(semanticService.findActiveMainSemanticLayerJson("user1")).thenReturn("""
                {"semantic_tables": [
                  {"name": "federation_sales", "node_relation": {"alias": "sales_physical"}},
                  {"name": "orders", "node_relation": {"alias": "federation_orders"}}]}""");

        assertThatCode(() -> guard.requireSelfStanding("user1", null, null,
                "SELECT branch_id FROM federation_sales")).doesNotThrowAnyException();
        assertThatCode(() -> guard.requireSelfStanding("user1", null, null,
                "SELECT branch_id FROM federation_orders")).doesNotThrowAnyException();
        assertThatThrownBy(() -> guard.requireSelfStanding("user1", null, null,
                "SELECT s.branch_id FROM federation_sales s JOIN federation_targets t ON s.branch_id = t.branch_id"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("federation_targets")
                .hasMessageNotContaining("federation_sales");
    }

    @Test
    void aStatementThatBringsItsExtractionsAlongAsCtesIsSaved() {
        assertThatCode(() -> guard.requireSelfStanding("user1", null, null, """
                WITH federation_sales AS (SELECT branch_id, SUM(amount) AS sales FROM sales GROUP BY branch_id),
                     federation_targets AS (SELECT branch_id, target FROM targets)
                SELECT s.branch_id, s.sales, t.target FROM federation_sales s
                JOIN federation_targets t ON s.branch_id = t.branch_id""")).doesNotThrowAnyException();
    }

    @Test
    void editingASavedSqlIntoAStatementReadingLoadsIsRefused() {
        SavedSqlRepository bookmarks = mock(SavedSqlRepository.class);
        TextStoreService textStore = mock(TextStoreService.class);
        when(bookmarks.findByBookmarkIdAndUserId(7L, "u")).thenReturn(Optional.of(
                SavedSql.builder().userId("u").source(SavedSqlSource.USER).build()));
        SavedSqlService service = new SavedSqlService(bookmarks, mock(UserNameService.class), textStore,
                mock(SettingService.class), mock(UniverseShareGate.class), mock(DbSourceService.class),
                mock(SignalEventRecorder.class), mock(WorkflowRepository.class),
                guard, mock(SavedSqlBindingService.class),
                mock(DbBrowseService.class), mock(StatementSourcePlanner.class));

        assertThatThrownBy(() -> service.update(7L, new SavedSqlSaveRequest("t", READS_LOADS, null, null, null, null), "u"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("federation_sales");
        verifyNoInteractions(textStore);
    }

    @Test
    void editingASavedSqlIntoTheAssemblySqlOfItsTurnIsRefused() {
        SavedSqlRepository bookmarks = mock(SavedSqlRepository.class);
        when(bookmarks.findByBookmarkIdAndUserId(7L, "u")).thenReturn(Optional.of(
                SavedSql.builder().userId("u").source(SavedSqlSource.USER).workflowId(TURN).build()));
        SavedSqlService service = new SavedSqlService(bookmarks, mock(UserNameService.class),
                mock(TextStoreService.class), mock(SettingService.class), mock(UniverseShareGate.class),
                mock(DbSourceService.class), mock(SignalEventRecorder.class), mock(WorkflowRepository.class),
                guard, mock(SavedSqlBindingService.class),
                mock(DbBrowseService.class), mock(StatementSourcePlanner.class));

        assertThatThrownBy(() -> service.update(7L, new SavedSqlSaveRequest("t", ASSEMBLY, null, null, null, null), "u"))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void aReportDatasetWhoseTemplateReadsLoadsIsRefusedEvenWhenItsOriginalSqlDoesNot() {
        SavedSqlRepository bookmarks = mock(SavedSqlRepository.class);
        TextStoreService textStore = mock(TextStoreService.class);
        SavedSqlBindingService service = bindingService(bookmarks, textStore);

        assertThatThrownBy(() -> service.save(
                new SavedSqlBindingSaveRequest(READS_LOADS, EXTRACTION, "[]", null, null, null, null, null), "u"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("federation_sales");
        verifyNoInteractions(bookmarks, textStore);
    }

    @Test
    void aReportDatasetWithoutATemplateIsRefused() {
        SavedSqlRepository bookmarks = mock(SavedSqlRepository.class);
        SavedSqlBindingService service = bindingService(bookmarks, mock(TextStoreService.class));

        assertThatThrownBy(() -> service.save(
                new SavedSqlBindingSaveRequest(" ", EXTRACTION, "[]", null, null, null, null, null), "u"))
                .isInstanceOf(BusinessException.class);
        verifyNoInteractions(bookmarks);
    }

    private SavedSqlBindingService bindingService(SavedSqlRepository bookmarks, TextStoreService textStore) {
        return new SavedSqlBindingService(bookmarks, mock(FormatFieldResolver.class), textStore,
                mock(SettingService.class), mock(UniverseService.class), mock(SignalEventRecorder.class), guard,
                mock(WorkflowRepository.class), mock(ReportRepository.class), mock(DbBrowseService.class),
                mock(StatementSourcePlanner.class), mock(DataEndpointToolNameRepository.class), mock(DataEndpointShareTargetRepository.class));
    }

    @Test
    void importingABundleWhoseStatementReadsLoadsIsRefused() {
        SettingService settings = mock(SettingService.class);
        when(settings.requireUniverseIdOf("u")).thenReturn(1L);
        SavedSqlRepository bookmarks = mock(SavedSqlRepository.class);
        ReportRepository reports = mock(ReportRepository.class);
        ReportExportImportService service = new ReportExportImportService(reports, bookmarks,
                mock(DashboardConfigRepository.class), mock(TextStoreService.class), new ObjectMapper(), settings,
                mock(UniverseService.class), mock(ReportCrudService.class), mock(ReportDatasetSource.class), guard,
                bindingService(bookmarks, mock(TextStoreService.class)), mock(ReportAttachmentRows.class));
        Map<String, Object> bundle = Map.of(
                "bundleVersion", 1,
                "report", Map.of("title", "r", "bookmarkPlaceholder", "$BOOKMARK_0", "textFields", Map.of()),
                "bookmarks", List.of(Map.of("placeholder", "$BOOKMARK_0",
                        "originalSql", READS_LOADS, "sqlTemplate", READS_LOADS)));

        assertThatThrownBy(() -> service.importReport(bundle, "u", false))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("federation_sales");
        verifyNoInteractions(bookmarks, reports);
    }
}
