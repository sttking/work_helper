package com.daquv.quvi.service.eval;

import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.fixture.EvalCaseVersionFixtures;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.eval.EvalCaseListResponse;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalCaseToolLimit;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.fixture.ConnectionFixtures;
import com.daquv.quvi.fixture.UniverseFixtures;
import com.daquv.quvi.repository.DbSourceRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalCaseToolLimitRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UniverseSourceRepository;
import com.daquv.quvi.service.TextStoreService;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Purpose: property — GET /api/eval/sql (getEvalCases) 의 DB 쿼리 수는 테스트 수 N 과 무관한 상수다.
 *
 *          <p>incident 2026-10-02: toItem 이 테스트마다 LAZY toolLimits 를 건드려
 *          587건 목록에서 591쿼리·매번 2.4초. web-quvi 가 목록 진입·페이지 이동·검색·내보내기마다
 *          전체를 다시 받아 가므로 그때마다 발생 — 실행 경로(findAllByIdInWithToolLimits)는 무관.
 */
public class EvalCrudServiceGetEvalCasesQueryCountTest extends BaseIntegrationTest {

    @Autowired private SlVersionService evalCaseSlVersionService;
    private EvalCaseVersionFixtures.Branches evalCaseBranches;

    /** Eval Case 는 Branch 에만 쓸 수 있다 — Universe 마다 Branch 하나에 쓰고 그 Branch 를 읽는다. */
    private Long branch(Long universeId) {
        if (evalCaseBranches == null) {
            evalCaseBranches = new EvalCaseVersionFixtures.Branches(evalCaseSlVersionService);
        }
        return evalCaseBranches.of(universeId);
    }

    // getEvalCases 가 읽는 text_store 필드 — toItem 인자 순서와 같다
    private static final List<String> LIST_FIELDS = List.of("goldSql", "inputQuestion", "description",
            "followUpTurns", EvalCrudService.FIELD_ALT_GOLD_SQLS, EvalCrudService.FIELD_TURN0_TRAJECTORY);

    @Autowired
    private EvalCrudService evalCrudService;
    @Autowired
    private EvalCaseRepository evalCaseRepository;
    @Autowired
    private EvalCaseToolLimitRepository toolLimitRepository;
    @Autowired
    private TextStoreService textStoreService;
    @Autowired
    private DbSourceRepository dbConnectionRepository;
    @Autowired
    private UniverseRepository universeRepository;
    @Autowired
    private UniverseSourceRepository universeSourceRepository;
    @Autowired
    private EntityManager entityManager;

    @Test
    public void getEvalCases_queryCountIndependentOfTestCount() {
        Long smallUniverse = newUniverse();
        Long largeUniverse = newUniverse();
        seed(smallUniverse, 3);
        seed(largeUniverse, 30);
        entityManager.flush();

        long small = countStatements(smallUniverse);
        long large = countStatements(largeUniverse);

        assertThat(large).isEqualTo(small);
        // test 목록(fetch join) 1 + text_store batch 1 + Universe 설정 조립 — 여유를 두되 N 에 비례하면 반드시 넘는다
        assertThat(large).isLessThanOrEqualTo(6);
    }

    @Test
    public void getEvalCases_mixedToolLimits_sameResultAsLazyPath() {
        Long universeId = newUniverse();
        List<Integer> ids = seed(universeId, 12);
        seed(newUniverse(), 2); // 다른 Universe — 섞여 들어오면 안 된다
        entityManager.flush();
        entityManager.clear();

        List<EvalCaseListResponse> responses = evalCrudService.getEvalCases(universeId, branch(universeId));
        assertThat(responses).hasSize(1);
        List<EvalCaseListResponse.EvalCaseItem> actual = responses.get(0).getTests();

        // 개수(join 으로 인한 중복 없음)·id 오름차순
        assertThat(actual).extracting(EvalCaseListResponse.EvalCaseItem::getId).containsExactlyElementsOf(ids);

        // toolLimits 0개 / 1개 / 여러 개
        assertThat(actual.get(0).getToolLimits()).isEmpty();
        assertThat(actual.get(1).getToolLimits())
                .extracting("toolName", "maxCount")
                .containsExactly(tuple("ExecuteSql", 2));
        assertThat(actual.get(2).getToolLimits())
                .extracting("toolName", "maxCount")
                .containsExactlyInAnyOrder(tuple("ExecuteSql", 3), tuple("SearchSchema", 4), tuple("GetSample", 5));

        // 변경 전 경로(findByVersionIdOrderByIdAsc + LAZY toolLimits)와 항목별로 동일
        entityManager.clear();
        List<EvalCaseListResponse.EvalCaseItem> expected = legacyItems(universeId);
        assertThat(actual)
                .usingRecursiveComparison()
                .ignoringCollectionOrderInFields("toolLimits")
                .isEqualTo(expected);
    }

