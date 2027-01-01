package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.ArgumentExpectation;
import com.daquv.quvi.dto.eval.ExpectedCall;
import com.daquv.quvi.dto.eval.FollowUpTurn;
import com.daquv.quvi.dto.eval.OutcomeType;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.dto.eval.TrajectoryExpectation;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.UniverseFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 후속 턴 저장은 text_store JSON 이며 별도 테이블이 없다(빈 리스트는
 * null 로 저장되어 단일 턴과 동일 경로) + 저작 검증(선언 가능한 종류, gold 필수 종류,
 * Trajectory 선언). 케이스 편집기가 저장한 후속 턴이 text_store round-trip 으로 그대로
 * 복원되어야 편집 모달 prefill·멀티턴 실행이 성립한다.
 *
 * Rule: TI-I31, TI-I43
 */
public class EvalCrudServiceMultiTurnTest extends BaseIntegrationTest {

    @Autowired private SlVersionService evalCaseSlVersionService;
    private EvalCaseVersionFixtures.Branches evalCaseBranches;

    /** Eval Case 는 Branch 에만 쓸 수 있다 — Universe 마다 Branch 하나에 쓰고 그 Branch 를 읽는다. */
    private Long branch(Long universeId) {
        if (evalCaseBranches == null) {
            evalCaseBranches = new EvalCaseVersionFixtures.Branches(evalCaseSlVersionService);
        }
        return evalCaseBranches.of(universeId);
    }

    @Autowired private EvalCrudService evalCrudService;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private EvalCaseRepository evalCaseRepository;

