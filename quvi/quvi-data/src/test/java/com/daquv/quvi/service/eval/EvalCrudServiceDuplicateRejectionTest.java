package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.exception.RejectedRowsException;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.UniverseFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — register 는 (universeId, inputQuestion) 중복을 거부한다 —
 *          같은 DB connection 에 같은 질문의 gold SQL 케이스가 이미 있으면 register 를 reject 한다. 한 질문 = 한 정답을 강제해 test 분포의 정합을 지킨다. dedup 키 scope 단위
 *          (per-connection)는 anchor 결정 종속 — 이 테스트는 현재 anchor(단일 DbSource)
 *          기준의 per-connection 거부를 잠근다.
 *          편집도 질문을 같은 version 의 다른 케이스 질문으로 바꾸면 거부한다 — 화면과 Suggestion 카드가 같다.
 *          운영자 반입이 같은 질문 덮어쓰기를 켜면 거부 대신 그 케이스를 고친다 — 그래도 한 질문에
 *          케이스는 하나이고, 번호(그리고 그 id 에 달린 실행 이력)는 그대로다.
 *
 * Rule: TI-I39, TI-I59
 */
public class EvalCrudServiceDuplicateRejectionTest extends BaseIntegrationTest {

    @Autowired private SlVersionService evalCaseSlVersionService;
    private EvalCaseVersionFixtures.Branches evalCaseBranches;

    /** Eval Case 는 Branch 에만 쓸 수 있다 — Universe 마다 Branch 하나에 쓰고 그 Branch 를 읽는다. */
    private Long branch(Long universeId) {
        if (evalCaseBranches == null) {
            evalCaseBranches = new EvalCaseVersionFixtures.Branches(evalCaseSlVersionService);
        }
        return evalCaseBranches.of(universeId);
    }

    @Autowired
    private EvalCrudService evalCrudService;

    @Autowired
    private DbSourceRepository dbConnectionRepository;

    @Autowired
    private UniverseRepository universeRepository;
    @Autowired
    private UniverseSourceRepository universeSourceRepository;

    @Autowired
    private EvalProfileService evalProfileService;

