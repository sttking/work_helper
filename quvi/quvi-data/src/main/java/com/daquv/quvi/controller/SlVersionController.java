package com.daquv.quvi.controller;

import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.common.WithNames;
import com.daquv.quvi.dto.sl.BranchAutoCloseRequest;
import com.daquv.quvi.dto.sl.BranchListResponse;
import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.CreateBranchRequest;
import com.daquv.quvi.dto.sl.DeclinePullRequestRequest;
import com.daquv.quvi.dto.sl.DiscardChangesRequest;
import com.daquv.quvi.dto.sl.MainCommitView;
import com.daquv.quvi.dto.sl.NamedBranchList;
import com.daquv.quvi.dto.sl.OpenPullRequestRequest;
import com.daquv.quvi.dto.sl.PartialMergeRequest;
import com.daquv.quvi.dto.sl.RebaseRequest;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlReviewRequest;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.EvalCaseMergeCascadeDto;
import com.daquv.quvi.dto.sl.UpdateBranchRequest;
import com.daquv.quvi.dto.sl.ReviewView;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.service.sl.branch.SlBranchIdleService;
import com.daquv.quvi.service.sl.branch.SlBranchService;
import com.daquv.quvi.service.sl.branch.SlPullRequestService;
import com.daquv.quvi.service.sl.branch.SlReviewService;
import com.daquv.quvi.service.sl.SlVersionService;
import com.daquv.quvi.service.branchcontext.BranchContextService;
import com.daquv.quvi.service.branchcontext.BranchNameGenerator;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Slf4j
@RestController
@RequestMapping("/semantic-layer/versions")
@RequiredArgsConstructor
public class SlVersionController {

    private final SlVersionService versionService;
    private final BranchContextService branchContextService;
    private final BranchNameGenerator branchNameGenerator;
    private final UniverseScopeGuard scopeGuard;
    private final SlReviewService reviewService;
    private final UserNameService userNames;
    private final SlBranchIdleService idleService;
    private final SlPullRequestService pullRequestService;
    private final SlBranchService branchService;

