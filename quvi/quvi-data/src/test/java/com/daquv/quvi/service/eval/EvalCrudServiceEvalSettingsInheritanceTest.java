package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.AddEvalCasesRequest;
import com.daquv.quvi.dto.eval.EvalCaseRequest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse.EvalCaseItem;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.UniverseFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — <b>채점 설정의 미지정은 NULL 로 저장되고, 저장 경로는 그것을 기본값으로
 *          바꾸지 않는다.</b> NULL 은 "미입력"이 아니라 "전역 설정을 따름"이라는 값이라,
 *          저장 경로가 concrete 값을 박으면 그 케이스는 전역 변경에 영영 반응하지 않는다.
 *
 *          <p>incident 겸용 — 2026-06-30 (PR #817) 에 add/update 경로가 null 을 true/true/true/0.01 로
 *          보정하도록 바뀌어, 그 뒤 만들어진 모든 케이스에서 결과비교 4항목의 전역 폴백이 죽었다.
 *          성능 임계값 3항목은 그때도 NULL 저장을 유지해 폴백이 살아 있었고 — 이 테스트는 7항목이
 *          같은 규칙을 따르는 것을 잠근다.
 *
 * Rule: TI-I38, TI-I61
 */
public class EvalCrudServiceEvalSettingsInheritanceTest extends BaseIntegrationTest {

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
    private EvalCaseToolLimitRepository toolLimitRepository;

    private Long newUniverse() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        return UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
    }

    private EvalCaseItem onlyItem(Long universeId) {
        List<EvalCaseItem> items = evalCrudService.getEvalCases(universeId, branch(universeId)).get(0).getTests();
        assertThat(items).hasSize(1);
        return items.get(0);
    }

    private static EvalCaseRequest caseOf(String question) {
        EvalCaseRequest c = new EvalCaseRequest();
        c.setInputQuestion(question);
        c.setGoldSql("SELECT 1");
        return c;
    }

    private static void assertAllInherited(EvalCaseItem item) {
        assertThat(item.getIgnoreRowOrder()).isNull();
        assertThat(item.getIgnoreColumnOrder()).isNull();
        assertThat(item.getAllowExtraColumn()).isNull();
        assertThat(item.getTolerance()).isNull();
        assertThat(item.getMaxNl2sqlTimeMs()).isNull();
        assertThat(item.getMaxSqlExecTimeMs()).isNull();
        assertThat(item.getMaxTotalToolCalls()).isNull();
    }

    @Test
    void addCase_unspecifiedEvalSettings_persistedAsNull() {
        // Given — 웹 모달의 "전역 따름" 또는 옵션 열이 없는 엑셀 반입이 보내는 모양(전 항목 미지정)
        Long universeId = newUniverse();

        // When
        evalCrudService.addEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(caseOf("q-inherit"))));

        // Then — 7항목 모두 NULL(= 실행 시점에 전역 폴백)
        assertAllInherited(onlyItem(universeId));
    }

    @Test
    void addCase_explicitEvalSettings_persistedAsGiven() {
        // Given — 이 케이스만의 예외로 직접 지정한 값
        Long universeId = newUniverse();
        EvalCaseRequest c = caseOf("q-explicit");
        c.setIgnoreRowOrder(false);
        c.setIgnoreColumnOrder(false);
        c.setAllowExtraColumn(false);
        c.setTolerance(0.5);

        // When
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(c)));

        // Then — 지정값 그대로. 전역이 바뀌어도 이 케이스는 따라가지 않는다.
        EvalCaseItem item = onlyItem(universeId);
        assertThat(item.getIgnoreRowOrder()).isFalse();
        assertThat(item.getIgnoreColumnOrder()).isFalse();
        assertThat(item.getAllowExtraColumn()).isFalse();
        assertThat(item.getTolerance()).isEqualTo(0.5);
    }

    @Test
    void updateCase_clearingEvalSettings_persistedAsNull() {
        // Given — 직접 지정으로 저장돼 있던 케이스
        Long universeId = newUniverse();
        EvalCaseRequest c = caseOf("q-clear");
        c.setIgnoreRowOrder(false);
        c.setTolerance(0.5);
        c.setMaxTotalToolCalls(3);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(c)));
        Integer evalCaseId = onlyItem(universeId).getId();

        // When — 모달에서 전 항목을 "전역 따름"으로 되돌려 저장
        evalCrudService.updateEvalCase(evalCaseId, caseOf("q-clear"));

        // Then — 되돌리기가 실제로 NULL 로 남는다(기본값으로 승격되지 않는다)
        assertAllInherited(onlyItem(universeId));
    }

    @Test
    void resetEvalSettings_selectedOnly_leavesOtherCasesAndDeclarationsAlone() {
        // Given — 같은 Universe 에 값이 박힌 케이스 둘. 하나는 conditionCols·toolLimits 도 들고 있다.
        Long universeId = newUniverse();
        EvalCaseRequest target = caseOf("q-target");
        target.setIgnoreRowOrder(false);
        target.setTolerance(0.5);
        target.setMaxNl2sqlTimeMs(1000L);
        target.setConditionCols(List.of(0, 1));
        target.setToolLimits(List.of(new EvalCaseRequest.ToolLimit("ExecuteSql", 2)));
        EvalCaseRequest bystander = caseOf("q-bystander");
        bystander.setIgnoreRowOrder(false);
        bystander.setTolerance(0.5);
        evalCrudService.addEvalCases(
                new AddEvalCasesRequest(universeId, branch(universeId), List.of(target, bystander)));
        List<EvalCaseItem> before = evalCrudService.getEvalCases(universeId, branch(universeId)).get(0).getTests();
        Integer targetId = before.stream()
                .filter(i -> "q-target".equals(i.getInputQuestion())).findFirst().orElseThrow().getId();

        // When — 지목한 한 건만 초기화
        int reset = evalCrudService.resetEvalSettings(universeId, branch(universeId), Set.of(targetId));

        // Then
        assertThat(reset).isEqualTo(1);
        List<EvalCaseItem> after = evalCrudService.getEvalCases(universeId, branch(universeId)).get(0).getTests();
        EvalCaseItem resetItem = after.stream()
                .filter(i -> "q-target".equals(i.getInputQuestion())).findFirst().orElseThrow();
        EvalCaseItem untouched = after.stream()
                .filter(i -> "q-bystander".equals(i.getInputQuestion())).findFirst().orElseThrow();

        assertAllInherited(resetItem);
        // 초기화 대상은 채점 설정 7항목뿐 — 선언(conditionCols·toolLimits)은 전역 폴백이 없어 건드리면
        // 그대로 사라진다.
        assertThat(resetItem.getConditionCols()).containsExactly(0, 1);
        // tool 한도는 자식 행으로 읽는다 — 부모의 @OneToMany 는 이 한 트랜잭션 안에서 add 가 자식
        // repository 로 직접 쓴 행을 보지 못한다(같은 영속성 컨텍스트의 빈 컬렉션이 그대로 돌아온다).
        assertThat(toolLimitRepository.findByEvalCaseId(targetId)).hasSize(1);

        assertThat(untouched.getIgnoreRowOrder()).isFalse();
        assertThat(untouched.getTolerance()).isEqualTo(0.5);
    }

    @Test
    void resetEvalSettings_doesNotReachOtherUniverses() {
        // Given — 다른 Universe 의 케이스. id 가 섞여 들어와도 건드리면 안 된다.
        Long mine = newUniverse();
        Long theirs = newUniverse();
        EvalCaseRequest ours = caseOf("q-ours");
        ours.setTolerance(0.5);
        EvalCaseRequest foreign = caseOf("q-theirs");
        foreign.setTolerance(0.5);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(mine, branch(mine), List.of(ours)));
        evalCrudService.addEvalCases(new AddEvalCasesRequest(theirs, branch(theirs), List.of(foreign)));
        Integer foreignId = onlyItem(theirs).getId();

        // When — 남의 Universe 의 id 를 실어 전체가 아닌 지목 초기화를 시도
        int reset = evalCrudService.resetEvalSettings(mine, branch(mine), Set.of(foreignId));

        // Then — 아무것도 안 지워진다
        assertThat(reset).isZero();
        assertThat(onlyItem(theirs).getTolerance()).isEqualTo(0.5);
        assertThat(onlyItem(mine).getTolerance()).isEqualTo(0.5);
    }

    @Test
    void resetEvalSettings_noEvalCaseIds_coversWholeUniverse() {
        // Given
        Long universeId = newUniverse();
        EvalCaseRequest a = caseOf("q-a");
        a.setTolerance(0.5);
        EvalCaseRequest b = caseOf("q-b");
        b.setMaxTotalToolCalls(7);
        evalCrudService.addEvalCases(new AddEvalCasesRequest(universeId, branch(universeId), List.of(a, b)));

        // When — 대상 미지정 = 그 Universe 전체
        int reset = evalCrudService.resetEvalSettings(universeId, branch(universeId), null);

        // Then
        assertThat(reset).isEqualTo(2);
        evalCrudService.getEvalCases(universeId, branch(universeId)).get(0).getTests()
                .forEach(EvalCrudServiceEvalSettingsInheritanceTest::assertAllInherited);
    }
}
