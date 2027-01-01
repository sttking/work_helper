package com.daquv.quvi.service.sl;

import com.daquv.quvi.controller.SemanticLayerController;
import com.daquv.quvi.dto.sl.SlDdlImportRequest;
import com.daquv.quvi.dto.sl.SlImportResultDto;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.agentcustomcontext.SemanticContexts;
import com.daquv.quvi.service.sl.expr.ExpressionExprAnalyzer;
import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.io.SlDdlImportService;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Set;

import static com.daquv.quvi.service.sl.SlTestFixtures.VERSION_ID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — import 와 merge 미리보기의 보고는 아무것도 막지 않는다. 검증이 실패하면 보고 없이 가고, import 는 쓰인
 * 결과로 답한다 — 이미 쓰인 import 가 실패로 응답하면 화면·agent 가 다시 들이거나 Branch 경유 import 를 버린다.
 *
 * Rule: SL-C14
 */
@ExtendWith(MockitoExtension.class)
class ImportAndMergeReportBlocksNothingTest {

    @Mock private SemanticTableRepository tableRepository;
    @Mock private SemanticColumnRepository columnRepository;
    @Mock private SemanticJoinRepository joinRepository;
    @Mock private SemanticExpressionRepository expressionRepository;
    @Mock private EvalCaseRepository evalCaseRepository;
    @Mock private TextStoreService textStoreService;
    @Mock private JoinExprAnalyzer joinExprAnalyzer;
    @Mock private ExpressionExprAnalyzer expressionExprAnalyzer;
    @Mock private EvalCaseSqlAnalyzer evalCaseSqlAnalyzer;
    @Mock private ColumnDescriptionHelper columnDescriptionHelper;
    @Mock private CustomContextCitations customContextCitations;
    @Mock private SemanticContexts semanticContexts;

    @InjectMocks
    private SlValidationService validationService;

    @BeforeEach
    void validationFails() {
        lenient().when(tableRepository.findByVersionIdOrderByNameAsc(anyLong()))
                .thenThrow(new IllegalStateException("validation broke"));
    }

    @Test
    void aValidationFailureLeavesTheReportOut() {
        assertThat(validationService.baseline(VERSION_ID)).isNull();
        assertThat(validationService.introducedSince(new SlValidationService.Baseline(Set.of()), VERSION_ID)).isNull();
        assertThat(validationService.introducedSince(null, VERSION_ID)).isNull();
    }

    @Test
    void anImportAnswersWithWhatItWrote_whenValidationFails() {
        SlDdlImportService ddlImport = mock(SlDdlImportService.class);
        when(ddlImport.importDdl(any(), any())).thenReturn(SlImportResultDto.builder().tablesCreated(1).build());
        SemanticLayerController controller = new SemanticLayerController(null, null, null, null, ddlImport, null,
                validationService, null, null, null, mock(UniverseScopeGuard.class), null, null, null, null);

        SlImportResultDto result = controller.importDdl(VERSION_ID,
                new SlDdlImportRequest(1L, null, null, "CREATE TABLE T (A INT);")).getBody().getData();

        assertThat(result.getTablesCreated()).isEqualTo(1);
        assertThat(result.getNewValidationIssues()).isNull();
    }
}
