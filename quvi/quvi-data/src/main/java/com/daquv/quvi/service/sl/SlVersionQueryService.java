package com.daquv.quvi.service.sl;

import com.daquv.quvi.dto.sl.BranchListResponse;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.util.InListChunks;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * SL version domain 의 read-only 조회 채널. branch lifecycle / merge / PR / delete 같은 write
 * 진입점과 분리되어 있어 read-side 호출자는 다른 sub-service에 대한 우회 의존을 가지지 않는다.
 *
 * <p>의존성: versionRepository 하나로 충분 — 모든 메서드가 entity 조회만 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlVersionQueryService {

    private final LayerVersionRepository versionRepository;

    /** run 의 설정 스냅샷({@link LayerVersionStatus#SNAPSHOT})은 빠진다 — 이 목록을 읽는 화면은 main 이 아닌 행을 Branch 로 보인다. */
    @Transactional(readOnly = true)
    public List<LayerVersion> listVersions(Long universeId) {
        return versionRepository.findByUniverseIdAndStatusNotOrderByVersionDesc(universeId, LayerVersionStatus.SNAPSHOT);
    }

    @Transactional(readOnly = true)
    public LayerVersion getMainVersion(Long universeId) {
        return findMainVersion(universeId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "No active main version for universeId: " + universeId));
    }

    @Transactional(readOnly = true)
    public Optional<LayerVersion> findMainVersion(Long universeId) {
        return versionRepository.findByUniverseIdAndBranchNameAndStatus(
                universeId, MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE);
    }

    @Transactional(readOnly = true)
    public BranchListResponse listBranches(Long universeId, String statusFilter) {
        LayerVersion main = versionRepository.findByUniverseIdAndBranchNameAndStatus(
                universeId, MAIN_BRANCH_NAME, LayerVersionStatus.ACTIVE).orElse(null);

        List<LayerVersion> branches;
        if (statusFilter != null && !statusFilter.isBlank()) {
            // 쉼표로 여럿을 받는다 — 살아 있는 Branch(ACTIVE·PR_OPEN)만 원하는 화면이 MERGED·CLOSED 이력 전부를
            // 받아 버리지 않게. 이력은 지워지지 않고 쌓이므로 거르지 않으면 응답이 배포 수명만큼 자란다.
            Set<LayerVersionStatus> statuses = new LinkedHashSet<>();
            for (String one : statusFilter.split(",")) {
                if (!one.isBlank()) statuses.add(parseStatus(one));
            }
            branches = statuses.isEmpty()
                    ? List.of()
                    : versionRepository.findByUniverseIdAndBranchNameNotAndStatusInOrderByCreatedAtDesc(
                            universeId, MAIN_BRANCH_NAME, statuses);
        } else {
            branches = versionRepository.findByUniverseIdAndBranchNameNotAndStatusNotOrderByCreatedAtDesc(
                    universeId, MAIN_BRANCH_NAME, LayerVersionStatus.SNAPSHOT);
        }

        return BranchListResponse.builder().main(main).branches(branches).build();
    }

    private LayerVersionStatus parseStatus(String value) {
        try {
            LayerVersionStatus status = LayerVersionStatus.valueOf(value.trim().toUpperCase(Locale.ROOT));
            if (status == LayerVersionStatus.SNAPSHOT) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, "Unknown branch status: " + value);
            }
            return status;
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Unknown branch status: " + value);
        }
    }

    @Transactional(readOnly = true)
    public List<LayerVersion> listMainHistory(Long universeId) {
        return versionRepository.findByUniverseIdAndBranchNameOrderByVersionDesc(
                universeId, MAIN_BRANCH_NAME);
    }

    @Transactional(readOnly = true)
    public Optional<LayerVersion> findVersionById(Long versionId) {
        return versionRepository.findById(versionId);
    }

    /** 없는 id 는 결과에 없다. 순서는 정하지 않는다. */
    @Transactional(readOnly = true)
    public List<LayerVersion> findVersionsByIds(Collection<Long> versionIds) {
        return InListChunks.query(versionIds, versionRepository::findAllById);
    }

    @Transactional(readOnly = true)
    public Long getMainVersionIdForBranch(Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            return branchVersionId;
        }
        return getMainVersion(branch.getUniverseId()).getVersionId();
    }

    /**
     * 주어진 versionId 가 main branch 의 commit 인지 확인.
     *
     * <p>쓰는 자리는 <b>version 축을 타지 않는 자원</b>의 scope 를 정하는 분기다. 배선과 context(prompt·tool·response
     * format)는 version 축에 들어왔으므로 이 분기의 대상이 아니다 — main commit 도 그 versionId 그대로 읽는다.
     */
    @Transactional(readOnly = true)
    public boolean isMainCommit(Long versionId) {
        LayerVersion lv = versionRepository.findById(versionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND,
                        "Version not found: " + versionId));
        return MAIN_BRANCH_NAME.equals(lv.getBranchName());
    }
}
