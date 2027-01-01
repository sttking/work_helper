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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Branch 를 만들면 원본 version 의 Eval Case 가 하나씩 새 행 id 로 복사되고, 사본은 원본과 같은
 * case_key·display_no·text 필드·tool limit 을 든다. 원본 version 의 행은 복사로 바뀌지 않는다.
 *
 * Rule: SL-A2, TI-A6, TI-I16
 */
class EvalCaseForkCopyTest extends BaseIntegrationTest {

    @Autowired private SlVersionService versionService;
    @Autowired private EvalCaseRepository evalCaseRepository;
    @Autowired private EvalCaseToolLimitRepository toolLimitRepository;
    @Autowired private TextStoreService textStoreService;
    @Autowired private DbSourceRepository dbConnectionRepository;
    @Autowired private UniverseRepository universeRepository;
    @Autowired private UniverseSourceRepository universeSourceRepository;
    @Autowired private EntityManager entityManager;

    /** 비교용 단면 — 행 id 는 빼고 version 을 가로질러 같아야 할 것만. */
    private record Snapshot(String caseKey, Integer displayNo, Double tolerance, Map<String, String> texts,
                            Map<String, Integer> limits) {}

    @Test
    void forkCopiesEachCaseUnderANewIdAndLeavesTheSourceUntouched() {
        DbSource conn = dbConnectionRepository.save(ConnectionFixtures.createNewPostgresConnection());
        Long universeId = UniverseFixtures.holding(universeRepository, universeSourceRepository, conn);
        Long main = versionService.createVersionForUniverse(universeId, "init").getVersionId();
        seed(universeId, main, 1, "q1", "SELECT 1", Map.of("ExecuteSql", 2, "SearchSchema", 5));
        seed(universeId, main, 2, "q2", "SELECT 2", Map.of());
        seed(universeId, main, 4, "q4", "SELECT 4", Map.of("GetSample", 1));
        entityManager.flush();
        entityManager.clear();
        List<Integer> sourceIdsBefore = evalCaseRepository.findIdsByVersionId(main);
        Map<String, Snapshot> sourceBefore = snapshot(main);

        Long branch = versionService.createBranchForUniverse(universeId, "fork", "b", "tester").getVersionId();
        entityManager.flush();
        entityManager.clear();

        List<Integer> copyIds = evalCaseRepository.findIdsByVersionId(branch);
        assertThat(copyIds).hasSize(sourceIdsBefore.size()).doesNotContainAnyElementsOf(sourceIdsBefore);
        assertThat(snapshot(branch)).isEqualTo(sourceBefore);
        assertThat(evalCaseRepository.findIdsByVersionId(main)).containsExactlyInAnyOrderElementsOf(sourceIdsBefore);
        assertThat(snapshot(main)).as("원본 version 은 복사로 바뀌지 않는다").isEqualTo(sourceBefore);
    }

    private void seed(Long universeId, Long versionId, int displayNo, String question, String gold,
                      Map<String, Integer> limits) {
        EvalCase t = evalCaseRepository.save(EvalCase.builder()
                .universeId(universeId)
                .versionId(versionId)
                .caseKey(EvalCaseVersionService.newCaseKey())
                .displayNo(displayNo)
                .tolerance(0.5)
                .build());
        limits.forEach((tool, max) -> toolLimitRepository.save(
                EvalCaseToolLimit.builder().evalCaseId(t.getId()).toolName(tool).maxCount(max).build()));
        textStoreService.writeBatchFields(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), Map.of(
                EvalCrudService.FIELD_INPUT_QUESTION, question,
                EvalCrudService.FIELD_GOLD_SQL, gold,
                EvalCrudService.FIELD_DESCRIPTION, "about " + question));
    }

    private Map<String, Snapshot> snapshot(Long versionId) {
        List<EvalCase> rows = evalCaseRepository.findByVersionIdWithToolLimits(versionId);
        Map<String, Map<String, String>> texts = textStoreService.readBatchMultiField(TextStoreEntityType.EVAL_CASE,
                rows.stream().map(r -> String.valueOf(r.getId())).toList(), EvalCaseVersionService.TEXT_FIELDS);
        Map<String, Snapshot> out = new TreeMap<>();
        for (EvalCase r : rows) {
            Map<String, Integer> limits = r.getToolLimits().stream()
                    .collect(Collectors.toMap(EvalCaseToolLimit::getToolName, EvalCaseToolLimit::getMaxCount,
                            (a, b) -> a, TreeMap::new));
            Map<String, String> text = new TreeMap<>(texts.getOrDefault(String.valueOf(r.getId()), Map.of()));
            out.put(r.getCaseKey(), new Snapshot(r.getCaseKey(), r.getDisplayNo(), r.getTolerance(), text, limits));
        }
        assertThat(out).as("case_key 가 비거나 겹치는 행이 없다").hasSize(rows.size());
        return out;
    }
}
