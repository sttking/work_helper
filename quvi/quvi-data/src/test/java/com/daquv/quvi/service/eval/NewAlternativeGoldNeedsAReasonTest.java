package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.AltGoldSql;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.fixture.UniverseFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.sl.SlVersionService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 새로 등록하는 대체 정답은 그 이유와 함께만 받는다. 판정은 quvi-data 의 등록 경로에 있어 화면 밖(JSON·시트·agent
 * 제안 수락·부분 수정·Semantic Layer 가져오기)도 같은 답을 받는다. 이유 없이 이미 저장된 옛 대체 정답은 그대로 둘 수 있다.
 * Rule: SE-I80
 */
class NewAlternativeGoldNeedsAReasonTest extends BaseIntegrationTest {

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private SlVersionService slVersionService;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private EvalCasePortabilityService evalCasePortabilityService;
    @Autowired private TextStoreService textStoreService;
    @Autowired private EvalCaseRepository evalCaseRepository;

    @Test
    void aNewAlternativeWithoutAReasonIsRefused() {
        assertThatThrownBy(() -> EvalCrudService.requireReasonForNewAlternatives(
                List.of(new AltGoldSql("SELECT 1", " ")), List.of()))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("이유");
    }

    @Test
    void anAlternativeAlreadyStoredWithoutAReasonStays() {
        assertThatCode(() -> EvalCrudService.requireReasonForNewAlternatives(
                List.of(new AltGoldSql("SELECT 1 ", null)), List.of(new AltGoldSql("SELECT 1", null))))
                .doesNotThrowAnyException();
    }

    @Test
    void aNewAlternativeWithAReasonIsAccepted() {
        assertThatCode(() -> EvalCrudService.requireReasonForNewAlternatives(
                List.of(new AltGoldSql("SELECT 2", "코드 조건 대신 이름 LIKE")), List.of()))
                .doesNotThrowAnyException();
    }

    @Test
    void anOverwriteRowWithoutAReasonIsRefusedAloneAndTheRestOfTheBatchLands() {
        Long universeId = UniverseFixtures.holding(universeRepository, universeSourceRepository,
                dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection()));
        Long branch = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch, List.of(caseOf("q1"))));

        EvalCaseRequest revised = caseOf("q1");
        revised.setAltGoldSqls(List.of(new AltGoldSql("SELECT 2", null)));
        AddEvalCasesResponse response = evalCrudService.importEvalCases(
                new AddEvalCasesRequest(universeId, branch, List.of(revised, caseOf("q2"))), true);

        assertThat(response.getAddedCount()).isEqualTo(1);
        assertThat(response.getUpdatedCount()).isZero();
        assertThat(response.getDetails().get(0).getIndex()).isEqualTo(1);
        assertThat(response.getDetails().get(0).getErrorMessage()).contains("이유");
        List<EvalCaseItem> items = evalCrudService.getEvalCases(universeId, branch).get(0).getTests();
        assertThat(items).extracting(EvalCaseItem::getInputQuestion).containsExactlyInAnyOrder("q1", "q2");
        assertThat(evalCrudService.readCurrent(items.stream()
                .filter(i -> i.getInputQuestion().equals("q1")).findFirst().orElseThrow().getId())
                .getAltGoldSqls()).isNullOrEmpty();
    }

    @Test
    void aSemanticLayerImportSkipsOnlyTheItemsThatAddAnAlternativeWithoutAReason() {
        Long universeId = UniverseFixtures.holding(universeRepository, universeSourceRepository,
                dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection()));
        Long branch = new EvalCaseVersionFixtures.Branches(slVersionService).of(universeId);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch, List.of(caseOf("q1"), caseOf("q4"))));
        Integer q1 = idOf(universeId, branch, "q1");
        Integer q4 = idOf(universeId, branch, "q4");
        // 이유 없이 저장된 옛 대체 Gold — 지금 등록 경로는 이렇게 쓰지 않는다.
        textStoreService.write(TextStoreEntityType.EVAL_CASE, String.valueOf(q4), EvalCrudService.FIELD_ALT_GOLD_SQLS,
                "[\"SELECT 9\"]");

        Map<String, Object> addsToMatched = entry("q1", "SELECT 10", Map.of("sql", "SELECT 2"));
        addsToMatched.put("caseKey", evalCaseRepository.findById(q1).orElseThrow().getCaseKey());
        EvalCasePortabilityService.ImportResult result = evalCasePortabilityService.importCases(universeId, branch,
                List.of(addsToMatched,
                        entry("q2", "SELECT 2", Map.of("sql", "SELECT 3")),
                        entry("q3", "SELECT 3", Map.of("sql", "SELECT 4", "reason", "코드 조건 대신 이름 LIKE")),
                        entry("q4", "SELECT 40", Map.of("sql", "SELECT 9"))),
                Map.of(), true);

        assertThat(result.added()).isEqualTo(1);
        assertThat(result.updated()).isEqualTo(1);
        assertThat(result.deleted()).isZero();
        assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("1번째 항목").contains("이유"));
        assertThat(result.warnings()).anySatisfy(w -> assertThat(w).contains("2번째 항목").contains("이유"));
        List<EvalCaseItem> items = evalCrudService.getEvalCases(universeId, branch).get(0).getTests();
        assertThat(items).extracting(EvalCaseItem::getInputQuestion).containsExactlyInAnyOrder("q1", "q3", "q4");
        assertThat(evalCrudService.readCurrent(q1).getGoldSql()).as("짝 Eval Case 는 지금 값 그대로 남는다")
                .isEqualTo("SELECT 1 -- q1");
        assertThat(evalCrudService.readCurrent(q1).getAltGoldSqls()).isNullOrEmpty();
        assertThat(evalCrudService.readCurrent(q4).getGoldSql()).isEqualTo("SELECT 40");
        assertThat(evalCrudService.readCurrent(q4).getAltGoldSqls()).extracting(AltGoldSql::getSql)
                .containsExactly("SELECT 9");
    }

    private Integer idOf(Long universeId, Long branch, String question) {
        return evalCrudService.getEvalCases(universeId, branch).get(0).getTests().stream()
                .filter(i -> i.getInputQuestion().equals(question)).findFirst().orElseThrow().getId();
    }

    private static Map<String, Object> entry(String question, String goldSql, Map<String, String> alternative) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("inputQuestion", question);
        m.put("goldSql", goldSql);
        m.put(EvalCrudService.FIELD_ALT_GOLD_SQLS, List.of(alternative));
        return m;
    }

    private static EvalCaseRequest caseOf(String question) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql("SELECT 1 -- " + question);
        return c;
    }
}
