package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.UniverseFixtures;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: invariant — 삭제 시 display_no 는 자동으로 dense 재배치된다.
 *          중간 케이스를 삭제하면 그 connection 의 display_no 가 그 즉시 1..N dense 로 당겨 채워지며
 *          (빈 칸 없음), raw id·순서는 보존된다. 실제 H2 + (db_connection_id, display_no)
 *          unique 제약 위에서 2-pass renumber 가 transient 충돌 없이 동작함을 잠근다.
 *
 * Rule: TI-C5, TI-I18, TI-I19, TI-I20
 */
public class EvalCrudServiceDisplayNoCompactionTest extends BaseIntegrationTest {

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

    private Long newUniverse() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        return UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
    }

    private AddEvalCasesResponse addCases(Long universeId, String... questions) {
        List<EvalCaseRequest> cases = Arrays.stream(questions)
                .map(q -> {
                    EvalCaseRequest c = new EvalCaseRequest();
                    c.setInputQuestion(q);
                    c.setGoldSql("SELECT 1 -- " + q);
                    return c;
                })
                .collect(Collectors.toList());
        return evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), cases));
    }

    private List<EvalCaseItem> items(Long universeId) {
        return evalCrudService.getEvalCases(universeId, branch(universeId)).get(0).getTests();
    }

    @Test
    void deleteMiddleCase_remainingDisplayNosCompactedDense() {
        // Given — q1..q5 → display_no 1..5 (append-only)
        Long universeId = newUniverse();
        addCases(universeId, "q1", "q2", "q3", "q4", "q5");
        List<EvalCaseItem> before = items(universeId);
        assertThat(before).extracting(EvalCaseItem::getDisplayNo)
                .containsExactly(1, 2, 3, 4, 5);
        // 삭제 후 raw id 불변 확인용으로 살아남을 케이스의 id 를 미리 기록
        Map<String, Integer> idByQuestion = before.stream()
                .collect(Collectors.toMap(EvalCaseItem::getInputQuestion, EvalCaseItem::getId));
        Integer middleId = before.stream()
                .filter(i -> i.getDisplayNo() == 3).findFirst().orElseThrow().getId();

        // When — 가운데(3번) 케이스 삭제
        evalCrudService.deleteEvalCases(Set.of(middleId));

        // Then — 남은 4건이 1..4 dense, 순서 보존, 빈 칸 없음
        List<EvalCaseItem> after = items(universeId);
        assertThat(after).extracting(EvalCaseItem::getInputQuestion)
                .containsExactly("q1", "q2", "q4", "q5");
        assertThat(after).extracting(EvalCaseItem::getDisplayNo)
                .containsExactly(1, 2, 3, 4);
        // raw id 는 재배치와 무관하게 그대로 (display_no 만 alias 로 당겨짐)
        assertThat(after).allSatisfy(i ->
                assertThat(i.getId()).isEqualTo(idByQuestion.get(i.getInputQuestion())));
    }

    @Test
    void deleteMultipleCases_remainingDisplayNosCompactedDense() {
        // Given
        Long universeId = newUniverse();
        addCases(universeId, "a", "b", "c", "d", "e", "f");
        List<EvalCaseItem> before = items(universeId);
        Set<Integer> toDelete = before.stream()
                .filter(i -> Set.of(2, 4).contains(i.getDisplayNo()))  // b, d 삭제
                .map(EvalCaseItem::getId)
                .collect(Collectors.toSet());

        // When
        evalCrudService.deleteEvalCases(toDelete);

        // Then — a,c,e,f → 1..4 dense
        List<EvalCaseItem> after = items(universeId);
        assertThat(after).extracting(EvalCaseItem::getInputQuestion)
                .containsExactly("a", "c", "e", "f");
        assertThat(after).extracting(EvalCaseItem::getDisplayNo)
                .containsExactly(1, 2, 3, 4);
    }

    @Test
    void deleteLastCase_remainingUnchanged() {
        // Given — 맨 끝 삭제는 빈 칸을 만들지 않으므로 앞 번호 그대로 (dense 유지)
        Long universeId = newUniverse();
        addCases(universeId, "x", "y", "z");
        Integer lastId = items(universeId).stream()
                .filter(i -> i.getDisplayNo() == 3).findFirst().orElseThrow().getId();

        // When
        evalCrudService.deleteEvalCases(Set.of(lastId));

        // Then
        List<EvalCaseItem> after = items(universeId);
        assertThat(after).extracting(EvalCaseItem::getDisplayNo).containsExactly(1, 2);
        assertThat(after).extracting(EvalCaseItem::getInputQuestion).containsExactly("x", "y");
    }

    @Test
    void addAfterDelete_appendsAtDenseTail() {
        // Given — 삭제로 dense 재배치된 뒤 새 케이스는 max+1 (=빈 칸 없이 끝에) 부여
        Long universeId = newUniverse();
        addCases(universeId, "q1", "q2", "q3");
        Integer midId = items(universeId).stream()
                .filter(i -> i.getDisplayNo() == 2).findFirst().orElseThrow().getId();
        evalCrudService.deleteEvalCases(Set.of(midId));  // → q1=1, q3=2

        // When
        addCases(universeId, "q4");

        // Then — 새 케이스는 3번
        List<EvalCaseItem> after = items(universeId);
        assertThat(after).extracting(EvalCaseItem::getInputQuestion)
                .containsExactly("q1", "q3", "q4");
        assertThat(after).extracting(EvalCaseItem::getDisplayNo)
                .containsExactly(1, 2, 3);
    }

    @Test
    void addAfterDelete_responseNamesTheAddedCaseByIdAndDisplayNo() {
        // 화면은 이 응답으로 방금 만든 케이스의 페이지로 간다 — 건수로 짐작하면 삭제 뒤에 남의 케이스를 가리킨다.
        Long universeId = newUniverse();
        addCases(universeId, "q1", "q2", "q3");
        Integer firstId = items(universeId).stream()
                .filter(i -> i.getDisplayNo() == 1).findFirst().orElseThrow().getId();
        evalCrudService.deleteEvalCases(Set.of(firstId));  // → q2=1, q3=2

        AddEvalCasesResponse response = addCases(universeId, "q4");

        EvalCaseItem q4 = items(universeId).stream()
                .filter(i -> i.getInputQuestion().equals("q4")).findFirst().orElseThrow();
        assertThat(response.getAddedCases())
                .extracting(AddEvalCasesResponse.AddedCase::getId, AddEvalCasesResponse.AddedCase::getDisplayNo)
                .containsExactly(tuple(q4.getId(), 3));
    }
}
