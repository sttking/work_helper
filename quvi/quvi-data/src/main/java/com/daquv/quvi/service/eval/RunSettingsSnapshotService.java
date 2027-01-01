package com.daquv.quvi.service.eval;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.migration.boot.StartupCorrections;
import com.daquv.quvi.migration.boot.EvalRunSettingsVersionColumnMigration;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;
import com.daquv.quvi.service.sl.SlVersionDataCopyService;
import com.daquv.quvi.service.sl.SlVersionDeletionService;
import com.daquv.quvi.service.sl.SlVersionDiffService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;

import lombok.extern.slf4j.Slf4j;

/**
 * run 이 돌던 때의 설정이 어느 version 에 있는가 — Branch 는 제자리에서 고쳐져 시점이 남지 않으므로, run 이 시작할 때
 * 그 Branch 를 읽기 전용 version({@link LayerVersionStatus#SNAPSHOT})으로 복사해 두고 run 이 그것을 가리킨다.
 * 두 run 사이 설정 변경은 두 version 의 Branch diff 와 같은 계산으로 본다.
 *
 * <p>main 의 commit 은 고쳐지지 않으므로 복사하지 않고 그 version 을 그대로 가리킨다. 직전 복사본과 diff 가 비어 있으면
 * 새로 복사하지 않고 그 복사본을 다시 가리킨다 — 복사본은 run 수가 아니라 run 사이의 편집 수만큼 는다.
 *
 * <p>가리킴은 run 행의 {@code settings_version_id} 다. 기록은 best-effort — 실패해도 run 은 그대로 돌고, 그 run 은 "기록
 * 없음" 이 된다.
 */
@Slf4j
@Service
public class RunSettingsSnapshotService {

    static final String SNAPSHOT_BRANCH_NAME = "run-snapshot";
    // 막 만든 복사본을 가리킴을 쓰기 전에 정리 대상으로 읽지 않게 하는 여유.
    private static final Duration GC_GRACE = Duration.ofMinutes(10);

    private final LayerVersionRepository versionRepository;
    private final EvalRunRepository evalRunRepository;
    private final SlVersionDataCopyService dataCopyService;
    private final SlVersionDiffService diffService;
    private final SlVersionDeletionService deletionService;
    private final RunOriginService originService;
    private final ToolTuningService toolTuningService;
    private final StartupCorrections startupCorrections;
    private final boolean enabled;

    public RunSettingsSnapshotService(LayerVersionRepository versionRepository, EvalRunRepository evalRunRepository,
            SlVersionDataCopyService dataCopyService,
            SlVersionDiffService diffService, SlVersionDeletionService deletionService, RunOriginService originService,
            ToolTuningService toolTuningService, StartupCorrections startupCorrections,
            @Value("${app.eval.run-settings-snapshot.enabled:true}") boolean enabled) {
        this.versionRepository = versionRepository;
        this.evalRunRepository = evalRunRepository;
        this.dataCopyService = dataCopyService;
        this.diffService = diffService;
        this.deletionService = deletionService;
        this.originService = originService;
        this.toolTuningService = toolTuningService;
        this.startupCorrections = startupCorrections;
        this.enabled = enabled;
    }

    /** run 이 시작된 직후에 부른다. 어떤 실패도 run 을 막지 않는다. */
    public void capture(EvalRun run) {
        if (!enabled || run == null || run.getVersionId() == null) {
            return;
        }
        try {
            LayerVersion version = versionRepository.findById(run.getVersionId()).orElse(null);
            if (version != null) {
                // 분기점은 rebase·삭제·merge 로 사라진다 — run 이 시작하는 지금 적어 둔다.
                originService.record(run, version);
            }
            Long settingsVersion = settingsVersionFor(run);
            if (settingsVersion != null) {
                evalRunRepository.fillSettingsVersionId(List.of(run.getId()), settingsVersion);
            }
            collectGarbage(run.getUniverseId());
        } catch (RuntimeException e) {
            log.warn("run 설정 스냅샷을 남기지 못했습니다(runId={})", run.getId(), e);
        }
    }

    /** run 이 가리키는 version. 가리킴이 없는 run(기능 이전·실패·꺼짐)은 empty. */
    @Transactional(readOnly = true)
    public Optional<Long> settingsVersionOf(Long runId) {
        return evalRunRepository.findById(runId).map(EvalRun::getSettingsVersionId);
    }