    private Long newUniverse() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        return UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
    }

    /** id 순으로 i%3 == 0/1/2 → toolLimits 0개/1개/3개. goldSql·inputQuestion 도 채운다. */
    private List<Integer> seed(Long universeId, int n) {
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            EvalCase t = evalCaseRepository.save(EvalCase.builder()
                    .universeId(universeId)
                    .versionId(branch(universeId))
                    .displayNo(i + 1)
                    .ignoreRowOrder(i % 2 == 0)
                    .tolerance(0.01)
                    .build());
            ids.add(t.getId());
            int limits = i % 3 == 0 ? 0 : i % 3 == 1 ? 1 : 3;
            List<EvalCaseToolLimit> rows = new ArrayList<>();
            if (limits >= 1) rows.add(limit(t.getId(), "ExecuteSql", limits == 1 ? 2 : 3));
            if (limits >= 3) {
                rows.add(limit(t.getId(), "SearchSchema", 4));
                rows.add(limit(t.getId(), "GetSample", 5));
            }
            toolLimitRepository.saveAll(rows);
            textStoreService.writeBatchFields(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()),
                    Map.of("goldSql", "SELECT " + i, "inputQuestion", "q" + i));
        }
        return ids;
    }

    private static EvalCaseToolLimit limit(Integer evalCaseId, String toolName, int maxCount) {
        return EvalCaseToolLimit.builder().evalCaseId(evalCaseId).toolName(toolName).maxCount(maxCount).build();
    }

    private long countStatements(Long universeId) {
        entityManager.clear();
        // SessionFactory 의 Statistics 는 같은 컨텍스트에서 도는 @Scheduled tick 의 문장까지 센다 —
        // 이 테스트 트랜잭션의 세션이 낸 문장만 센다.
        PreparedStatementCounter counter = new PreparedStatementCounter();
        entityManager.unwrap(Session.class).addEventListeners(counter);
        List<EvalCaseListResponse> responses = evalCrudService.getEvalCases(universeId, branch(universeId));
        long count = counter.count;
        // 결과를 실제로 다 읽었는지 — toolLimits 를 안 건드려 상수가 나온 게 아님을 보장
        assertThat(responses.get(0).getTests())
                .flatExtracting(EvalCaseListResponse.EvalCaseItem::getToolLimits)
                .isNotEmpty();
        return count;
    }

    /** 변경 전 getEvalCases 와 같은 경로: findByVersionIdOrderByIdAsc → LAZY toolLimits → toItem. */
    private List<EvalCaseListResponse.EvalCaseItem> legacyItems(Long universeId) {
        EvalCrudService target = AopTestUtils.getTargetObject(evalCrudService);
        List<EvalCase> tests = evalCaseRepository.findByVersionIdOrderByIdAsc(branch(universeId));
        List<String> evalCaseIds = tests.stream().map(t -> String.valueOf(t.getId())).collect(Collectors.toList());
        Map<String, Map<String, String>> textMap = textStoreService.readBatchMultiField(
                TextStoreEntityType.EVAL_CASE, evalCaseIds, LIST_FIELDS);
        return tests.stream()
                .map(t -> {
                    Map<String, String> f = textMap.getOrDefault(String.valueOf(t.getId()), Collections.emptyMap());
                    Object[] args = new Object[1 + LIST_FIELDS.size()];
                    args[0] = t;
                    for (int i = 0; i < LIST_FIELDS.size(); i++) {
                        args[i + 1] = f.get(LIST_FIELDS.get(i));
                    }
                    return ReflectionTestUtils.<EvalCaseListResponse.EvalCaseItem>invokeMethod(target, "toItem", args);
                })
                .collect(Collectors.toList());
    }

    // 세션에서 떼는 API 가 없어 세션이 끝날 때까지 남는다 — 측정 직후 값을 읽어 둔다.
    private static final class PreparedStatementCounter implements SessionEventListener {
        private long count;

        @Override
        public void jdbcPrepareStatementStart() {
            count++;
        }
    }
}
