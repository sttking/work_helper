package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.branch.SlMergeService;
import com.daquv.quvi.service.sl.branch.SlPullRequestService;
import com.daquv.quvi.dto.sl.BranchListResponse;
import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.RebaseRequest;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.EvalCaseMergeCascadeDto;
import com.daquv.quvi.entity.LayerVersion;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * SL version domain 의 thin facade — 아래 sub-service 로 위임만 한다.
 *
 * <p><b>새 호출자는 여기 말고 sub-service 를 직접 쓴다</b> — 호출 시그니처에서 어느 domain 인지가
 * 드러나고, facade 에 메서드를 하나 더 얹는 압력도 생기지 않는다. 남은 호출자 때문에 유지될 뿐
 * 확장할 계층이 아니다. 판정·조합도 여기 두지 않는다 — sub-service 를 직접 부르는 호출자가 건너뛴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlVersionService {

    private final SlVersionQueryService queryService;
    private final SlBranchService branchService;
    private final SlMergeService mergeService;
    private final SlPullRequestService pullRequestService;
    private final SlVersionDeletionService deletionService;

    // ===== Query (→ SlVersionQueryService) =====

    public List<LayerVersion> listVersionsForUniverse(Long universeId) {
        return queryService.listVersions(universeId);
    }

    public LayerVersion getMainVersionForUniverse(Long universeId) {
        return queryService.getMainVersion(universeId);
    }

    public Optional<LayerVersion> findMainVersionForUniverse(Long universeId) {
        return queryService.findMainVersion(universeId);
    }

    public BranchListResponse listBranchesForUniverse(Long universeId, String statusFilter) {
        return queryService.listBranches(universeId, statusFilter);
    }

    public List<LayerVersion> listMainHistoryForUniverse(Long universeId) {
        return queryService.listMainHistory(universeId);
    }

    public Optional<LayerVersion> findVersionById(Long versionId) {
        return queryService.findVersionById(versionId);
    }

    public List<LayerVersion> findVersionsByIds(Collection<Long> versionIds) {
        return queryService.findVersionsByIds(versionIds);
    }

    public Long getMainVersionIdForBranch(Long branchVersionId) {
        return queryService.getMainVersionIdForBranch(branchVersionId);
    }

    public boolean isMainCommit(Long versionId) {
        return queryService.isMainCommit(versionId);
    }

    // ===== Branch lifecycle (→ SlBranchService) =====

    public LayerVersion createVersionForUniverse(Long universeId, String message) {
        return branchService.createVersionForUniverse(universeId, message);
    }

    public LayerVersion createBranchForUniverse(Long universeId, String branchName,
                                      String message, String createdBy) {
        return branchService.createBranchForUniverse(universeId, branchName, message, createdBy, null);
    }

    public LayerVersion createBranchForUniverse(Long universeId, String branchName,
                                      String message, String createdBy, Long sourceVersionId) {
        return branchService.createBranchForUniverse(universeId, branchName, message, createdBy, sourceVersionId);
    }

    public String unusedBranchName(Long universeId, String branchName) {
        return branchService.unusedBranchName(universeId, branchName);
    }

    public LayerVersion updateBranch(Long branchVersionId, String branchName, String message) {
        return branchService.updateBranch(branchVersionId, branchName, message);
    }

    public void closeBranch(Long branchVersionId, String closedBy) {
        branchService.closeBranch(branchVersionId, closedBy);
    }

    // ===== Merge / Rebase / Revert (→ SlMergeService) =====

    public RebaseResult rebaseBranch(String userId, Long branchVersionId,
                                      List<RebaseRequest.Resolution> resolutions) {
        return mergeService.rebaseBranch(userId, branchVersionId, resolutions);
    }

    public LayerVersion revertMain(String userId, Long targetVersionId) {
        return mergeService.revertMain(userId, targetVersionId);
    }

    public int discardBranchChanges(String userId, Long branchVersionId, List<String> entryKeys) {
        return mergeService.discardBranchChanges(userId, branchVersionId, entryKeys);
    }

    public SlDiffResult diffVersions(Long fromVersionId, Long toVersionId) {
        return mergeService.diffVersions(fromVersionId, toVersionId);
    }

    public ConflictCheckResult checkConflicts(Long branchVersionId) {
        return mergeService.checkConflicts(branchVersionId);
    }

    public SlValidationResult previewMergeValidation(Long branchVersionId) {
        return mergeService.previewValidation(branchVersionId);
    }

    public EvalCaseMergeCascadeDto previewEvalCaseCascade(Long branchVersionId, List<String> selectedEntryKeys) {
        return mergeService.previewEvalCaseCascade(branchVersionId, selectedEntryKeys);
    }

    // ===== Pull Request (→ SlPullRequestService) =====

    public LayerVersion openPullRequest(Long branchVersionId, String title, String description,
                                         List<String> selectedEntries) {
        return pullRequestService.openPullRequest(branchVersionId, title, description, selectedEntries);
    }

    public LayerVersion cancelPullRequest(Long branchVersionId) {
        return pullRequestService.cancelPullRequest(branchVersionId);
    }

    public LayerVersion declinePullRequest(Long branchVersionId, String reason) {
        return pullRequestService.declinePullRequest(branchVersionId, reason);
    }

    public LayerVersion mergePullRequest(String userId, Long branchVersionId) {
        return pullRequestService.mergePullRequest(userId, branchVersionId);
    }

    public LayerVersion mergePullRequest(String userId, Long branchVersionId, List<String> selectedEntries) {
        return pullRequestService.mergePullRequest(userId, branchVersionId, selectedEntries);
    }

    public LayerVersion mergeDirectly(String userId, Long branchVersionId, List<String> selectedEntries) {
        return pullRequestService.mergeDirectly(userId, branchVersionId, selectedEntries);
    }

    public List<LayerVersion> listPullRequestsForUniverse(Long universeId) {
        return pullRequestService.listPullRequestsForUniverse(universeId);
    }

    // ===== Delete (→ SlVersionDeletionService) =====

    public void deleteVersion(Long versionId) {
        deletionService.deleteVersion(versionId);
    }

}
