package com.daquv.quvi.service.eval;

import com.daquv.quvi.BaseIntegrationTest;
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
import com.daquv.quvi.service.sl.SlVersionService;
import jakarta.persistence.EntityManager;
import org.hibernate.Session;
import org.hibernate.SessionEventListener;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — Eval Case 를 다른 version 으로 복사하는 문장 수는 케이스당 sequence 한 번 외에는 N 에 따라 늘지
 * 않는다(행·text·tool limit 은 batch INSERT 로 나가고, tool limit 마다 존재 확인 SELECT 를 보내지 않는다). 한 version 의
 * Eval Case 삭제는 IN 청크 수만큼의 문장이라 N 과 무관하다.
 */
class EvalCaseVersionCopyStatementCountTest extends BaseIntegrationTest {

    private static final int SMALL = 3;
    private static final int LARGE = 30;
    // jdbc batch 경계(50)를 넘는 만큼 — 케이스당 tool limit 2·text 3 이라 LARGE 에서 batch 가 몇 개 더 생긴다
    private static final int BATCH_SLACK = 4;

    @Autowired private EvalCaseVersionService evalCaseVersionService;
    @Autowired private SlVersionService versionService;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private EvalCaseToolLimitRepository toolLimitRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private EntityManager entityManager;

    @Test
    void copyGrowsOnlyBySequenceCallsPerCase() {
        long small = countCopy(SMALL);
        long large = countCopy(LARGE);

        // allocationSize=1 이라 케이스마다 sequence 한 번은 남는다 — 그 밖의 증가는 batch 경계뿐이어야 한다.
        // tool limit 마다 SELECT 가 나가면 2×(LARGE−SMALL) 만큼 더 는다.
        assertThat(large - small).isLessThanOrEqualTo((LARGE - SMALL) + BATCH_SLACK);
    }

    @Test
    void deletingAVersionsCasesDoesNotGrowWithCaseCount() {
        long small = countDelete(SMALL);
        long large = countDelete(LARGE);

        assertThat(large).isEqualTo(small);
    }

    private long countCopy(int n) {
        Long universeId = newUniverse();
        Long from = seededBranch(universeId, n);
        Long to = versionService.createBranchForUniverse(universeId, "to-" + n, "copy target", "tester").getVersionId();
        entityManager.flush();
        entityManager.clear();

        PreparedStatementCounter counter = startCounting();
        int copied = evalCaseVersionService.copyToVersion(from, to);
        entityManager.flush();
        long count = counter.count;

        assertThat(copied).isEqualTo(n);
        List<Integer> copyIds = evalCaseRepository.findIdsByVersionId(to);
        assertThat(toolLimitRepository.findAll().stream().filter(l -> copyIds.contains(l.getEvalCaseId())))
                .as("사본마다 tool limit 2개")
                .hasSize(2 * n);
        return count;
    }

    private long countDelete(int n) {
        Long universeId = newUniverse();
        Long version = seededBranch(universeId, n);
        entityManager.flush();
        entityManager.clear();

        PreparedStatementCounter counter = startCounting();
        evalCaseVersionService.deleteByVersion(version);
        entityManager.flush();
        long count = counter.count;

        assertThat(evalCaseRepository.findIdsByVersionId(version)).isEmpty();
        return count;
    }

    // SessionFactory 의 Statistics 는 같은 컨텍스트에서 도는 @Scheduled tick 의 문장까지 센다 —
    // 이 테스트 트랜잭션의 세션이 낸 문장만 센다.
    private PreparedStatementCounter startCounting() {
        PreparedStatementCounter counter = new PreparedStatementCounter();
        entityManager.unwrap(Session.class).addEventListeners(counter);
        return counter;
    }

    private Long newUniverse() {
        DbSource saved = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        return UniverseFixtures.holding(universeRepository, universeSourceRepository, saved);
    }

    /** n 개 케이스 — 각각 text 3 필드와 tool limit 2개를 든 Branch. */
    private Long seededBranch(Long universeId, int n) {
        if (versionService.findMainVersionForUniverse(universeId).isEmpty()) {
            versionService.createVersionForUniverse(universeId, "init");
        }
        Long versionId = versionService.createBranchForUniverse(universeId, "from-" + n, "seed", "tester")
                .getVersionId();
        for (int i = 0; i < n; i++) {
            EvalCase t = evalCaseRepository.save(EvalCase.builder()
                    .universeId(universeId)
                    .versionId(versionId)
                    .caseKey(EvalCaseVersionService.newCaseKey())
                    .displayNo(i + 1)
                    .build());
            toolLimitRepository.saveAll(List.of(
                    EvalCaseToolLimit.builder().evalCaseId(t.getId()).toolName("ExecuteSql").maxCount(2).build(),
                    EvalCaseToolLimit.builder().evalCaseId(t.getId()).toolName("SearchSchema").maxCount(3).build()));
            textStoreService.writeBatchFields(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), Map.of(
                    EvalCrudService.FIELD_INPUT_QUESTION, "q" + i,
                    EvalCrudService.FIELD_GOLD_SQL, "SELECT " + i,
                    EvalCrudService.FIELD_DESCRIPTION, "d" + i));
        }
        return versionId;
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
