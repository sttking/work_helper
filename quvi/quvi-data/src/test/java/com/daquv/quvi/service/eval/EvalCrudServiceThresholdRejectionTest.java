package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.dto.eval.EvalCasePatch;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.RejectedRowsException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.fixture.UniverseFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: incident — 2026-11-30 (#8545): 화면 검사를 거치지 않은 길로 들어온 0 이하 성능 한도를 서버가 그대로 저장해,
 *          맞게 답한 결과도 매번 시간 한도 Fail 이 됐다. 등록·편집·부분 변경 모두 0 이하 한도를 거절한다.
 */
public class EvalCrudServiceThresholdRejectionTest extends BaseIntegrationTest {

    @Autowired private SlVersionService evalCaseSlVersionService;
    @Autowired private EvalCrudService evalCrudService;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;

    private EvalCaseVersionFixtures.Branches evalCaseBranches;

    private Long branch(Long universeId) {
        if (evalCaseBranches == null) {
            evalCaseBranches = new EvalCaseVersionFixtures.Branches(evalCaseSlVersionService);
        }
        return evalCaseBranches.of(universeId);
    }

    private Long newUniverse() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        return UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
    }

    private static EvalCaseRequest caseOf(String question) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql("SELECT 1");
        return c;
    }

    private EvalCaseItem onlyItem(Long universeId) {
        List<EvalCaseItem> items = evalCrudService.getEvalCases(universeId, branch(universeId)).get(0).getTests();
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    @Test
    void register_nonPositiveThreshold_rowRejectedWithReason() {
        Long universeId = newUniverse();
        EvalCaseRequest negativeTime = caseOf("q-negative");
        negativeTime.setMaxNl2sqlTimeMs(-1000L);
        EvalCaseRequest zeroCalls = caseOf("q-zero");
        zeroCalls.setMaxTotalToolCalls(0);

        assertThatThrownBy(() -> evalCrudService.addEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(negativeTime, zeroCalls))))
                .isInstanceOfSatisfying(RejectedRowsException.class, ex -> {
                    assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(((AddEvalCasesResponse) ex.getData()).getDetails())
                            .extracting(AddEvalCasesResponse.ParsedRowResult::getErrorMessage)
                            .containsExactly("maxNl2sqlTimeMs must be more than 0",
                                    "maxTotalToolCalls must be more than 0");
                });
    }

    @Test
    void update_nonPositiveThreshold_rejectedAndStoredValueKept() {
        Long universeId = newUniverse();
        EvalCaseRequest c = caseOf("q-update");
        c.setMaxSqlExecTimeMs(5000L);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(c)));
        Integer id = onlyItem(universeId).getId();

        EvalCaseRequest edit = caseOf("q-update");
        edit.setMaxSqlExecTimeMs(0L);
        assertThatThrownBy(() -> evalCrudService.updateEvalCase(id, edit))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(onlyItem(universeId).getMaxSqlExecTimeMs()).isEqualTo(5000L);
    }

    @Test
    void patch_nonPositiveThreshold_rejectedAndStoredValueKept() {
        Long universeId = newUniverse();
        EvalCaseRequest c = caseOf("q-patch");
        c.setMaxNl2sqlTimeMs(3000L);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(c)));
        Integer id = onlyItem(universeId).getId();

        assertThatThrownBy(() -> evalCrudService.updatePartial(id,
                EvalCasePatch.builder().maxNl2sqlTimeMs(-1L).build()))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST));

        assertThat(onlyItem(universeId).getMaxNl2sqlTimeMs()).isEqualTo(3000L);
    }
}