    @GetMapping
    public ResponseEntity<SuccessResponse<List<LayerVersion>>> listVersions(
            @RequestParam Long universeId) {
        requireOwnUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(versionService.listVersionsForUniverse(universeId)));
    }

    @GetMapping("/main")
    public ResponseEntity<SuccessResponse<LayerVersion>> getMainVersion(
            @RequestParam Long universeId) {
        requireOwnUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(versionService.getMainVersionForUniverse(universeId)));
    }

    @GetMapping("/main/history")
    public ResponseEntity<SuccessResponse<List<WithNames<MainCommitView>>>> getMainHistory(
            @RequestParam Long universeId) {
        requireOwnUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(
                named(reviewService.listMainHistoryWithProvenance(universeId), SlVersionController::peopleOf)));
    }

    /** main 을 직접 되돌린다 — PR 을 거치지 않는 유일한 main 변경이라 승인자만 한다(Audit Log 에 남는다). */
    @PostMapping("/{id}/revert")
    public ResponseEntity<SuccessResponse<LayerVersion>> revertMain(@PathVariable Long id) {
        requireOwnVersion(id);
        AuthContext.requireAnyRole(QuviRole.SL_APPROVER);
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(versionService.revertMain(userId, id)));
    }

    @GetMapping("/branches")
    public ResponseEntity<SuccessResponse<NamedBranchList>> listBranches(
            @RequestParam Long universeId,
            @RequestParam(required = false) String status) {
        requireOwnUniverse(universeId);
        BranchListResponse list = versionService.listBranchesForUniverse(universeId, status);
        List<LayerVersion> all = new ArrayList<>();
        if (list.getMain() != null) {
            all.add(list.getMain());
        }
        all.addAll(list.getBranches() == null ? List.of() : list.getBranches());
        List<WithNames<LayerVersion>> rows = named(all, SlVersionController::peopleOf);
        return ResponseEntity.ok(SuccessResponse.success(list.getMain() == null
                ? new NamedBranchList(null, rows)
                : new NamedBranchList(rows.get(0), rows.subList(1, rows.size()))));
    }

    /**
     * 현재 사용자의 active agent branch — {@link BranchContextService#resolveActiveBranchForUser}
     * 는 <b>운영자 채널 포인터 하나만</b> 보고(TTL 있음), 없거나 만료·stale 이면 main 이다. eval
     * 페이지가 silent main 대신 active branch 를 기본값으로 따르게 한다.
     */
    @GetMapping("/active-branch")
    public ResponseEntity<SuccessResponse<BranchContextService.BranchSnapshot>> getActiveBranch(
            @RequestParam Long universeId) {
        requireOwnUniverse(universeId);
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(
                branchContextService.resolveActiveBranchForUser(userId, universeId)));
    }

    /**
     * 지금 설 branch 를 고른다. {@code versionId} 를 비우면 main 으로 되돌린다.
     *
     * <p>포인터는 사람과 Universe 로 키가 잡혀 있어 채널이 갈려도 같은 자리를 가리킨다.
     */
    @PostMapping("/active-branch")
    public ResponseEntity<SuccessResponse<BranchContextService.BranchSnapshot>> switchActiveBranch(
            @RequestParam Long universeId,
            @RequestBody(required = false) Map<String, Long> body) {
        requireOwnUniverse(universeId);
        String userId = AuthContext.getCurrentUserId();
        Long versionId = body == null ? null : body.get("versionId");
        return ResponseEntity.ok(SuccessResponse.success(
                branchContextService.switchBranchForUser(userId, universeId, versionId)));
    }

    /**
     * 화면이 branch 에 쓴 뒤 부른다 — 포인터가 이 branch 면 시각을 밀고, 비었거나 만료됐으면 다시 세운다.
     * 다른 branch 를 가리키면 아무것도 하지 않는다.
     */
    @PostMapping("/active-branch/touch")
    public ResponseEntity<SuccessResponse<Void>> touchActiveBranch(
            @RequestParam Long universeId,
            @RequestBody Map<String, Long> body) {
        requireOwnUniverse(universeId);
        branchContextService.touchOperatorBranchForUser(
                AuthContext.getCurrentUserId(), universeId, body == null ? null : body.get("versionId"));
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping
    public ResponseEntity<SuccessResponse<LayerVersion>> createVersion(
            @RequestParam Long universeId,
            @RequestBody Map<String, String> body) {
        requireOwnUniverse(universeId);
        AuthContext.requireAnyRole(QuviRole.SL_APPROVER);
        String message = body.getOrDefault("message", null);
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.createVersionForUniverse(universeId, message)));
    }

    /**
     * 화면이 main 위의 첫 저장에서 띄우는 대화상자의 재료 — 미리 채울 새 이름과, 이 사람이 만든 살아 있는
     * branch 목록(최근 것부터). 아무것도 만들지 않는다. 같은 이름을 두 번 받아도 뒤의
     * {@code POST /branches} 가 중복을 거른다.
     */
    @GetMapping("/branches/fork-proposal")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> forkProposal(
            @RequestParam Long universeId) {
        requireOwnUniverse(universeId);
        requireEditor();
        String userId = AuthContext.getCurrentUserId();
        String name = branchNameGenerator.nextName(BranchNameGenerator.PREFIX_CONSOLE, userId, universeId);
        List<LayerVersion> active = versionService.listBranchesForUniverse(universeId, "ACTIVE").getBranches();
        List<LayerVersion> mine = active == null ? List.of() : active.stream()
                .filter(b -> userId != null && userId.equals(b.getCreatedBy()))
                .toList();
        return ResponseEntity.ok(SuccessResponse.success(Map.of("branchName", name, "mine", mine)));
    }

    @PostMapping("/branches")
    public ResponseEntity<SuccessResponse<LayerVersion>> createBranch(
            @RequestParam Long universeId,
            @RequestBody CreateBranchRequest request) {
        requireOwnUniverse(universeId);
        requireEditor();
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.createBranchForUniverse(universeId, request.getBranchName(),
                        request.getMessage(), userId, request.getSourceVersionId())));
    }

    @PostMapping("/{id}")
    public ResponseEntity<SuccessResponse<LayerVersion>> updateBranch(
            @PathVariable Long id, @RequestBody UpdateBranchRequest request) {
        requireOwnVersion(id);
        requireEditor();
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.updateBranch(id, request.getBranchName(), request.getMessage())));
    }

    /**
     * branch 에서 바로 merge — Semantic Layer Maintainer 가 자기 변경을 들이는 한 걸음이다. 서버가 PR 을 열고 곧장
     * merge 하므로 main 은 여전히 PR 로만 바뀐다. 그 밖의 사람에게는 PR 을 열라는 거절이다.
     */
    @PostMapping("/{id}/merge")
    public ResponseEntity<SuccessResponse<LayerVersion>> mergeBranch(@PathVariable Long id) {
        requireOwnVersion(id);
        requireEditor();
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.mergeDirectly(AuthContext.getCurrentUserId(), id, null)));
    }

    /** 빈 main 에 첫 Import from DB — 그 사람이 판 branch 를 승인 없이 들인다. main 에 Semantic Table 이 있으면 거절. */
    @PostMapping("/{id}/first-import-merge")
    public ResponseEntity<SuccessResponse<LayerVersion>> mergeFirstImport(@PathVariable Long id) {
        requireOwnVersion(id);
        requireEditor();
        return ResponseEntity.ok(SuccessResponse.success(
                pullRequestService.mergeFirstImport(AuthContext.getCurrentUserId(), id)));
    }

    @PostMapping("/{id}/partial-merge")
    public ResponseEntity<SuccessResponse<LayerVersion>> partialMerge(
            @PathVariable Long id, @RequestBody PartialMergeRequest request) {
        requireOwnVersion(id);
        requireEditor();
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.mergeDirectly(AuthContext.getCurrentUserId(), id, request.getSelectedEntries())));
    }

    /**
     * branch 의 선택 변경을 base 상태로 되돌린다. main 의 {@code /revert} 와 다른 연산 — 새 commit 을
     * 만들지 않고 branch 작업본만 원복한다 (branch change discard).
     */
    @PostMapping("/{id}/discard-changes")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> discardBranchChanges(
            @PathVariable Long id, @RequestBody DiscardChangesRequest request) {
        requireOwnVersion(id);
        requireEditor();
        String userId = AuthContext.getCurrentUserId();
        int discarded = versionService.discardBranchChanges(userId, id, request.getEntryKeys());
        return ResponseEntity.ok(SuccessResponse.success(Map.of("discarded", discarded)));
    }

    @GetMapping("/{id}/conflicts")
    public ResponseEntity<SuccessResponse<ConflictCheckResult>> checkConflicts(@PathVariable Long id) {
        requireOwnVersion(id);
        return ResponseEntity.ok(SuccessResponse.success(versionService.checkConflicts(id)));
    }

    /** conflicts 와 따로 읽는다 — version 전체를 두 번 검증해 느리므로 충돌·diff 를 이것까지 기다리게 하지 않는다. */
    @GetMapping("/{id}/merge-validation")
    public ResponseEntity<SuccessResponse<SlValidationResult>> previewMergeValidation(@PathVariable Long id) {
        requireOwnVersion(id);
        return ResponseEntity.ok(SuccessResponse.success(versionService.previewMergeValidation(id)));
    }

    /**
     * 부분 선택된 entry 기준 EvalCase cascade preview 재계산. BranchDiffModal의 checkbox
     * 토글로 호출. 전체 선택일 때 preview는 conflicts 응답에 이미 포함됨.
     */
    @PostMapping("/{id}/sql-test-cascade-preview")
    public ResponseEntity<SuccessResponse<EvalCaseMergeCascadeDto>> previewEvalCaseCascade(
            @PathVariable Long id, @RequestBody PartialMergeRequest request) {
        requireOwnVersion(id);
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.previewEvalCaseCascade(id, request.getSelectedEntries())));
    }

    @PostMapping("/{id}/rebase")
    public ResponseEntity<SuccessResponse<RebaseResult>> rebaseBranch(
            @PathVariable Long id,
            @RequestBody(required = false) RebaseRequest request) {
        requireOwnVersion(id);
        requireEditor();
        String userId = AuthContext.getCurrentUserId();
        var resolutions = (request == null) ? null : request.getResolutions();
        return ResponseEntity.ok(SuccessResponse.success(versionService.rebaseBranch(userId, id, resolutions)));
    }

    @PostMapping("/{id}/close")
    public ResponseEntity<SuccessResponse<Void>> closeBranch(@PathVariable Long id) {
        requireOwnVersion(id);
        requireEditor();
        versionService.closeBranch(id, AuthContext.getCurrentUserId());
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /** 이 Universe 의 방치 branch 자동 닫기 규칙. 규칙이 없으면 {@code idleDays} 가 null 이다. */
    @GetMapping("/branches/auto-close")
    public ResponseEntity<SuccessResponse<Map<String, Object>>> getAutoCloseRule(@RequestParam Long universeId) {
        requireOwnUniverse(universeId);
        Map<String, Object> rule = new LinkedHashMap<>();
        rule.put("idleDays", idleService.idleDaysOf(universeId));
        LocalDateTime lastSweptAt = idleService.lastSweptAtOf(universeId);
        rule.put("lastSweptAt", lastSweptAt);
        rule.put("intervalMs", idleService.intervalMs());
        Long nextSweepInMinutes = idleService.minutesUntilNextSweep(lastSweptAt);
        if (nextSweepInMinutes != null) {
            rule.put("nextSweepInMinutes", nextSweepInMinutes);
        }
        // 화면이 저장 버튼을 세울지 정한다 — 저장의 권한 판정과 같은 식이라 화면과 서버가 갈리지 않는다.
        rule.put("canEdit", AuthContext.hasUniverseAdminAccess());
        return ResponseEntity.ok(SuccessResponse.success(rule));
    }

    /** 지금 {@code idleDays} 로 훑으면 닫힐 branch. 아무것도 바꾸지 않는다. */
    @GetMapping("/branches/auto-close/preview")
    public ResponseEntity<SuccessResponse<List<Map<String, Object>>>> previewAutoClose(
            @RequestParam Long universeId, @RequestParam int idleDays) {
        requireOwnUniverse(universeId);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (LayerVersion branch : idleService.preview(universeId, idleDays)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("versionId", branch.getVersionId());
            row.put("branchName", branch.getBranchName());
            row.put("createdBy", branch.getCreatedBy());
            row.put("lastActivityAt", branch.lastActivityAt());
            rows.add(row);
        }
        Map<String, String> names = userNames.namesOf(rows.stream().map(r -> (String) r.get("createdBy")).toList());
        rows.forEach(r -> r.put("names", only(names, Stream.of((String) r.get("createdBy")))));
        return ResponseEntity.ok(SuccessResponse.success(rows));
    }

    /** 규칙을 쓴다. Universe 전체의 branch 에 걸리므로 운영자 일이다. {@code idleDays} 가 비면 규칙을 내린다. */
    @PostMapping("/branches/auto-close")
    public ResponseEntity<SuccessResponse<Void>> saveAutoCloseRule(@RequestBody BranchAutoCloseRequest request) {
        requireOwnUniverse(request.getUniverseId());
        AuthContext.requireUniverseAdminAccess();
        idleService.save(request.getUniverseId(), request.getIdleDays());
        return ResponseEntity.ok(SuccessResponse.success());
    }

    @PostMapping("/{id}/reopen")
    public ResponseEntity<SuccessResponse<LayerVersion>> reopenBranch(@PathVariable Long id) {
        requireOwnVersion(id);
        requireEditor();
        return ResponseEntity.ok(SuccessResponse.success(branchService.reopenBranch(id)));
    }

    // ===== Pull Requests =====

    @GetMapping("/prs")
    public ResponseEntity<SuccessResponse<List<WithNames<LayerVersion>>>> listPullRequests(
            @RequestParam Long universeId) {
        requireOwnUniverse(universeId);
        return ResponseEntity.ok(SuccessResponse.success(
                named(versionService.listPullRequestsForUniverse(universeId), SlVersionController::peopleOf)));
    }

    /** 묻는 사람이 제안자인 PR — 열린 것과 Maintainer 가 닫은 것, 각각의 판정. */
    @GetMapping("/prs/mine")
    public ResponseEntity<SuccessResponse<List<WithNames<SlReviewService.MyPullRequest>>>> listMyPullRequests(
            @RequestParam Long universeId) {
        requireOwnUniverse(universeId);
        // 이 목록의 제안자는 묻는 사람 자신이라 화면이 그 사람으로 칸을 채운다
        String me = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(
                named(reviewService.myPullRequests(universeId), pr -> Stream.concat(Stream.of(me), peopleOf(pr)))));
    }

    @PostMapping("/{id}/pr")
    public ResponseEntity<SuccessResponse<LayerVersion>> openPullRequest(
            @PathVariable Long id, @RequestBody OpenPullRequestRequest request) {
        requireOwnVersion(id);
        requireEditor();
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.openPullRequest(id, request.getTitle(),
                        request.getDescription(), request.getSelectedEntries())));
    }

    @PostMapping("/{id}/pr/delete")
    public ResponseEntity<SuccessResponse<LayerVersion>> cancelPullRequest(@PathVariable Long id) {
        requireOwnVersion(id);
        requireEditor();
        return ResponseEntity.ok(SuccessResponse.success(versionService.cancelPullRequest(id)));
    }

    /** 남의 PR 을 merge 하지 않고 닫는다. 누가 닫을 수 있는지는 서비스가 잰다(Semantic Layer Maintainer, 제안자 아님). */
    @PostMapping("/{id}/pr/decline")
    public ResponseEntity<SuccessResponse<LayerVersion>> declinePullRequest(
            @PathVariable Long id, @RequestBody(required = false) DeclinePullRequestRequest request) {
        requireOwnVersion(id);
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.declinePullRequest(id, request == null ? null : request.reason())));
    }

    @PostMapping("/{id}/pr/merge")
    public ResponseEntity<SuccessResponse<LayerVersion>> mergePullRequest(@PathVariable Long id) {
        requireOwnVersion(id);
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(versionService.mergePullRequest(userId, id)));
    }

    @PostMapping("/{id}/pr/partial-merge")
    public ResponseEntity<SuccessResponse<LayerVersion>> partialMergePullRequest(
            @PathVariable Long id, @RequestBody PartialMergeRequest request) {
        requireOwnVersion(id);
        String userId = AuthContext.getCurrentUserId();
        return ResponseEntity.ok(SuccessResponse.success(
                versionService.mergePullRequest(userId, id, request.getSelectedEntries())));
    }

    /** 이 PR 이 지금 merge 될 수 있는가와 누가 무엇을 판정했나. 아직 PR 이 아닌 branch 면 묻는 사람이 바로 들일 수 있는가. */
    @GetMapping("/{id}/review-status")
    public ResponseEntity<SuccessResponse<WithNames<SlReviewService.ReviewStatus>>> reviewStatus(@PathVariable Long id) {
        requireOwnVersion(id);
        return ResponseEntity.ok(SuccessResponse.success(named(reviewService.status(id))));
    }

    /** 승인 또는 변경 요청. 누가 판정할 수 있는지는 서비스가 잰다(제안자 불가, 승인자·Maintainer·Semantic Table Owner 만). */
    @PostMapping("/{id}/reviews")
    public ResponseEntity<SuccessResponse<WithNames<SlReviewService.ReviewStatus>>> review(
            @PathVariable Long id, @RequestBody SlReviewRequest request) {
        requireOwnVersion(id);
        return ResponseEntity.ok(SuccessResponse.success(named(reviewService.review(
                id, request == null ? null : request.verdict(), request == null ? null : request.comment()))));
    }

    @GetMapping("/{id}/diff-main")
    public ResponseEntity<SuccessResponse<SlDiffResult>> diffBranchVsMain(@PathVariable Long id) {
        requireOwnVersion(id);
        Long mainVersionId = versionService.getMainVersionIdForBranch(id);
        return ResponseEntity.ok(SuccessResponse.success(versionService.diffVersions(mainVersionId, id)));
    }

    @GetMapping("/diff")
    public ResponseEntity<SuccessResponse<SlDiffResult>> diffVersions(
            @RequestParam Long fromVersionId,
            @RequestParam Long toVersionId) {
        requireOwnVersion(fromVersionId);
        requireOwnVersion(toVersionId);
        return ResponseEntity.ok(SuccessResponse.success(versionService.diffVersions(fromVersionId, toVersionId)));
    }

    @PostMapping("/{id}/delete")
    public ResponseEntity<SuccessResponse<Void>> deleteVersion(@PathVariable Long id) {
        requireOwnVersion(id);
        requireEditor();
        // main 의 옛 commit 을 지우는 것은 이력을 지우는 일이라 승인자 몫이다.
        if (versionService.isMainCommit(id)) {
            AuthContext.requireAnyRole(QuviRole.SL_APPROVER);
        }
        versionService.deleteVersion(id);
        return ResponseEntity.ok(SuccessResponse.success());
    }

    /**
     * 요청이 실어 온 좌표를 그대로 믿지 않는다 — versionId·universeId 는 경로/쿼리에 노출된 정수라,
     * 검증이 없으면 남의 Universe 의 정의를 읽고 merge·삭제까지 할 수 있다. 화면이 안 내주는 것과
     * 서버가 막는 것은 다르다.
     *
     * <p><b>System Admin 도 예외가 아니다.</b> 쓰기는 반드시 한 version 을 지목하고 그 version 은 정확히 한
     * Universe 에 속하니 "Universe 를 가로지르는 쓰기"라는 것이 없다 — System Admin 이 Universe Admin 과 갈리는 자리는
     * Universe 밖(사용자·API key, 감사 read, 그리고 Universe <i>자체</i>의 연산 — 조립·배정·해체와
     * 모든 Universe 목록)이다. 다른 Universe 를 다루려면 그리로 서야 한다: System Admin 은 자기 자신을 그 Universe 에
     * 배정한 뒤 편집한다.
     *
     * <p>판정 자체는 {@link UniverseScopeGuard} 가 소유한다 — 이 규칙은 여기 말고도 SL 카탈로그·
     * 테스트·introspection 표면에 똑같이 걸리고, 복붙해 두면 새로 붙는 표면 하나가 조용히 빠진다.
     */
    private void requireOwnUniverse(Long universeId) {
        scopeGuard.requireUniverse(universeId);
    }

    private void requireOwnVersion(Long versionId) {
        scopeGuard.requireVersion(versionId);
    }

    /** branch 를 만들고 고치고 PR 을 여닫는 것은 Semantic Layer Editor 의 일이다. */
    private static void requireEditor() {
        if (!AuthContext.hasRole(QuviRole.SL_EDITOR)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "Branch 와 PR 은 Semantic Layer Editor 가 다룹니다.");
        }
    }

    // ===== 사람 이름 — 화면이 userId 대신 이름을 그린다. 한 응답에 한 번만 읽는다. =====

    private <T> List<WithNames<T>> named(List<T> items, Function<T, Stream<String>> people) {
        Map<String, String> all = userNames.namesOf(items.stream().flatMap(people).toList());
        return items.stream().map(i -> new WithNames<>(i, only(all, people.apply(i)))).toList();
    }

    private WithNames<SlReviewService.ReviewStatus> named(SlReviewService.ReviewStatus status) {
        return named(List.of(status), SlVersionController::peopleOf).get(0);
    }

    private static Map<String, String> only(Map<String, String> all, Stream<String> userIds) {
        return userIds.filter(Objects::nonNull).filter(all::containsKey).distinct()
                .collect(Collectors.toMap(Function.identity(), all::get));
    }

    private static Stream<String> peopleOf(LayerVersion v) {
        return Stream.of(v.getCreatedBy(), v.getPrOpenedBy(), v.getMergedBy(), v.getClosedBy());
    }

    private static Stream<String> peopleOf(MainCommitView c) {
        MainCommitView.Provenance p = c.provenance();
        if (p == null) {
            return Stream.of(c.createdBy());
        }
        return Stream.of(Stream.of(c.createdBy(), p.mergedBy()), listOf(p.proposers()), reviewersOf(p.reviews()))
                .flatMap(Function.identity());
    }

    private static Stream<String> peopleOf(SlReviewService.MyPullRequest pr) {
        return Stream.concat(reviewersOf(pr.reviews()), Stream.ofNullable(pr.declined()).map(ReviewView::reviewerId));
    }

    private static Stream<String> peopleOf(SlReviewService.ReviewStatus st) {
        Stream<String> owners = st.ownerRequirements() == null ? Stream.empty()
                : st.ownerRequirements().stream().flatMap(o -> listOf(o.owners()));
        return Stream.of(listOf(st.proposers()), owners, reviewersOf(st.reviews())).flatMap(Function.identity());
    }

    private static Stream<String> reviewersOf(List<ReviewView> reviews) {
        return reviews == null ? Stream.empty() : reviews.stream().map(ReviewView::reviewerId);
    }

    private static Stream<String> listOf(List<String> ids) {
        return ids == null ? Stream.empty() : ids.stream();
    }
}
