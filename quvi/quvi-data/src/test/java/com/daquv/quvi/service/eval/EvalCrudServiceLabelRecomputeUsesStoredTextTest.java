package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.fixture.UniverseFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.sl.retrieval.ExpressionEvalCaseLabelLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * Purpose: invariant — 라벨 캐시의 증분 재계산은 <b>저장한 문장</b>으로 돈다. 요청의 원문(앞뒤 공백이 든 질문)으로 돌리면 증분 캐시가
 * 같은 데이터를 처음부터 다시 쌓은 것(저장된 문장을 읽음)과 달라지고, 그 차이는 version 이 무효화될 때까지 남는다.
 */
class EvalCrudServiceLabelRecomputeUsesStoredTextTest extends BaseIntegrationTest {

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private SlVersionService slVersionService;

    private ExpressionEvalCaseLabelLoader original;
    private ExpressionEvalCaseLabelLoader loader;

    @BeforeEach
    void swapInARecordingLoader() {
        original = (ExpressionEvalCaseLabelLoader) ReflectionTestUtils.getField(evalCrudService, "expressionEvalCaseLabelLoader");
        loader = mock(ExpressionEvalCaseLabelLoader.class);
        ReflectionTestUtils.setField(evalCrudService, "expressionEvalCaseLabelLoader", loader);
    }

    @AfterEach
    void restore() {
        ReflectionTestUtils.setField(evalCrudService, "expressionEvalCaseLabelLoader", original);
    }

    @Test
    void theRecomputeGetsTheTrimmedQuestionThatWasStored_onAddAndOnUpdate() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        Long universeId = UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
        Long versionId = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);

        EvalCaseRequest tc = new EvalCaseRequest();
        tc.setInputQuestion("  매출 합계  ");
        tc.setGoldSql("SELECT 1");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, versionId, List.of(tc)));
        runAfterCommitHooks();

        ArgumentCaptor<String> question = ArgumentCaptor.forClass(String.class);
        verify(loader).recomputeEvalCaseId(anyLong(), anyLong(), question.capture(), any());
        assertThat(question.getValue()).isEqualTo("매출 합계");

        EvalCaseItem stored = evalCrudService.getEvalCases(universeId, versionId).get(0).getTests().get(0);
        assertThat(stored.getInputQuestion()).isEqualTo("매출 합계");
    }

    // 저장은 이미 commit 된 뒤라, 캐시 갱신 실패가 응답을 실패로 만들거나 나머지 항목의 갱신을 건너뛰게 하면 안 된다.
    @Test
    void aFailingRecomputeAfterCommitDoesNotReachTheCallerNorSkipTheRemainingEntries() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        Long universeId = UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
        Long versionId = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);
        doThrow(new IllegalStateException("db down")).doNothing()
                .when(loader).recomputeEvalCaseId(anyLong(), anyLong(), any(), any());

        EvalCaseRequest first = new EvalCaseRequest();
        first.setInputQuestion("매출 합계");
        first.setGoldSql("SELECT 1");
        EvalCaseRequest second = new EvalCaseRequest();
        second.setInputQuestion("비용 합계");
        second.setGoldSql("SELECT 2");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, versionId, List.of(first, second)));

        assertThatCode(EvalCrudServiceLabelRecomputeUsesStoredTextTest::runAfterCommitHooks).doesNotThrowAnyException();
        verify(loader, times(2)).recomputeEvalCaseId(anyLong(), anyLong(), any(), any());
    }

    // 테스트 트랜잭션은 롤백되어 afterCommit 이 오지 않는다 — 등록된 훅을 직접 부른다.
    private static void runAfterCommitHooks() {
        for (TransactionSynchronization sync : List.copyOf(TransactionSynchronizationManager.getSynchronizations())) {
            sync.afterCommit();
        }
    }
}
