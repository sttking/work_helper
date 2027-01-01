package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.fixture.UniverseFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Eval Case 는 Eval Profile 을 이름으로만 가리키고, 등록되지 않은 이름을 하나라도 실은 등록 요청은
 * 아무 행도 저장하지 않는다. 그 칸을 싣지 않은 편집은 가리키던 Profile 을 지우지 않는다. 가리키는 Eval Case 가 있는
 * Profile 은 지워지지 않는다.
 *
 * Rule: TI-I85
 */
class EvalCaseEvalProfileReferenceTest extends BaseIntegrationTest {

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private EvalProfileService evalProfileService;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private SlVersionService slVersionService;

    @Test
    void caseReferencesAProfileByNameOnly() {
        Long universeId = newUniverse();
        Long branch = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);
        evalProfileService.save(universeId, "teacher_a", Map.of("deptCd", List.of("A", "B")));

        // 이름 하나가 틀리면 맞는 행도 저장되지 않는다.
        assertThatThrownBy(() -> evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("q1", "teacher_a"), caseOf("q2", "teacher_typo")))))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("2번째");
        assertThat(items(universeId, branch)).isEmpty();

        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch,
                List.of(caseOf("q1", "teacher_a"), caseOf("q2", null))));
        EvalCaseItem q1 = item(universeId, branch, "q1");
        assertThat(q1.getEvalProfile()).isEqualTo("teacher_a");
        assertThat(item(universeId, branch, "q2").getEvalProfile()).isNull();

        // 이 칸을 모르는 편집(null)은 그대로 두고, 빈 값은 지운다.
        evalCrudService.updateEvalCase(q1.getId(), caseOf("q1", null));
        assertThat(item(universeId, branch, "q1").getEvalProfile()).isEqualTo("teacher_a");

        assertThatThrownBy(() -> evalProfileService.delete(universeId, "teacher_a"))
                .isInstanceOf(BusinessException.class);

        evalCrudService.updateEvalCase(q1.getId(), caseOf("q1", ""));
        assertThat(item(universeId, branch, "q1").getEvalProfile()).isNull();
        evalProfileService.delete(universeId, "teacher_a");
        assertThat(evalProfileService.names(universeId)).isEmpty();
    }

    private Long newUniverse() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        return UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
    }

    private static EvalCaseRequest caseOf(String question, String evalProfile) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql("SELECT 1 -- " + question);
        c.setEvalProfile(evalProfile);
        return c;
    }

    private List<EvalCaseItem> items(Long universeId, Long branch) {
        return evalCrudService.getEvalCases(universeId, branch).get(0).getTests();
    }

    private EvalCaseItem item(Long universeId, Long branch, String question) {
        return items(universeId, branch).stream()
                .filter(i -> question.equals(i.getInputQuestion()))
                .findFirst().orElseThrow();
    }
}
