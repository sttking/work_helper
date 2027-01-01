package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.repository.EvalRunResultRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * Universe 단위 Eval Case 풀(version_id NULL)을 Semantic Layer version 축으로 편다 — Universe 마다 한 트랜잭션.
 *
 * <p>사상: 옛 행 하나가 <b>active main 의 사본이 된다</b>(id 를 지킨다) — 그 id 를 이미 들고 있는 것들(version 미지정
 * run 과 main run 의 결과, Gold Digger 판정의 중복 상대, text_store)이 그대로 맞는다. 나머지
 * 모든 LayerVersion(내려간 main 커밋 — revert 대상이다 —, Branch, PR 이 열린 Branch, 닫힌 Branch)에는 새 id 의
 * 사본을 세우고, 그 version 에 묶인 run 의 결과를 그 사본으로 다시 잇는다. 과거 커밋에 들어가는 값은 이관 시점의
 * 값이지 그 커밋 당시의 값이 아니다 — 복원할 원본이 없다.
 *
 * <p>계약 — 멱등: version_id 가 NULL 인 행만 읽고, 처리한 Universe 에는 그런 행이 남지 않는다. active main 이 없는
 * Universe 는 건드리지 않는다(옛 행이 유일한 사본이다) — 그 Universe 에 main 이 생길 때 편다
 * ({@link LegacyVersionAxisAdoption}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalCaseVersionAxisMigration implements ApplicationRunner {

    private static final int IN_CHUNK = TextStoreService.IN_CHUNK;

    private final EvalCaseRepository evalCaseRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final EvalRunRepository evalRunRepository;
    private final EvalRunResultRepository evalRunResultRepository;
    private final EvalCaseVersionService evalCaseVersionService;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        List<Long> universeIds = evalCaseRepository.findUniverseIdsWithUnversionedRows();
        if (universeIds.isEmpty()) return;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        for (Long universeId : universeIds) {
            try {
                tx.executeWithoutResult(status -> migrate(universeId));
            } catch (Exception e) {
                // 한 Universe 의 실패가 다른 Universe 의 이관을 막지 않는다 — 실패한 곳은 다음 기동이 다시 시도한다.
                log.error("[EvalCaseVersionAxis] 이관 실패: universeId={}", universeId, e);
            }
        }
    }

    /** 한 Universe 의 옛 행을 편다. 트랜잭션은 호출자가 연다. */
    public void migrate(Long universeId) {
        List<Integer> legacyIds = evalCaseRepository.findByUniverseIdAndVersionIdIsNullOrderByIdAsc(universeId)
                .stream().map(EvalCase::getId).toList();
        if (legacyIds.isEmpty()) return;
        List<LayerVersion> versions = layerVersionRepository.findByUniverseIdOrderByVersionDesc(universeId);
        LayerVersion main = versions.stream()
                .filter(v -> MAIN_BRANCH_NAME.equals(v.getBranchName()) && v.getStatus() == LayerVersionStatus.ACTIVE)
                .findFirst().orElse(null);
        if (main == null) {
            log.info("[EvalCaseVersionAxis] active main 이 없어 미룸 — main 이 생길 때 편다: universeId={}, 옛 행={}",
                    universeId, legacyIds.size());
            return;
        }

        List<EvalCase> legacy = new ArrayList<>();
        for (int i = 0; i < legacyIds.size(); i += IN_CHUNK) {
            legacy.addAll(evalCaseRepository.findAllByIdInWithToolLimits(
                    legacyIds.subList(i, Math.min(i + IN_CHUNK, legacyIds.size()))));
        }
        for (EvalCase t : legacy) {
            if (t.getCaseKey() == null) t.setCaseKey(EvalCaseVersionService.newCaseKey());
        }
        evalCaseRepository.saveAll(legacy);
        evalCaseRepository.flush();

        Map<Long, Map<Integer, Integer>> idMapByVersion = new HashMap<>();
        for (LayerVersion v : versions) {
            if (v.getVersionId().equals(main.getVersionId())) continue;
            idMapByVersion.put(v.getVersionId(), evalCaseVersionService.copyRows(
                    legacy, universeId, v.getVersionId(), EvalCase::getDisplayNo));
        }

        // 사본을 다 세운 뒤에 옛 행을 main 으로 옮긴다 — 먼저 옮기면 같은 (version, case_key) 가 둘이 될 자리는 없지만,
        // 복사가 읽는 원본이 도중에 바뀐다.
        for (EvalCase t : legacy) {
            t.setVersionId(main.getVersionId());
        }
        evalCaseRepository.saveAll(legacy);
        evalCaseRepository.flush();

        int repointed = repointResults(universeId, idMapByVersion);
        log.info("[EvalCaseVersionAxis] 완료: universeId={}, Eval Case={}, main={}, 사본 version={}, 결과 재연결={}",
                universeId, legacy.size(), main.getVersionId(), idMapByVersion.size(), repointed);
    }

    /**
     * main 이 아닌 version 에 묶인 run 의 결과를 그 version 의 사본으로 잇는다. version 미지정 run 은 현재 main 의
     * 결과라 옛 id(= 이제 main 의 행)를 그대로 둔다.
     */
    private int repointResults(Long universeId, Map<Long, Map<Integer, Integer>> idMapByVersion) {
        Map<Long, Long> versionByRun = evalRunRepository.findByUniverseId(universeId).stream()
                .filter(r -> r.getVersionId() != null && idMapByVersion.containsKey(r.getVersionId()))
                .collect(Collectors.toMap(EvalRun::getId, EvalRun::getVersionId));
        if (versionByRun.isEmpty()) return 0;
        List<Long> runIds = new ArrayList<>(versionByRun.keySet());
        int changed = 0;
        for (int i = 0; i < runIds.size(); i += IN_CHUNK) {
            List<EvalRunResult> dirty = new ArrayList<>();
            for (EvalRunResult r : evalRunResultRepository.findByRunIdIn(
                    runIds.subList(i, Math.min(i + IN_CHUNK, runIds.size())))) {
                if (r.getEvalCaseId() == null) continue;
                Integer copy = idMapByVersion.get(versionByRun.get(r.getRunId())).get(r.getEvalCaseId());
                if (copy != null && !Objects.equals(copy, r.getEvalCaseId())) {
                    r.setEvalCaseId(copy);
                    dirty.add(r);
                }
            }
            if (!dirty.isEmpty()) evalRunResultRepository.saveAll(dirty);
            changed += dirty.size();
        }
        return changed;
    }
}
