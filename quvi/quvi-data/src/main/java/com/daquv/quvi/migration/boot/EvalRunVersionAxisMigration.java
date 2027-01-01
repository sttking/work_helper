package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.entity.EvalRunResult;
import com.daquv.quvi.repository.LayerVersionRepository;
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

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * version 이 빈 옛 run 을 그 run 이 시작될 때의 main commit 에 붙인다 — Universe 마다 한 트랜잭션. 비어 있으면 어느
 * main 에서 돌았는지 모르는 결과가 지금 main 의 current 로 읽힌다.
 *
 * <p>사상: 시작 시각까지 생긴 main commit 중 가장 늦은 것 — main 은 생기는 순간 앞 main 을 내리므로 그때 ACTIVE 였던
 * commit 이다. 그 commit 이 지워졌으면 남은 것 중 그 앞 commit 이 되고, run 이 남은 어느 main commit 보다 오래됐으면 남은
 * 가장 오래된 main commit 이다. 결과는 붙인 commit 의 같은 Eval Case(case_key) 를 가리키게 다시 잇고, 짝이 없으면
 * 그대로 둔다.
 *
 * <p>계약 — 멱등: version 이 빈 run 만 읽는다. main commit 이 없는 Universe 는 건드리지 않는다 — main 이 생길 때 편다
 * ({@link LegacyVersionAxisAdoption}).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalRunVersionAxisMigration implements ApplicationRunner {

    private static final int IN_CHUNK = TextStoreService.IN_CHUNK;

    private final EvalRunRepository evalRunRepository;
    private final EvalRunResultRepository evalRunResultRepository;
    private final LayerVersionRepository layerVersionRepository;
    private final EvalCaseVersionService evalCaseVersionService;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        List<Long> universeIds = evalRunRepository.findUniverseIdsWithUnversionedRuns();
        if (universeIds.isEmpty()) return;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        for (Long universeId : universeIds) {
            try {
                tx.executeWithoutResult(status -> migrate(universeId));
            } catch (Exception e) {
                // 한 Universe 의 실패가 다른 Universe 의 이관을 막지 않는다 — 실패한 곳은 다음 기동이 다시 시도한다.
                log.error("[EvalRunVersionAxis] 이관 실패: universeId={}", universeId, e);
            }
        }
    }

    /** 한 Universe 의 version 이 빈 run 을 붙인다. 트랜잭션은 호출자가 연다. */
    public void migrate(Long universeId) {
        List<EvalRun> runs = evalRunRepository.findByUniverseIdAndVersionIdIsNull(universeId);
        if (runs.isEmpty()) return;
        List<LayerVersion> mainsOldestFirst = layerVersionRepository
                .findByUniverseIdAndBranchNameOrderByVersionDesc(universeId, MAIN_BRANCH_NAME).stream()
                .sorted(Comparator.comparing(LayerVersion::getCreatedAt).thenComparing(LayerVersion::getVersion))
                .toList();
        if (mainsOldestFirst.isEmpty()) {
            // 고장이 아니라 설계된 유예다 — main 이 생기기 전까지 매 기동 여기로 오므로 WARN 이면 경보가 반복된다.
            log.info("[EvalRunVersionAxis] main commit 이 없어 건너뜀: universeId={}, run={}", universeId, runs.size());
            return;
        }

        Map<Long, Long> versionByRun = new HashMap<>();
        for (EvalRun run : runs) {
            Long target = mainAt(mainsOldestFirst, run.getStartedAt());
            run.setVersionId(target);
            versionByRun.put(run.getId(), target);
        }
        evalRunRepository.saveAll(runs);
        evalRunRepository.flush();

        int repointed = repointResults(versionByRun);
        log.info("[EvalRunVersionAxis] 완료: universeId={}, run={}, 붙인 main={}, 결과 재연결={}", universeId,
                runs.size(), versionByRun.values().stream().distinct().count(), repointed);
    }

    private static Long mainAt(List<LayerVersion> mainsOldestFirst, LocalDateTime startedAt) {
        LayerVersion at = mainsOldestFirst.get(0);
        for (LayerVersion main : mainsOldestFirst) {
            if (startedAt != null && main.getCreatedAt().isAfter(startedAt)) break;
            at = main;
        }
        return at.getVersionId();
    }

    /** 결과가 붙인 commit 의 Eval Case 행을 가리키게 한다 — 결과는 그 run 의 version 에 있는 행을 가리킨다. */
    private int repointResults(Map<Long, Long> versionByRun) {
        Map<Long, List<Long>> runsByVersion = versionByRun.entrySet().stream()
                .collect(Collectors.groupingBy(Map.Entry::getValue,
                        Collectors.mapping(Map.Entry::getKey, Collectors.toList())));
        int changed = 0;
        for (Map.Entry<Long, List<Long>> entry : runsByVersion.entrySet()) {
            List<Long> runIds = entry.getValue();
            for (int i = 0; i < runIds.size(); i += IN_CHUNK) {
                List<EvalRunResult> results = evalRunResultRepository.findByRunIdIn(
                        runIds.subList(i, Math.min(i + IN_CHUNK, runIds.size())));
                Map<Integer, Integer> caseOf = evalCaseVersionService.translateToVersion(
                        results.stream().map(EvalRunResult::getEvalCaseId).filter(Objects::nonNull)
                                .collect(Collectors.toSet()),
                        entry.getKey());
                List<EvalRunResult> dirty = new ArrayList<>();
                for (EvalRunResult r : results) {
                    Integer copy = r.getEvalCaseId() == null ? null : caseOf.get(r.getEvalCaseId());
                    if (copy != null && !copy.equals(r.getEvalCaseId())) {
                        r.setEvalCaseId(copy);
                        dirty.add(r);
                    }
                }
                if (!dirty.isEmpty()) evalRunResultRepository.saveAll(dirty);
                changed += dirty.size();
            }
        }
        return changed;
    }
}
