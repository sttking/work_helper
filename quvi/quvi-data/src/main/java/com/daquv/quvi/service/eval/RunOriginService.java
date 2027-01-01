package com.daquv.quvi.service.eval;

import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.daquv.quvi.dto.eval.EvalRunOriginDto;
import com.daquv.quvi.dto.eval.EvalRunOriginDto.BranchState;
import com.daquv.quvi.dto.eval.EvalRunOriginDto.Kind;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.EvalRun;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.EvalRunRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * run 이 어디서 돌았나 — 시작할 때 Branch 와 분기점을 적어 두고({@link #record}), 읽을 때 Branch 의 지금 상태를 붙인다.
 *
 * <p>적어 두는 이유: 분기점({@code sourceVersionId})은 rebase 하면 바뀌고 Branch 는 지워지거나 merge 되어 데이터가 사라진다.
 * 나중에 Branch 행에서 읽으면 그 run 이 돌던 때의 답이 아니다. 적어 두기 전의 run 은 남은 행에서 읽어 채우되 {@code recorded=false}
 * 로 밝힌다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RunOriginService {

    private final LayerVersionRepository versionRepository;
    private final EvalRunRepository evalRunRepository;

    /** run 이 시작될 때 부른다. 실패는 호출자가 삼킨다 — 적어 두지 못해도 run 은 돈다. */
    public void record(EvalRun run, LayerVersion version) {
        if (LayerVersion.MAIN_BRANCH_NAME.equals(version.getBranchName())) {
            evalRunRepository.fillStartedOn(run.getId(), Kind.MAIN_COMMIT.name(), null, null, null,
                    version.getVersionId(), version.getVersion(), version.getBranchName());
            return;
        }
        LayerVersion base = version.getSourceVersionId() == null ? null
                : versionRepository.findById(version.getSourceVersionId()).orElse(null);
        evalRunRepository.fillStartedOn(run.getId(), Kind.BRANCH.name(), version.getBranchName(), version.getVersion(),
                version.getVersionId(), base == null ? null : base.getVersionId(),
                base == null ? null : base.getVersion(), base == null ? null : base.getBranchName());
    }

    @Transactional(readOnly = true)
    public EvalRunOriginDto originOfRun(EvalRun run, Optional<Long> settingsVersionId) {
        EvalRunOriginDto.EvalRunOriginDtoBuilder out = EvalRunOriginDto.builder().runId(run.getId());
        Kind recorded = recordedKind(run);
        if (recorded != null) {
            return withState(out.kind(recorded).branchName(run.getStartedOnBranchName())
                    .branchVersion(run.getStartedOnBranchVersion()).branchVersionId(run.getStartedOnBranchVersionId())
                    .baseVersionId(run.getStartedOnBaseVersionId()).baseVersionNumber(run.getStartedOnBaseVersionNumber())
                    .baseBranchName(run.getStartedOnBaseBranchName()).recorded(true).build());
        }
        // 적어 두기 전의 run — 복사본이 있으면 거기서(이름·원본 Branch), 없으면 run 이 지목한 version 에서.
        LayerVersion snapshot = settingsVersionId.flatMap(versionRepository::findById)
                .filter(v -> v.getStatus() == LayerVersionStatus.SNAPSHOT).orElse(null);
        if (snapshot != null) {
            out.kind(Kind.BRANCH).branchName(snapshot.getMessage()).branchVersionId(snapshot.getSourceVersionId());
            versionRepository.findById(snapshot.getSourceVersionId()).ifPresent(branch -> {
                out.branchVersion(branch.getVersion());
                fillBase(out, branch.getSourceVersionId());
            });
            return withState(out.recorded(false).build());
        }
        LayerVersion version = run.getVersionId() == null ? null : versionRepository.findById(run.getVersionId()).orElse(null);
        return describe(out, version);
    }

    /** 기준이 version 일 때 — main 의 commit 이면 그 commit, Branch 면 그 Branch. */
    @Transactional(readOnly = true)
    public EvalRunOriginDto originOfVersion(Long versionId) {
        LayerVersion version = versionId == null ? null : versionRepository.findById(versionId).orElse(null);
        return describe(EvalRunOriginDto.builder(), version);
    }

    private EvalRunOriginDto describe(EvalRunOriginDto.EvalRunOriginDtoBuilder out, LayerVersion version) {
        if (version == null) {
            return out.kind(Kind.UNKNOWN).recorded(false).build();
        }
        if (LayerVersion.MAIN_BRANCH_NAME.equals(version.getBranchName())) {
            out.kind(Kind.MAIN_COMMIT);
            fillBase(out, version.getVersionId());
        } else {
            out.kind(Kind.BRANCH).branchName(version.getBranchName()).branchVersion(version.getVersion())
                    .branchVersionId(version.getVersionId());
            fillBase(out, version.getSourceVersionId());
        }
        return withState(out.recorded(false).build());
    }

    private void fillBase(EvalRunOriginDto.EvalRunOriginDtoBuilder out, Long baseVersionId) {
        if (baseVersionId == null) {
            return;
        }
        versionRepository.findById(baseVersionId).ifPresent(base -> out.baseVersionId(base.getVersionId())
                .baseVersionNumber(base.getVersion()).baseBranchName(base.getBranchName()));
    }

    // 이 버전이 모르는 kind(새 버전이 적은 값)는 적어 두지 않은 run 처럼 남은 행에서 읽는다.
    private static Kind recordedKind(EvalRun run) {
        if (run.getStartedOnKind() == null) {
            return null;
        }
        try {
            return Kind.valueOf(run.getStartedOnKind());
        } catch (IllegalArgumentException e) {
            log.warn("run 시작 위치의 kind 를 읽지 못함 (runId={}, kind={})", run.getId(), run.getStartedOnKind());
            return null;
        }
    }

    /** Branch 의 지금 상태와, merge 됐다면 그 결과 main commit 을 읽을 때 붙인다. */
    private EvalRunOriginDto withState(EvalRunOriginDto origin) {
        if (origin.getKind() != Kind.BRANCH || origin.getBranchVersionId() == null) {
            return origin;
        }
        LayerVersion branch = versionRepository.findById(origin.getBranchVersionId()).orElse(null);
        if (branch == null) {
            origin.setBranchState(BranchState.DELETED);
            return origin;
        }
        switch (branch.getStatus()) {
            case ACTIVE -> origin.setBranchState(BranchState.OPEN);
            case PR_OPEN -> origin.setBranchState(BranchState.PR_OPEN);
            case CLOSED -> origin.setBranchState(BranchState.CLOSED);
            case MERGED -> {
                origin.setBranchState(BranchState.MERGED);
                versionRepository.findFirstByBranchNameAndSourceVersionIdOrderByVersionAsc(
                        LayerVersion.MAIN_BRANCH_NAME, branch.getVersionId()).ifPresent(main -> {
                    origin.setMergedIntoVersionId(main.getVersionId());
                    origin.setMergedIntoVersionNumber(main.getVersion());
                });
            }
            default -> origin.setBranchState(BranchState.CLOSED);
        }
        return origin;
    }
}