    private Long newUniverse() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        return UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
    }

    private EvalCaseItem onlyItem(Long universeId) {
        List<EvalCaseItem> items = evalCrudService.getEvalCases(universeId, branch(universeId)).get(0).getTests();
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    @Test
    void addCase_withFollowUpTurns_roundTripsThroughTextStore() {
        // Given — turn-0 + 후속 턴 2개
        Long universeId = newUniverse();
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion("5월 잔액은?");
        c.setGoldSql("SELECT bal FROM t");
        c.setFollowUpTurns(List.of(
                new FollowUpTurn("그 중 상위 3개만", "SELECT bal FROM t ORDER BY bal DESC LIMIT 3"),
                new FollowUpTurn("합계는?", "SELECT SUM(bal) FROM t")));

        // When
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(c)));

        // Then — 후속 턴이 순서·필드 그대로 복원 (편집 모달 prefill 원본)
        EvalCaseItem item = onlyItem(universeId);
        assertThat(item.getFollowUpTurns()).hasSize(2);
        assertThat(item.getFollowUpTurns().get(0).getQuestion()).isEqualTo("그 중 상위 3개만");
        assertThat(item.getFollowUpTurns().get(0).getGoldSql())
                .isEqualTo("SELECT bal FROM t ORDER BY bal DESC LIMIT 3");
        assertThat(item.getFollowUpTurns().get(1).getQuestion()).isEqualTo("합계는?");
    }

    @Test
    void addCase_noFollowUpTurns_singleTurn() {
        // Given — 후속 턴 없는 단일 턴 케이스
        Long universeId = newUniverse();
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion("단일 턴");
        c.setGoldSql("SELECT 1");

        // When
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(c)));

        // Then — followUpTurns 는 비어있음 (단일 턴 = 기존 동작 불변)
        assertThat(onlyItem(universeId).getFollowUpTurns()).isNullOrEmpty();
    }

    @Test
    void addCase_sqlTurnWithoutGold_isRejected() {
        // Given — 미선언(= SQL 기대) 후속 턴은 gold 를 요구한다. gold 없이 등록 시도.
        Long universeId = newUniverse();
        EvalCaseRequest c = baseCase();
        c.setFollowUpTurns(List.of(new FollowUpTurn("작년 12월 반품 건", null)));

        // When / Then
        assertThatThrownBy(() ->
                evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(c))))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void addCase_errorOutcomeTypeDeclared_isRejected() {
        // Given — ERROR 는 실제(actual) 전용이라 기대로 선언할 수 없다.
        Long universeId = newUniverse();
        EvalCaseRequest c = baseCase();
        c.setFollowUpTurns(List.of(new FollowUpTurn("아무거나", null, OutcomeType.ERROR)));

        // When / Then
        assertThatThrownBy(() ->
                evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(c))))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void storedFollowUpTurnsJson_withMissingAndUnknownKeys_restores() {
        // refactor-safety — 지금 필드 일부가 없고 지금은 없는 키("rubric")를 가진 옛 JSON 이 그대로 복원되어야 한다.
        // strict 파싱으로 붙으면 기존 케이스가 통째로 단일 턴으로 조용히 강등된다.
        Long universeId = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(baseCase())));
        String caseId = String.valueOf(onlyItem(universeId).getId());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, caseId, EvalCrudService.FIELD_FOLLOW_UP_TURNS,
                "[{\"question\":\"합계는?\",\"goldSql\":\"SELECT SUM(bal) FROM t\","
                        + "\"rubric\":[{\"aliases\":[\"합계\"],\"polarity\":\"MUST\"}]}]");

        List<FollowUpTurn> restored = onlyItem(universeId).getFollowUpTurns();
        assertThat(restored).hasSize(1);
        assertThat(restored.get(0).getQuestion()).isEqualTo("합계는?");
        assertThat(restored.get(0).getOutcomeType()).isNull();          // 미선언 유지
        assertThat(restored.get(0).effectiveOutcomeType()).isEqualTo(OutcomeType.PRODUCES_SQL);
    }

    @Test
    void storedRemovedOutcomeKinds_readAsUndeclared_andKeepTheirTurns() {
        // 무데이터·SQL 없는 직접답변 종류는 더 없지만 저장된 케이스 JSON 에는 그 이름이 남아 있다 — changeset 이
        // 닿지 않는 text_store 조각이다. 읽기가 그 이름에 터지면 케이스가 통째로 단일 턴으로 강등되고, gold 없는
        // 턴을 떨구면 대화가 조용히 짧아진다.
        Long universeId = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(baseCase())));
        String caseId = String.valueOf(onlyItem(universeId).getId());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, caseId, EvalCrudService.FIELD_FOLLOW_UP_TURNS,
                "[{\"question\":\"작년 12월 반품 건\",\"goldSql\":\"SELECT 1\",\"outcomeType\":\"NO_DATA\"},"
                        + "{\"question\":\"휴가 규정\",\"outcomeType\":\"GROUNDED_IN_NOTE\"},"
                        + "{\"question\":\"SQL 이 뭐야?\",\"outcomeType\":\"UNGROUNDED\"},"
                        + "{\"question\":\"규정 원문\",\"outcomeType\":\"EXTERNAL_KNOWLEDGE\"}]");
        storeTurn0OutcomeType(caseId, "NO_DATA");

        EvalCaseItem item = onlyItem(universeId);
        assertThat(item.getOutcomeType()).isNull();
        assertThat(item.getFollowUpTurns()).hasSize(4)
                .allSatisfy(t -> assertThat(t.getOutcomeType()).isNull());
        assertThat(item.getFollowUpTurns().get(0).getGoldSql()).isEqualTo("SELECT 1");
    }

    @Test
    void storedUndeclarableErrorKind_readsAsUndeclared() {
        // ERROR 는 실제 전용이라 저작 검증이 막지만, Semantic Layer 파일 import 는 저장 JSON 을 그대로 쓴다. 선언으로
        // 읽히면 편집 저장이 그 턴에 막히고, 채점은 gold 없는 ERROR 기대로 실행 실패를 통과시킨다.
        Long universeId = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(baseCase())));
        String caseId = String.valueOf(onlyItem(universeId).getId());
        textStoreService.write(TextStoreEntityType.EVAL_CASE, caseId, EvalCrudService.FIELD_FOLLOW_UP_TURNS,
                "[{\"question\":\"SQL 이 뭐야?\",\"outcomeType\":\"ERROR\"}]");
        storeTurn0OutcomeType(caseId, "ERROR");

        EvalCaseItem item = onlyItem(universeId);
        assertThat(item.getOutcomeType()).isNull();
        assertThat(item.getFollowUpTurns()).hasSize(1)
                .allSatisfy(t -> assertThat(t.getOutcomeType()).isNull());
    }

    @Test
    void trajectoryDeclaration_roundTripsForTurn0AndFollowUp() {
        // Trajectory 선언은 무테이블 JSON 에 산다 — turn-0 은 케이스 필드,
        // 후속 턴은 턴 객체 필드. 왕복이 깨지면 편집 모달이 선언을 잃고 케이스가 판정을 잃는다.
        Long universeId = newUniverse();
        EvalCaseRequest c = baseCase();
        c.setTrajectory(new TrajectoryExpectation(
                List.of(new ExpectedCall("GetTableSchema", List.of(
                        new ArgumentExpectation(List.of("주문", "order"),
                                ArgumentExpectation.Polarity.MUST_CONTAIN)))),
                List.of(new ExpectedCall("SendEmail"))));
        FollowUpTurn turn = new FollowUpTurn("합계는?", "SELECT SUM(bal) FROM t");
        turn.setTrajectory(new TrajectoryExpectation(List.of(new ExpectedCall("ExecuteSql")), null));
        c.setFollowUpTurns(List.of(turn));

        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(c)));

        EvalCaseItem item = onlyItem(universeId);
        TrajectoryExpectation t0 = item.getTrajectory();
        assertThat(t0.expectedCallsOrEmpty()).hasSize(1);
        assertThat(t0.expectedCallsOrEmpty().get(0).getTool()).isEqualTo("GetTableSchema");
        assertThat(t0.expectedCallsOrEmpty().get(0).getArguments().get(0).getAliases())
                .containsExactly("주문", "order");
        assertThat(t0.prohibitedCallsOrEmpty()).extracting(ExpectedCall::getTool)
                .containsExactly("SendEmail");
        assertThat(item.getFollowUpTurns().get(0).getTrajectory().expectedCallsOrEmpty())
                .extracting(ExpectedCall::getTool).containsExactly("ExecuteSql");
    }

    @Test
    void trajectoryDeclaration_withoutToolName_isRejectedAtAuthoring() {
        // 판정기는 손상 선언을 조용히 스킵한다 — 저작에서 막지 않으면 케이스가 판정을 잃고도 초록이다.
        Long universeId = newUniverse();
        EvalCaseRequest c = baseCase();
        c.setTrajectory(new TrajectoryExpectation(List.of(new ExpectedCall("  ")), null));

        assertThatThrownBy(() -> evalCrudService.addEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(c))))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void argumentExpectation_withoutAliases_isRejectedAtAuthoring() {
        Long universeId = newUniverse();
        EvalCaseRequest c = baseCase();
        c.setTrajectory(new TrajectoryExpectation(
                List.of(new ExpectedCall("ExecuteSql", List.of(
                        new ArgumentExpectation(List.of("  "), ArgumentExpectation.Polarity.MUST_CONTAIN)))),
                null));

        assertThatThrownBy(() -> evalCrudService.addEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(c))))
                .isInstanceOf(BusinessException.class);
    }

    private EvalCaseRequest baseCase() {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion("5월 잔액은?");
        c.setGoldSql("SELECT bal FROM t");
        return c;
    }

    private void storeTurn0OutcomeType(String caseId, String stored) {
        EvalCase row = evalCaseRepository.findById(Integer.valueOf(caseId)).orElseThrow();
        row.setTurn0OutcomeType(stored);
        evalCaseRepository.saveAndFlush(row);
    }
}