    /**
     * 어떤 run 도 가리키지 않는 복사본을 지운다. run 을 지우는 길이 여럿(보존 정리·version 삭제·범위 해체)이라 지운 쪽이 아니라
     * 새 복사본을 남길 때 훑는다. 아직 가리킴을 쓰기 전일 수 있는 막 만든 복사본은 건드리지 않는다.
     */
    @Transactional
    public void collectGarbage(Long universeId) {
        collectGarbage(universeId, GC_GRACE);
    }

    void collectGarbage(Long universeId, Duration grace) {
        // 가리킴이 옛 칸에서 컬럼으로 옮겨지기 전에는 지난 run 의 가리킴이 보이지 않아, 그 run 들의 복사본을 지우게 된다.
        if (!startupCorrections.done(EvalRunSettingsVersionColumnMigration.MARKER_ID)) {
            return;
        }
        List<LayerVersion> snapshots = versionRepository.findByUniverseIdAndStatus(universeId, LayerVersionStatus.SNAPSHOT);
        if (snapshots.isEmpty()) {
            return;
        }
        Set<Long> referenced = new HashSet<>(evalRunRepository.findSettingsVersionIdsByUniverseId(universeId));
        LocalDateTime cutoff = LocalDateTime.now().minus(grace);
        for (LayerVersion snapshot : snapshots) {
            if (referenced.contains(snapshot.getVersionId())
                    || snapshot.getCreatedAt() == null || snapshot.getCreatedAt().isAfter(cutoff)
                    || isBaseOfLiveBranch(snapshot)) {
                continue;
            }
            deletionService.deleteVersionForTeardown(snapshot.getVersionId());
        }
    }

    // 복사본도 fork 의 원천이 될 수 있다. 해체 경로는 "갈라져 나온 Branch" 거부를 거치지 않으므로 여기서 거른다 —
    // 지우면 그 Branch 는 기준을 잃어 merge·rebase 가 막힌다. Branch 가 끝나면 다음 정리에서 지워진다.
    private boolean isBaseOfLiveBranch(LayerVersion snapshot) {
        return !versionRepository.findBySourceVersionIdAndBranchNameNotAndStatusIn(snapshot.getVersionId(),
                LayerVersion.MAIN_BRANCH_NAME, List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN)).isEmpty();
    }

    private Long settingsVersionFor(EvalRun run) {
        LayerVersion version = versionRepository.findById(run.getVersionId()).orElse(null);
        if (version == null) {
            return null;
        }
        boolean editable = !LayerVersion.MAIN_BRANCH_NAME.equals(version.getBranchName())
                && (version.getStatus() == LayerVersionStatus.ACTIVE || version.getStatus() == LayerVersionStatus.PR_OPEN);
        if (!editable) {
            return version.getVersionId();
        }
        return versionRepository.findFirstBySourceVersionIdAndStatusOrderByCreatedAtDesc(
                        version.getVersionId(), LayerVersionStatus.SNAPSHOT)
                .filter(previous -> diffService.diffVersions(previous.getVersionId(), version.getVersionId())
                        .getEntries().isEmpty())
                // diff 는 Tool Tuning 규칙의 순서를 보이지 않는다 — 순서가 바뀐 Branch 는 새 복사본이어야 한다.
                .filter(previous -> toolTuningService.sameValue(previous.getVersionId(), version.getVersionId()))
                .map(LayerVersion::getVersionId)
                .orElseGet(() -> copyOf(version).getVersionId());
    }

    private LayerVersion copyOf(LayerVersion branch) {
        Integer maxVersion = versionRepository.findMaxVersionByUniverseIdAndBranchName(
                branch.getUniverseId(), SNAPSHOT_BRANCH_NAME);
        LayerVersion snapshot = versionRepository.save(LayerVersion.builder()
                .universeId(branch.getUniverseId())
                .version((maxVersion == null ? 0 : maxVersion) + 1)
                .message(branch.getBranchName())
                .branchName(SNAPSHOT_BRANCH_NAME)
                .sourceVersionId(branch.getVersionId())
                .status(LayerVersionStatus.SNAPSHOT)
                .createdBy(branch.getCreatedBy())
                .build());
        dataCopyService.copyVersionData(branch.getVersionId(), snapshot.getVersionId());
        // context 는 SL 핵심과 저장 형태가 달라 별도 복사다(Branch fork 와 같은 두 호출).
        dataCopyService.copyContextToVersion(branch.getVersionId(), snapshot.getVersionId());
        return snapshot;
    }
}