    private Long newUniverse() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        return UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
    }

    private EvalCaseRequest caseOf(String question) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql("SELECT 1 -- " + question);
        return c;
    }

    private List<EvalCaseItem> items(Long universeId) {
        return evalCrudService.getEvalCases(universeId, branch(universeId)).get(0).getTests();
    }

    @Test
    void register_duplicateQuestionOnSameConnection_rejected() {
        // Given — 한 connection 에 질문 "q" 의 gold 케이스가 이미 등록됨
        Long universeId = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q"))));

        // When — 같은 connection 에 같은 질문을 다시 register (중복 등록 시도)
        // Then — CONFLICT 로 거부되고, 두 번째 케이스는 삽입되지 않는다 (한 질문 = 한 정답)
        assertThatThrownBy(() -> evalCrudService.addEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q")))))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT));

        assertThat(items(universeId)).hasSize(1);
    }

    @Test
    void register_everyRowRejected_reasonsTravelPerRow() {
        // Given — "q" 가 이미 있다
        Long universeId = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q"))));
        EvalCaseRequest noGold = caseOf("q2");
        noGold.setGoldSql("");

        // When — 한 행은 중복, 한 행은 gold 없음으로 전부 거부된다
        // Then — 요약 한 줄만이 아니라 행마다 사유가 응답 data 로 함께 간다(화면이 행별로 보여 준다)
        assertThatThrownBy(() -> evalCrudService.addEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q"), noGold))))
                .isInstanceOfSatisfying(RejectedRowsException.class, ex -> {
                    assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(((AddEvalCasesResponse) ex.getData()).getDetails())
                            .extracting(AddEvalCasesResponse.ParsedRowResult::getIndex,
                                    AddEvalCasesResponse.ParsedRowResult::getErrorMessage)
                            .containsExactly(
                                    tuple(1, ExceptionMessage.DUPLICATE_EVAL_CASE.getMessage()),
                                    tuple(2, ExceptionMessage.EMPTY_GOLD_SQL.getMessage()));
                });
    }

    @Test
    void register_sameQuestionDifferentConnection_allowed() {
        // Given — dedup 키 scope 는 per-connection 이다 (미결 전까지의 anchor).
        //         connection A 에 "q" 등록
        Long universeA = newUniverse();
        Long universeB = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeA, branch(universeA), List.of(caseOf("q"))));

        // When — 다른 connection B 에 같은 질문 "q" 등록
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeB, branch(universeB), List.of(caseOf("q"))));

        // Then — 서로 다른 anchor 라 둘 다 정상 등록 (전역 중복이 아니라 connection-scoped)
        assertThat(items(universeA)).hasSize(1);
        assertThat(items(universeB)).hasSize(1);
    }

    @Test
    void register_duplicateWithinSameBatch_distinctInsertedDuplicateRejected() {
        // Given/When — 한 batch 안에 "q1" 이 두 번, "q2" 가 한 번
        Long universeId = newUniverse();
        AddEvalCasesResponse response = evalCrudService.addEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q1"), caseOf("q1"), caseOf("q2"))));

        // Then — 중복 "q1" 두 번째는 거부, 나머지(q1, q2)만 삽입 → connection 에는 2건
        assertThat(response.getAddedCount()).isEqualTo(2);
        long rejected = response.getDetails().stream()
                .filter(d -> d.getErrorMessage() != null)
                .count();
        assertThat(rejected).isEqualTo(1);
        assertThat(items(universeId)).hasSize(2);
    }

    /** 화면 편집도 Suggestion 카드 편집처럼 다른 케이스의 질문으로 바꾸는 것을 거부한다 — 받는 쪽이 경로에 따라 달라지지 않는다. */
    @Test
    void edit_renamingToAnotherCasesQuestion_rejected() {
        Long universeId = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId),
                List.of(caseOf("q1"), caseOf("q2"))));
        Integer q2 = items(universeId).stream().filter(i -> "q2".equals(i.getInputQuestion()))
                .findFirst().orElseThrow().getId();

        assertThatThrownBy(() -> evalCrudService.updateEvalCase(q2, caseOf(" q1 ")))
                .isInstanceOfSatisfying(BusinessException.class,
                        ex -> assertThat(ex.getHttpStatus()).isEqualTo(HttpStatus.CONFLICT));

        assertThat(items(universeId)).extracting(EvalCaseItem::getInputQuestion)
                .containsExactlyInAnyOrder("q1", "q2");
    }

    @Test
    void edit_keepingItsOwnQuestion_saved() {
        Long universeId = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q"))));
        Integer id = items(universeId).get(0).getId();
        EvalCaseRequest revised = caseOf("q");
        revised.setGoldSql("SELECT 2");

        evalCrudService.updateEvalCase(id, revised);

        assertThat(items(universeId)).singleElement()
                .satisfies(after -> assertThat(after.getGoldSql()).isEqualTo("SELECT 2"));
    }

    @Test
    void import_overwriteExisting_replacesSameCaseInPlace() {
        // Given — "q" 가 gold "SELECT 1 -- q" 로 등록돼 있다
        Long universeId = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q"))));
        EvalCaseItem before = items(universeId).get(0);

        // When — 같은 질문을 다른 gold 로, 덮어쓰기를 켜고 반입
        EvalCaseRequest revised = caseOf("q");
        revised.setGoldSql("SELECT 2");
        AddEvalCasesResponse response = evalCrudService.importEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(revised)), true);

        // Then — 새 케이스가 생기지 않고, 같은 id·번호의 gold 가 바뀐다
        assertThat(response.getAddedCount()).isZero();
        assertThat(response.getUpdatedCount()).isEqualTo(1);
        assertThat(items(universeId)).singleElement().satisfies(after -> {
            assertThat(after.getId()).isEqualTo(before.getId());
            assertThat(after.getDisplayNo()).isEqualTo(before.getDisplayNo());
            assertThat(after.getGoldSql()).isEqualTo("SELECT 2");
        });
    }

    /** 덮어쓴 행은 파일의 그 행이 된다 — 파일이 비워 둔 Eval Profile 은 비워진다(옛 Profile 로 계속 돌지 않는다). */
    @Test
    void import_overwriteExisting_emptiesAnEvalProfileTheFileLeftBlank() {
        Long universeId = newUniverse();
        evalProfileService.save(universeId, "branch_manager", Map.of("dept", "ops"));
        EvalCaseRequest withProfile = caseOf("q");
        withProfile.setEvalProfile("branch_manager");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(withProfile)));
        assertThat(items(universeId).get(0).getEvalProfile()).isEqualTo("branch_manager");

        evalCrudService.importEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q"))), true);

        assertThat(items(universeId)).singleElement()
                .satisfies(after -> assertThat(after.getEvalProfile()).isNullOrEmpty());
    }

    /** 파일이 비워 둔 Pass 단계도 비워진다 — 옛 단계로 계속 판정되지 않는다. 파일이 적은 단계는 그 단계가 된다. */
    @Test
    void import_overwriteExisting_takesThePassLevelTheFileCarries() {
        Long universeId = newUniverse();
        EvalCaseRequest withLevel = caseOf("q");
        withLevel.setPassLevel("low");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(withLevel)));
        assertThat(items(universeId).get(0).getPassLevel()).isEqualTo("low");

        EvalCaseRequest raised = caseOf("q");
        raised.setPassLevel("high");
        evalCrudService.importEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(raised)), true);
        assertThat(items(universeId)).singleElement()
                .satisfies(after -> assertThat(after.getPassLevel()).isEqualTo("high"));

        evalCrudService.importEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q"))), true);
        assertThat(items(universeId)).singleElement()
                .satisfies(after -> assertThat(after.getPassLevel()).isNull());
    }

    /** 파일이 적은 Eval 의 쪽은 그 쪽이 되고, 비워 둔 것은 자동으로 돌아간다 — 옛 손으로 정한 쪽이 남지 않는다. */
    @Test
    void import_overwriteExisting_takesTheEvalSplitTheFileCarries() {
        Long universeId = newUniverse();
        EvalCaseRequest heldOut = caseOf("q");
        heldOut.setEvalSplit("heldOut");
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(heldOut)));
        assertThat(items(universeId).get(0).getEvalSplit()).isEqualTo("heldOut");

        EvalCaseRequest train = caseOf("q");
        train.setEvalSplit("train");
        evalCrudService.importEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(train)), true);
        assertThat(items(universeId)).singleElement().satisfies(after -> {
            assertThat(after.getEvalSplit()).isEqualTo("train");
        });

        evalCrudService.importEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q"))), true);
        assertThat(items(universeId)).singleElement().satisfies(after -> {
            assertThat(after.getEvalSplit()).isNull();
            assertThat(after.getEffectiveEvalSplit()).as("Eval 도구를 켜지 않은 배포는 실제 쪽을 싣지 않는다").isNull();
        });
    }

    /** 시트에는 Starter Question 뽑기 칸이 없다 — 뽑기에서 뺀 Gold case 를 덮어써도 뽑기로 돌아오지 않는다. */
    @Test
    void import_overwriteExisting_keepsTheCaseOutOfTheStarterDraw() {
        Long universeId = newUniverse();
        EvalCaseRequest leftOut = caseOf("q");
        leftOut.setStarterDraw(Boolean.FALSE);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(leftOut)));

        evalCrudService.importEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q"))), true);

        assertThat(items(universeId)).singleElement()
                .satisfies(after -> assertThat(after.getStarterDraw()).isFalse());
    }

    @Test
    void import_overwriteExisting_addsNewQuestionsAlongside() {
        // Given — "q1" 이 등록돼 있다
        Long universeId = newUniverse();
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q1"))));

        // When — 기존 "q1"(앞뒤 공백만 다름)과 새 "q2" 를 덮어쓰기로 함께 반입
        AddEvalCasesResponse response = evalCrudService.importEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf(" q1 "), caseOf("q2"))), true);

        // Then — q1 은 고쳐지고 q2 만 새로 붙는다
        assertThat(response.getAddedCount()).isEqualTo(1);
        assertThat(response.getUpdatedCount()).isEqualTo(1);
        assertThat(items(universeId)).extracting(EvalCaseItem::getInputQuestion)
                .containsExactlyInAnyOrder("q1", "q2");
    }
}
