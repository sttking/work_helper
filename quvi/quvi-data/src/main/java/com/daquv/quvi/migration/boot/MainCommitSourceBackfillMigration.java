package com.daquv.quvi.migration.boot;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.repository.LayerVersionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * 출처 없이 생긴 옛 main commit(seed 등의 전진·revert)을 데이터를 물려준 main commit 에 잇는다 — 이것이 없으면 test 결과의
 * version 사슬이 그 commit 에서 끊겨, 그 전 main 에서 돈 결과가 지금 main 에서 baseline 으로도 보이지 않는다.
 *
 * <p>사상: revert commit 은 message 가 적은 대상 commit, 그 밖은 version 번호가 하나 앞선 main commit. 그 commit 이 지워져
 * 없으면 잇지 않는다 — 지워진 version 에서 사슬이 끊기는 것은 의도다.
 *
 * <p>계약 — 멱등: 출처가 빈 main commit 만 읽고 빈 출처만 채운다. 첫 main commit 은 이을 곳이 없어 매 기동 다시 읽힌다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MainCommitSourceBackfillMigration implements ApplicationRunner {

    // SlMergeService.revertMain 이 쓰는 message 형태.
    private static final Pattern REVERT_MESSAGE = Pattern.compile("^Revert to v(\\d{1,9})$");

    private final LayerVersionRepository layerVersionRepository;
    private final PlatformTransactionManager transactionManager;

    @Override
    public void run(ApplicationArguments args) {
        Map<Long, List<LayerVersion>> unlinkedByUniverse = layerVersionRepository
                .findByBranchNameAndSourceVersionIdIsNull(MAIN_BRANCH_NAME).stream()
                .collect(Collectors.groupingBy(LayerVersion::getUniverseId));
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        unlinkedByUniverse.forEach((universeId, unlinked) -> {
            try {
                tx.executeWithoutResult(status -> link(universeId, unlinked));
            } catch (Exception e) {
                log.error("[MainCommitSource] 이관 실패: universeId={}", universeId, e);
            }
        });
    }

    /** 한 Universe 의 출처 없는 main commit 을 잇는다. 트랜잭션은 호출자가 연다. */
    public int link(Long universeId, List<LayerVersion> unlinked) {
        Map<Integer, Long> mainByNumber = new HashMap<>();
        for (LayerVersion v : layerVersionRepository.findByUniverseIdAndBranchNameOrderByVersionDesc(
                universeId, MAIN_BRANCH_NAME)) {
            mainByNumber.put(v.getVersion(), v.getVersionId());
        }
        int linked = 0;
        for (LayerVersion commit : unlinked) {
            Long source = sourceOf(commit, mainByNumber);
            if (source != null && !source.equals(commit.getVersionId())) {
                linked += layerVersionRepository.linkSourceIfEmpty(commit.getVersionId(), source);
            }
        }
        if (linked > 0) {
            log.info("[MainCommitSource] universeId={} main commit {}건을 이전 commit 에 이었다", universeId, linked);
        }
        return linked;
    }

    private static Long sourceOf(LayerVersion commit, Map<Integer, Long> mainByNumber) {
        Matcher revert = REVERT_MESSAGE.matcher(commit.getMessage() == null ? "" : commit.getMessage());
        if (revert.matches()) {
            return mainByNumber.get(Integer.valueOf(revert.group(1)));
        }
        return mainByNumber.get(commit.getVersion() - 1);
    }
}
