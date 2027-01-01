package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.service.sl.LayerVersionTextLimits;
import com.daquv.quvi.service.sl.SemanticTablePhysicalTables;
import com.daquv.quvi.service.sl.SlDiffMemo;
import com.daquv.quvi.service.sl.SlJoinEndpoints;
import com.daquv.quvi.service.sl.SlTableOwnerService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.UnverifiedTables;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.MainCommitView;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.entity.SlTableOwner;
import com.daquv.quvi.entity.SlPrReview;
import com.daquv.quvi.dto.sl.ReviewView;
import com.daquv.quvi.entity.SlReviewVerdict;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.repository.SlPrReviewRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.user.UserRoleService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Semantic Layer PR 의 승인 — 판정을 받고, merge 가 설 수 있는지 잰다.
 *
 * <p>invariant: 제안자는 자기 PR 을 승인하지 못한다. 제안자는 branch 를 만든 사람, 그 branch 에 쓴 사람, PR 을 연
 * 사람이다 — agent·MCP 가 고친 변경도 그것을 시킨 사람의 이름으로 branch 에 앉으므로 같은 규칙을 탄다. 자기 PR 을
 * merge 하는 것은 Semantic Layer Maintainer 만 하고, 그때는 다른 사람의 승인을 기다리지 않는다 — 둘째 사람을
 * 요구할지는 Universe 설정이 아니라 그 사람이 Approver 냐 Maintainer 냐로 정해진다.
 *
 * <p>invariant: 남의 PR 의 merge 는 (1) Semantic Layer Approver·Maintainer 한 명의 승인이 있고, (2) 바뀌는
 * Semantic Table 에 오너가 있으면 그 오너 중 한 명의 승인이 있고, (3) 남아 있는 변경 요청이 없을 때만 선다.
 * Maintainer 의 자기 PR 은 (1) 을 건너뛰고 (2)·(3) 은 그대로 받는다 — 혼자 넣는 신뢰와 그 Semantic Table 주인의
 * 동의는 다른 것이다.
 *
 * <p>invariant: 승인은 그 열림의 것만 센다. 변경 요청은 열림을 넘어 남고, 요청한 사람이 새 판정을 남겨야 풀린다.
 * 판정을 남긴 사람이 이 PR 에 새 판정을 남길 수 없게 되면(계정이 지워졌거나, 다른 Universe 에 섰거나, 판정할 역할·오너
 * 자리를 잃었으면) 그 판정은 승인이든 변경 요청·닫기든 더 세지 않는다 — 판정 목록에 그 까닭이 붙는다.
 *
 * <p>invariant: 남의 PR 을 merge 하지 않고 끝내는 것은 Semantic Layer Maintainer 의 닫기 하나다 — 이유를 든
 * {@link SlReviewVerdict#DECLINED} 줄이 그 기록이다. 닫기는 변경 요청과 같이 열림을 넘어 남는다: 제안자가 다시 열어
 * 올린 PR 도 닫은 사람이 새 판정을 남길 때까지 merge 되지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlReviewService {

    /** review_comment 의 폭 — Oracle 은 바이트로 잰다. */
    private static final int MAX_COMMENT_BYTES = 1000;
    /** 남의 PR 에 필요한 승인 수. Universe 마다 고르는 값이 아니다 — 둘째 사람을 요구할지는 역할이 정한다. */
    static final int REQUIRED_APPROVALS = 1;

    private final LayerVersionRepository versionRepository;
    private final PrSelectedEntryRepository prSelectedEntryRepository;
    private final SlPrReviewRepository reviewRepository;
    private final SlTableOwnerRepository ownerRepository;
    private final UserRepository userRepository;
    private final UserRoleService userRoleService;
    private final SettingService settingService;
    private final SlVersionQueryService queryService;
    private final SlMergeCheckService mergeCheckService;
    private final SlJoinEndpoints joinEndpoints;
    private final SemanticTableRepository tableRepository;
    private final SemanticJoinRepository joinRepository;
    private final SlBranchWriters branchWriters;
    private final SemanticTablePhysicalTables physicalTables;

    /** 오너 승인이 필요한 Semantic Table 하나. {@code dbName}·{@code schemaName} 은 오너 행에 적힌 그대로다 — 비면 소스의 기본값. */
    public record OwnerRequirement(Long sourceId, String dbName, String schemaName, String tableName,
                                   List<String> owners, boolean satisfied) {
    }

    /**
     * PR 이 지금 merge 될 수 있는가와, 안 되면 왜인가. {@code blockers} 가 비어 있어야 merge 가 선다.
     * {@code canReview}·{@code canMerge} 는 이 답을 물은 사람 기준이고, {@code requiredApprovals} 도 그렇다 —
     * Maintainer 가 자기 PR 을 보면 0 이다.
     */
    public record ReviewStatus(Long versionId, List<String> proposers, int requiredApprovals, int approvals,
                               List<OwnerRequirement> ownerRequirements, List<ReviewView> reviews,
                               List<String> blockers, boolean canReview, boolean canMerge, boolean canDecline) {
    }

    /**
     * 묻는 사람이 제안자인 PR 하나 — 열려 있거나 Maintainer 가 닫은 것. {@code reviews} 는 사람마다 마지막 판정이고
     * {@code declined} 는 닫힌 PR 의 닫은 판정(열린 PR 이면 {@code null} — 다시 열어 올린 PR 의 앞선 닫기는
     * {@code reviews} 에 있다)이다. 화면이 이것으로 "내 PR 에 답이 왔다" 를 알린다 —
     * 제품에는 사람에게 닿는 알림 채널이 없다.
     */
    public record MyPullRequest(Long versionId, String branchName, String prTitle, LayerVersionStatus status,
                                LocalDateTime prCreatedAt, List<ReviewView> reviews, ReviewView declined) {
    }

    // ── 판정 받기 ────────────────────────────────────────────────────────────

    @Transactional
    public ReviewStatus review(Long branchVersionId, SlReviewVerdict verdict, String comment) {
        // 권한 판정과 끝의 status() 가 같은 두 version 의 diff 를 다시 부르므로 이 요청 안에서는 한 번만 계산한다.
        try (SlDiffMemo.Scope diffMemo = SlDiffMemo.open()) {
            return doReview(branchVersionId, verdict, comment);
        }
    }

    private ReviewStatus doReview(Long branchVersionId, SlReviewVerdict verdict, String comment) {
        LayerVersion branch = requireOpenPr(branchVersionId);
        String reviewer = AuthContext.getCurrentUserId();
        if (proposersOf(branch).contains(reviewer)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이 PR 의 제안자는 승인하거나 변경을 요청할 수 없습니다.");
        }
        boolean isOwner = ownersTouched(branch, null).owners().stream().anyMatch(m -> m.owners().contains(reviewer));
        if (!viewerCanApprove() && !isOwner) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "Semantic Layer Approver·Maintainer 이거나 바뀌는 Semantic Table 의 Semantic Table Owner 여야 판정할 수 있습니다.");
        }
        // 닫기는 판정이 아니라 PR 의 끝이다 — 여기로 받으면 branch 는 열린 채 DECLINED 줄만 선다.
        if (verdict != SlReviewVerdict.APPROVED && verdict != SlReviewVerdict.CHANGES_REQUESTED) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "판정(APPROVED·CHANGES_REQUESTED)이 필요합니다.");
        }
        String trimmed = trimComment(comment);
        reviewRepository.save(SlPrReview.builder()
                .versionId(branchVersionId)
                .prOpenedAt(branch.getPrCreatedAt())
                .reviewerId(reviewer)
                .verdict(verdict)
                .comment(trimmed)
                .build());
        log.info("PR 판정: branch={}, reviewer={}, verdict={}", branch.getBranchName(), reviewer, verdict);
        return status(branchVersionId);
    }

    /**
     * PR 을 merge 하지 않고 닫기 전에 부른다 — 닫는 사람·이유를 남긴다. branch 를 닫는 것은 호출자 몫이다.
     * 제안자는 닫지 않고 취소한다: 자기 PR 이면 되돌려 고칠 길이 있다.
     */
    @Transactional
    public void recordDecline(LayerVersion branch, String reason) {
        if (branch.getStatus() != LayerVersionStatus.PR_OPEN) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "열린 PR 이 아닙니다.");
        }
        String actor = AuthContext.getCurrentUserIdOrNull();
        if (actor == null || !AuthContext.hasRole(QuviRole.SL_MAINTAINER)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "남의 PR 을 닫는 것은 Semantic Layer Maintainer 만 합니다 — 고칠 것이 있으면 변경을 요청하세요.");
        }
        if (proposersOf(branch).contains(actor)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "자기 PR 은 닫지 않고 취소합니다.");
        }
        String trimmed = trimComment(reason);
        if (trimmed == null) {
            // 제안자가 이 PR 이 왜 끝났는지 아는 길은 이 이유 하나다.
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "PR 을 닫는 이유가 필요합니다.");
        }
        reviewRepository.save(SlPrReview.builder()
                .versionId(branch.getVersionId())
                .prOpenedAt(branch.getPrCreatedAt())
                .reviewerId(actor)
                .verdict(SlReviewVerdict.DECLINED)
                .comment(trimmed)
                .build());
        log.info("PR 닫음: branch={}, by={}", branch.getBranchName(), actor);
    }

    private static String trimComment(String comment) {
        String trimmed = comment == null || comment.isBlank() ? null : comment.strip();
        LayerVersionTextLimits.requireWithinBytes(trimmed, MAX_COMMENT_BYTES, "의견");
        return trimmed;
    }

    // ── 판정 읽기 ────────────────────────────────────────────────────────────

    /** 묻는 사람이 제안자인 PR — 열린 것과 Maintainer 가 닫은 것. 닫힌 PR 은 그 branch 를 지우면 여기서 빠진다. */
    @Transactional(readOnly = true)
    public List<MyPullRequest> myPullRequests(Long universeId) {
        String viewer = AuthContext.getCurrentUserIdOrNull();
        List<MyPullRequest> mine = new ArrayList<>();
        if (viewer == null) {
            return mine;
        }
        List<LayerVersion> candidates = new ArrayList<>(versionRepository.findByUniverseIdAndStatusOrderByPrCreatedAtDesc(
                universeId, LayerVersionStatus.PR_OPEN));
        // 닫힌 branch 중 PR 이었던 것만 — PR 없이 닫힌 branch 는 답할 판정이 없다.
        candidates.addAll(versionRepository.findByUniverseIdAndStatusOrderByPrCreatedAtDesc(
                universeId, LayerVersionStatus.CLOSED).stream().filter(v -> v.getPrCreatedAt() != null).toList());
        for (LayerVersion branch : candidates) {
            Set<String> proposers = proposersOf(branch);
            if (!proposers.contains(viewer)) {
                continue;
            }
            List<ReviewView> reviews = branch.getStatus() == LayerVersionStatus.PR_OPEN
                    ? reviewsWithLapse(branch, proposers)
                    : reviewsOf(branch);
            // 닫은 것은 마지막 거절이다 — 거절은 다시 열어도 남아(SV-I21) 거절이 여럿일 수 있고, 앞의 것을 고르면 제안자가 옛
            // 사유를 읽는다. 앞의 거절들은 사람별 판정 목록에 그대로 있다.
            ReviewView declined = branch.getStatus() != LayerVersionStatus.CLOSED ? null : reviews.stream()
                    .filter(r -> r.verdict() == SlReviewVerdict.DECLINED)
                    .max(Comparator.comparing(ReviewView::reviewedAt, Comparator.nullsFirst(Comparator.naturalOrder())))
                    .orElse(null);
            if (branch.getStatus() == LayerVersionStatus.CLOSED && declined == null) {
                continue;
            }
            mine.add(new MyPullRequest(branch.getVersionId(), branch.getBranchName(), branch.getPrTitle(),
                    branch.getStatus(), branch.getPrCreatedAt(), reviews, declined));
        }
        return mine;
    }

    /**
     * 열린 PR 이면 그 PR 의 판정이고, 아직 PR 이 아닌 branch 면 묻는 사람이 지금 PR 을 연다고 칠 때의 판정이다 —
     * 그 사람이 제안자에 들고, 바뀌는 항목 전부로 오너 요건을 잰다.
     */
    @Transactional(readOnly = true)
    public ReviewStatus status(Long branchVersionId) {
        // 오너 요건과 Unverified Semantic Table 검사가 각자 같은 두 version 의 diff 를 부른다.
        try (SlDiffMemo.Scope diffMemo = SlDiffMemo.open()) {
            return doStatus(branchVersionId);
        }
    }

    private ReviewStatus doStatus(Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        String viewer = AuthContext.getCurrentUserIdOrNull();
        if (branch.getStatus() == LayerVersionStatus.ACTIVE && !MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            return evaluate(branch, List.of(), viewer, proposersIfOpenedBy(branch, viewer));
        }
        requireOpenPr(branchVersionId);
        return evaluate(branch, null, viewer, proposersOf(branch));
    }

    /**
     * PR 을 열고 같은 자리에서 merge 하기 전에 부른다 — 열기 전에 재서, 막히면 PR 도 열지 않는다. 그 사람이 제안자가
     * 되므로 자기 PR 을 들이는 Maintainer 의 요건(오너 승인·변경 요청)만 남는다.
     *
     * @param selectedEntries PR 에 담을 항목. 오너 요건을 이것과 그 의존 항목으로 잰다
     */
    @Transactional(readOnly = true)
    public void requireDirectlyMergeable(Long branchVersionId, Collection<String> selectedEntries) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        String merger = AuthContext.getCurrentUserIdOrNull();
        if (merger == null || !AuthContext.hasRole(QuviRole.SL_MAINTAINER)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "main 은 승인된 PR 로만 바뀝니다. 바로 들이는 것은 Semantic Layer Maintainer 만 합니다 — "
                            + "PR 을 열고 Semantic Layer Approver 의 승인을 받은 뒤 merge 하세요.");
        }
        ReviewStatus status = evaluate(branch, selectedEntries, merger, proposersIfOpenedBy(branch, merger));
        if (!status.blockers().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "바로 merge 할 수 없습니다 — PR 을 여세요: " + String.join(" / ", status.blockers()));
        }
    }

    /**
     * merge 직전에 부른다. 부분 merge 면 고른 항목과 그 의존 항목으로 오너 요건을 잰다 — 반영되지 않는 Semantic Table 의 오너를
     * 기다릴 이유가 없다. 승인 수와 변경 요청은 PR 전체에 걸린다.
     *
     * @param selectedEntries {@code null} 이면 PR 이 고정한 선택 전부
     */
    @Transactional(readOnly = true)
    public void requireMergeable(Long branchVersionId, Collection<String> selectedEntries) {
        LayerVersion branch = requireOpenPr(branchVersionId);
        String merger = AuthContext.getCurrentUserIdOrNull();
        if (merger == null || !viewerCanApprove()) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "merge 는 Semantic Layer Approver·Maintainer 만 할 수 있습니다.");
        }
        ReviewStatus status = evaluate(branch, selectedEntries, merger, proposersOf(branch));
        if (status.proposers().contains(merger) && !AuthContext.hasRole(QuviRole.SL_MAINTAINER)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이 PR 의 제안자는 merge 할 수 없습니다 — Semantic Layer Maintainer 만 자기 PR 을 들입니다.");
        }
        if (!status.blockers().isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "아직 merge 할 수 없습니다: " + String.join(" / ", status.blockers()));
        }
    }

    /**
     * PR 취소 전에 부른다. 취소는 그 branch 의 제안자만 한다 — 남이 취소하면 그 PR 의 선택과 이 열림의 승인을 걷어내게 된다.
     */
    @Transactional(readOnly = true)
    public void requireProposerToCancel(LayerVersion branch) {
        String actor = AuthContext.getCurrentUserIdOrNull();
        // 사람이 없는 경로(기동·스케줄러)는 이 판정 밖이다 — 요청은 언제나 사람을 싣고 온다.
        if (actor != null && !proposersOf(branch).contains(actor)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "PR 은 그 제안자만 취소할 수 있습니다 — 고칠 것이 있으면 변경을 요청하고, 들이지 않을 PR 은 "
                            + "Semantic Layer Maintainer 가 닫습니다.");
        }
    }

    /**
     * 닫힌 branch 를 다시 열기 전에 부른다. Maintainer 가 닫은 PR 은 그 제안자만 다시 연다 — 닫기의 답을 받은 사람이
     * 고칠지 정한다. PR 이 아니었던 닫힌 branch(사람·규칙이 닫은 것)는 여기서 막지 않는다.
     */
    @Transactional(readOnly = true)
    public void requireProposerToReopen(Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        // 열린 PR 이 닫히는 길은 Maintainer 의 닫기뿐이라, 닫힌 branch 가 PR 칸을 들고 있으면 닫힌 PR 이다.
        if (branch.getStatus() != LayerVersionStatus.CLOSED || branch.getPrCreatedAt() == null) {
            return;
        }
        String actor = AuthContext.getCurrentUserIdOrNull();
        if (actor != null && !proposersOf(branch).contains(actor)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "Semantic Layer Maintainer 가 닫은 PR 은 그 제안자만 다시 열 수 있습니다.");
        }
    }

    /** version 을 지울 때 함께 지운다. */
    @Transactional
    public void deleteForVersion(Long versionId) {
        reviewRepository.deleteByVersionId(versionId);
    }

    /** main 이력에 commit 마다 어느 PR 에서 왔는지(제안자·판정·merge 한 사람)를 붙인다. */
    @Transactional(readOnly = true)
    public List<MainCommitView> listMainHistoryWithProvenance(Long universeId) {
        return queryService.listMainHistory(universeId).stream()
                .map(commit -> MainCommitView.of(commit, provenanceOf(commit)))
                .toList();
    }

    /**
     * main commit 이 어느 PR 에서 왔는가. merge 된 branch 행이 남아 있을 때만 답하고, 그 행이 지워졌거나
     * (merge 가 아니라) 전진·revert·첫 commit 이면 {@code null} — 그때 출처는 비었거나 main commit 이다.
     */
    private MainCommitView.Provenance provenanceOf(LayerVersion mainCommit) {
        if (mainCommit.getSourceVersionId() == null) {
            return null;
        }
        return versionRepository.findById(mainCommit.getSourceVersionId())
                .filter(v -> v.getStatus() == LayerVersionStatus.MERGED && !MAIN_BRANCH_NAME.equals(v.getBranchName()))
                .map(branch -> new MainCommitView.Provenance(branch.getVersionId(), branch.getBranchName(),
                        branch.getPrTitle(), List.copyOf(proposersOf(branch)), reviewsOf(branch),
                        branch.getMergedBy(), branch.getMergedAt()))
                .orElse(null);
    }

    /** 세는 판정, 사람마다 마지막 것 — 열려 있든 닫혔든 같은 규칙으로 읽는다. */
    private List<ReviewView> reviewsOf(LayerVersion branch) {
        List<ReviewView> views = new ArrayList<>();
        for (SlPrReview review : latestReviews(branch).values()) {
            boolean approver = holdsApprover(review.getReviewerId());
            views.add(new ReviewView(review.getReviewerId(), review.getVerdict(), review.getComment(),
                    review.getReviewedAt(), approver, List.of(), null));
        }
        return views;
    }

    /**
     * 열린 PR 의 판정을 {@link #status} 와 같은 잣대로 lapse 까지 재서 읽는다 — 제안자의 PR 목록이 더 세지 않는 변경
     * 요청·닫기를 남은 반대로 보이지 않게. {@code ownerOf} 는 채우지 않는다.
     */
    private List<ReviewView> reviewsWithLapse(LayerVersion branch, Set<String> proposers) {
        List<ReviewView> views = new ArrayList<>();
        // 바뀌는 Semantic Table 의 오너를 재려면 diff 를 불러야 한다 — 모두 Approver 면 부르지 않는다.
        Set<String> ownersWhoMayReview = null;
        for (SlPrReview review : latestReviews(branch).values()) {
            String reviewerId = review.getReviewerId();
            boolean approver = holdsApprover(reviewerId);
            String lapsed = null;
            if (!proposers.contains(reviewerId)) {
                if (!approver && ownersWhoMayReview == null) {
                    ownersWhoMayReview = ownersWhoMayReview(branch, null, ownersTouched(branch, null).owners());
                }
                // Approver 면 위에서 오너를 재지 않아 ownersWhoMayReview 가 null 이다 — whyItNoLongerCounts 도 Approver 면 owner 를 보지 않는다.
                lapsed = whyItNoLongerCounts(branch, reviewerId, approver,
                        !approver && ownersWhoMayReview.contains(reviewerId));
            }
            views.add(new ReviewView(reviewerId, review.getVerdict(), review.getComment(), review.getReviewedAt(),
                    approver, List.of(), lapsed));
        }
        return views;
    }

    private Map<String, SlPrReview> latestReviews(LayerVersion branch) {
        Map<String, SlPrReview> latest = new LinkedHashMap<>();
        for (SlPrReview review : reviewRepository.findByVersionIdOrderBySlPrReviewIdAsc(branch.getVersionId())) {
            latest.remove(review.getReviewerId());
            latest.put(review.getReviewerId(), review);
        }
        // 취소 전 열림의 승인은 새 선택을 승인하지 않는다. 변경 요청과 닫기는 남긴다 — 열림과 함께 지우면 취소(닫힌 PR
        // 은 다시 열기)했다 다시 여는 것만으로(바로 들이는 한 걸음도 PR 을 새로 연다) 반대가 걷힌다.
        latest.values().removeIf(review -> !standsAcrossOpenings(review.getVerdict())
                && !sameOpening(review.getPrOpenedAt(), branch.getPrCreatedAt()));
        return latest;
    }

    private static boolean standsAcrossOpenings(SlReviewVerdict verdict) {
        return verdict == SlReviewVerdict.CHANGES_REQUESTED || verdict == SlReviewVerdict.DECLINED;
    }

    private ReviewStatus evaluate(LayerVersion branch, Collection<String> selectedEntries, String viewer,
                                  Set<String> proposers) {
        boolean viewerIsProposer = viewer != null && proposers.contains(viewer);
        boolean viewerCanApprove = viewerCanApprove();
        // Maintainer 가 자기 PR 을 보면 둘째 사람의 승인은 요건이 아니다. 오너 요건과 변경 요청은 그대로다.
        boolean selfMerge = viewerIsProposer && AuthContext.hasRole(QuviRole.SL_MAINTAINER);
        int required = selfMerge ? 0 : REQUIRED_APPROVALS;

        Map<String, SlPrReview> latest = latestReviews(branch);

        TouchedOwners touched = ownersTouched(branch, selectedEntries);
        List<OwnedTable> owners = touched.owners();
        Set<String> approverIds = new LinkedHashSet<>();
        for (String reviewerId : latest.keySet()) {
            if (holdsApprover(reviewerId)) {
                approverIds.add(reviewerId);
            }
        }

        int approvals = 0;
        List<String> blockers = new ArrayList<>();
        List<ReviewView> views = new ArrayList<>();
        Set<String> countedApprovals = new LinkedHashSet<>();
        Set<String> ownersWhoMayReview = null;
        for (SlPrReview review : latest.values()) {
            String reviewerId = review.getReviewerId();
            boolean approver = approverIds.contains(reviewerId);
            List<String> ownerOf = owners.stream()
                    .filter(m -> m.owners().contains(reviewerId))
                    .map(OwnedTable::label)
                    .toList();
            String lapsed = null;
            if (!proposers.contains(reviewerId)) {
                if (ownersWhoMayReview == null) {
                    ownersWhoMayReview = ownersWhoMayReview(branch, selectedEntries, owners);
                }
                lapsed = whyItNoLongerCounts(branch, reviewerId, approver, ownersWhoMayReview.contains(reviewerId));
            }
            views.add(new ReviewView(reviewerId, review.getVerdict(), review.getComment(), review.getReviewedAt(),
                    approver, ownerOf, lapsed));
            if (proposers.contains(reviewerId) || lapsed != null) {
                continue;
            }
            if (review.getVerdict() == SlReviewVerdict.CHANGES_REQUESTED) {
                blockers.add(reviewerId + " 님이 변경을 요청했습니다");
            } else if (review.getVerdict() == SlReviewVerdict.DECLINED) {
                blockers.add(reviewerId + " 님이 앞서 이 PR 을 닫았습니다 — 그 사람이 새 판정을 남겨야 합니다");
            } else if (review.getVerdict() == SlReviewVerdict.APPROVED) {
                countedApprovals.add(reviewerId);
                if (approver) {
                    approvals++;
                }
            }
        }
        if (approvals < required) {
            blockers.add("Semantic Layer Approver·Maintainer 승인 " + approvals + "/" + required);
        }

        List<OwnerRequirement> ownerRequirements = new ArrayList<>();
        for (OwnedTable table : owners) {
            Set<String> tableOwners = table.owners();
            // 오너가 제안했으면 그 Semantic Table 에 대한 오너의 동의는 이미 있다 — 승인자 요건은 그대로 남는다.
            // 오너 행은 사람이 다른 Universe 로 옮겨도 남으므로, 오너인지보다 그 승인이 아직 세는지를 본다.
            boolean satisfied = tableOwners.stream().anyMatch(proposers::contains)
                    || tableOwners.stream().anyMatch(countedApprovals::contains);
            ownerRequirements.add(new OwnerRequirement(table.sourceId(), table.dbName(), table.schemaName(),
                    table.tableName(), List.copyOf(tableOwners), satisfied));
            if (!satisfied) {
                blockers.add(table.label() + " 의 Semantic Table Owner 승인 대기");
            }
        }
        for (String table : unverifiedTablesApplied(branch, selectedEntries)) {
            blockers.add("Unverified Semantic Table '" + table + "' 는 main 에 들일 수 없습니다 — DB 에 연결한 뒤 Import Tables from DB 로 확인하세요");
        }
        for (String expr : touched.unresolvedJoins()) {
            blockers.add("Join 이 닿는 Semantic Table 을 가리지 못해 Semantic Table Owner 요건을 잴 수 없습니다 — Join 을 고치세요: " + expr);
        }

        boolean viewerIsOwner = viewer != null && owners.stream().anyMatch(m -> m.owners().contains(viewer));
        boolean canReview = viewer != null && !viewerIsProposer && (viewerCanApprove || viewerIsOwner);
        boolean canMerge = viewer != null && viewerCanApprove && (selfMerge || !viewerIsProposer) && blockers.isEmpty();
        boolean canDecline = viewer != null && !viewerIsProposer && branch.getStatus() == LayerVersionStatus.PR_OPEN
                && AuthContext.hasRole(QuviRole.SL_MAINTAINER);
        return new ReviewStatus(branch.getVersionId(), List.copyOf(proposers), required, approvals,
                ownerRequirements, views, blockers, canReview, canMerge, canDecline);
    }

    /** 판정을 남긴 사람이 이 PR 에 새 판정을 남길 수 없으면 그 까닭, 남길 수 있으면 {@code null}. */
    // 변경 요청·닫기는 남긴 사람만 걷는다. 판정할 수 없게 된 사람의 것을 세면 PR 을 취소하고 다시 열어도, Maintainer 도
    // 풀지 못해 branch 를 새로 만들 수밖에 없다. 승인도 같은 잣대다 — 지금 판정할 수 없는 사람의 승인이 승인자·오너
    // 요건을 채우면 안 된다. 잣대는 판정을 받는 쪽(doReview 와 검토 표면의 Universe 게이트)과 같다.
    private String whyItNoLongerCounts(LayerVersion branch, String reviewerId, boolean approver, boolean owner) {
        Optional<User> user = userRepository.findLive(reviewerId);
        if (user.isEmpty()) {
            return "계정이 지워져 이 판정은 더 세지 않습니다";
        }
        if (!Objects.equals(settingService.effectiveUniverseId(user.get().getUniverseId()), branch.getUniverseId())) {
            return "다른 Universe 에 서 있어 이 판정은 더 세지 않습니다";
        }
        if (approver) {
            return null;
        }
        if (!owner) {
            return "Semantic Layer Approver·Maintainer 도, 바뀌는 Semantic Table 의 Semantic Table Owner 도 아니어서 이 판정은 더 세지 않습니다";
        }
        // 오너 행은 역할을 거둬도 남는다 — 오너 자리만 보면 판정 표면에 닿지 못하는 사람의 승인이 오너 요건을 채운다.
        if (!SlTableOwnerService.canJudgePr(userRoleService.rolesOf(user.get()))) {
            return "Semantic Table Owner 이지만 PR 을 판정할 역할(Semantic Layer Editor 이상이나 Universe Admin)이 없어 이 판정은 더 세지 않습니다";
        }
        return null;
    }

    /** 이 PR 에 판정을 남길 수 있는 Semantic Table Owner — doReview 처럼 PR 이 고정한 선택 전부로 잰다. */
    private Set<String> ownersWhoMayReview(LayerVersion branch, Collection<String> selectedEntries,
                                           List<OwnedTable> owners) {
        // 부분 merge 가 고른 항목만으로 재면, 고르지 않은 Semantic Table 의 오너가 남긴 변경 요청이 그 merge 에서 빠진다.
        List<OwnedTable> reviewable = selectedEntries != null && branch.getStatus() == LayerVersionStatus.PR_OPEN
                ? ownersTouched(branch, null).owners()
                : owners;
        Set<String> ids = new LinkedHashSet<>();
        reviewable.forEach(table -> ids.addAll(table.owners()));
        return ids;
    }

    /**
     * 이 branch 에 PR 을 새로 열 시각. 앞 열림을 단 판정이 있는 초에는 열지 않는다 — 열림은 초 단위로 가려서
     * ({@link #sameOpening}), 같은 초 안에 취소하고 다른 선택으로 다시 연 PR(API·agent 는 그 간격에 연다)이 앞 열림의
     * 승인을 이어받는다. 그때는 그 다음 정각 초로 민다.
     */
    @Transactional(readOnly = true)
    public LocalDateTime nextOpeningAt(Long branchVersionId) {
        LocalDateTime opening = LocalDateTime.now();
        for (SlPrReview review : reviewRepository.findByVersionIdOrderBySlPrReviewIdAsc(branchVersionId)) {
            LocalDateTime earlier = review.getPrOpenedAt().truncatedTo(ChronoUnit.SECONDS);
            if (!opening.truncatedTo(ChronoUnit.SECONDS).isAfter(earlier)) {
                // 정각 초라 초 미만을 반올림하는 DBMS 에서도 저장된 값이 다음 초로 넘어가지 않는다.
                opening = earlier.plusSeconds(1);
            }
        }
        return opening;
    }

    /**
     * 같은 열림인가 — 초 단위로 견준다. 시각 정밀도가 DBMS 마다 달라(초에서 나노초까지) 저장된 값과 메모리의
     * 값이 같음으로 맞지 않는다. 열림이 초를 나눠 갖지 않는 것은 {@link #nextOpeningAt} 이 지킨다.
     */
    private static boolean sameOpening(LocalDateTime reviewed, LocalDateTime opened) {
        return reviewed != null && opened != null
                && reviewed.truncatedTo(ChronoUnit.SECONDS).equals(opened.truncatedTo(ChronoUnit.SECONDS));
    }

    private boolean holdsApprover(String userId) {
        return userRepository.findLive(userId)
                .map(u -> canApprove(userRoleService.rolesOf(u)))
                .orElse(false);
    }

    /** 답을 물은 사람(현재 인증)이 남의 PR 을 승인·merge 할 수 있는 역할인가. */
    private static boolean viewerCanApprove() {
        return AuthContext.hasRole(QuviRole.SL_APPROVER);
    }

    static boolean canApprove(Set<QuviRole> roles) {
        return roles.contains(QuviRole.SL_APPROVER);
    }

    private LayerVersion requireOpenPr(Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (branch.getStatus() != LayerVersionStatus.PR_OPEN) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "열린 PR 이 아닙니다.");
        }
        return branch;
    }

    private Set<String> proposersIfOpenedBy(LayerVersion branch, String opener) {
        Set<String> proposers = proposersOf(branch);
        if (opener != null) {
            proposers.add(opener);
        }
        return proposers;
    }

    private Set<String> proposersOf(LayerVersion branch) {
        Set<String> proposers = new LinkedHashSet<>();
        if (branch.getCreatedBy() != null) {
            proposers.add(branch.getCreatedBy());
        }
        proposers.addAll(branchWriters.writersOf(branch.getVersionId()));
        if (branch.getPrOpenedBy() != null) {
            proposers.add(branch.getPrOpenedBy());
        }
        return proposers;
    }

    // ── 바뀌는 Semantic Table 과 그 오너 ────────────────────────────────────────────────

    /** 오너가 있는 물리 테이블 하나와 그 오너들. 이름은 오너 행에 적힌 그대로다 — 같은 테이블인지는 좌표로 이미 갈랐다. */
    private record OwnedTable(Long sourceId, String dbName, String schemaName, String tableName, Set<String> owners) {
        String label() {
            StringBuilder label = new StringBuilder();
            if (dbName != null) label.append(dbName).append('.');
            if (schemaName != null) label.append(schemaName).append('.');
            return label.append(tableName).toString();
        }
    }

    /** @param unresolvedJoins 닿는 Semantic Table 을 가리지 못한 Join 의 name — 오너 요건을 잴 수 없어 merge 를 막는다 */
    private record TouchedOwners(List<OwnedTable> owners, List<String> unresolvedJoins) {
    }

    /**
     * 반영될 항목이 닿는 Semantic Table 중 오너가 있는 것과 그 오너들. Semantic Table·Semantic Column·Access Rule 은 자기 Semantic Table 에,
     * Join 은 양쪽 Semantic Table 에 닿는다. Expression 처럼 Semantic Table 하나로 귀속되지 않는 항목은 오너 요건을 만들지
     * 않는다 — 승인자 요건만 받는다. Semantic Table 과 오너는 물리 테이블 좌표로 맞춘다 — 한 소스의 다른 schema 에 있는
     * 같은 이름 테이블은 서로의 오너를 부르지 않는다.
     */
    // merge 가 반영 뒤에 거부하는 것(UnverifiedTables#rejectIfAny)을 화면이 누르기 전에 보이려는 사본이다. 판정의 정본은
    // merge 쪽이라 여기서 빠뜨려도 main 에 들어가지는 않는다.
    private List<String> unverifiedTablesApplied(LayerVersion branch, Collection<String> selectedEntries) {
        List<String> names = new ArrayList<>();
        for (SlDiffResult.DiffEntry entry : appliedEntries(branch, selectedEntries).entries()) {
            if (entry.getCategory() != DiffCategory.TABLE || entry.getStatus() == DiffStatus.DELETED) continue;
            if (entry.newValueOf(SemanticTable.UNVERIFIED_FIELD) != null) names.add(entry.getName());
        }
        return names;
    }

    /** @param baseVersionId 항목 diff 의 출발 version — 지운 항목은 거기에만 있다 */
    private record AppliedEntries(Long baseVersionId, List<SlDiffResult.DiffEntry> entries) {
    }

    /** merge 가 반영할 항목 — 고른 것이 없으면(PR 이 아닌 branch) 바뀐 항목 전부, 있으면 그것과 그 의존 항목이다. */
    // merge 는 merge base→branch diff 를 들인다. 지금의 main 과 견주면 main 이 fork 뒤에 들인 변경이 거꾸로 섞여,
    // merge 가 건드리지 않는 Semantic Table 의 오너를 요구하고 바로 merge 를 감춘다.
    private AppliedEntries appliedEntries(LayerVersion branch, Collection<String> selectedEntries) {
        LayerVersion currentMain = queryService.getMainVersion(branch.getUniverseId());
        Long baseId = mergeCheckService.resolveMergeBase(branch, currentMain);
        SlDiffResult diff = mergeCheckService.computeMergeDiff(branch, currentMain);
        List<SlDiffResult.DiffEntry> entries = diff.getEntries() == null ? List.of() : diff.getEntries();
        PrSelectionMatcher selection = selectedEntries != null
                ? PrSelectionMatcher.ofPlainKeys(selectedEntries)
                : PrSelectionMatcher.ofStored(prSelectedEntryRepository.findByVersionId(branch.getVersionId()));
        if (selection.isEmpty()) {
            return new AppliedEntries(baseId, entries);
        }
        // merge 는 고른 항목에 그 의존 항목을 더해 반영한다 — 지운 Semantic Table 이 끌고 오는 Join 의 반대편 Semantic Table 도 바뀐다.
        Set<String> applied = mergeCheckService.expandWithDependencies(
                selection.selectedAmong(entries.stream().map(SlMergeCheckService::entryKeyOf).toList()),
                entries, baseId, branch.getVersionId());
        return new AppliedEntries(baseId, entries.stream()
                .filter(e -> applied.contains(SlMergeCheckService.entryKeyOf(e)))
                .toList());
    }

    private TouchedOwners ownersTouched(LayerVersion branch, Collection<String> selectedEntries) {
        List<SlTableOwner> rows = ownerRepository.findByUniverseIdOrderByTableNameAscUserIdAsc(branch.getUniverseId());
        List<String> unresolvedJoins = new ArrayList<>();
        if (rows.isEmpty()) {
            return new TouchedOwners(List.of(), unresolvedJoins);
        }
        AppliedEntries applied = appliedEntries(branch, selectedEntries);
        Long baseId = applied.baseVersionId();

        SemanticTablePhysicalTables.Defaults defaults = physicalTables.defaults();
        Set<SemanticTablePhysicalTables.Coordinate> touched = new LinkedHashSet<>();
        Map<Long, List<SemanticTable>> tablesByVersion = new HashMap<>();
        for (SlDiffResult.DiffEntry entry : applied.entries()) {
            DiffCategory category = entry.getCategory();
            String name = entry.getName();
            if (name == null || category == null) {
                continue;
            }
            switch (category) {
                case TABLE, ACCESS_RULE -> {
                    touched.add(defaults.of(entry.getSourceId(), entry.getDbName(), entry.getSchemaName(), name));
                    // 항목은 바꾸기 전 좌표를 든다 — database·schema 를 옮긴 편집은 옮겨 간 테이블의 오너에게도 닿는다.
                    movedTo(entry, defaults).ifPresent(touched::add);
                }
                case COLUMN -> {
                    int dot = name.indexOf('.');
                    touched.add(defaults.of(entry.getSourceId(), entry.getDbName(), entry.getSchemaName(),
                            dot > 0 ? name.substring(0, dot) : name));
                }
                case JOIN -> {
                    // Join 항목의 이름은 name 이고 닿는 Semantic Table 은 expr 에서 읽는다. 지운 Join 은 merge base 에만 있다.
                    Long versionId = entry.getStatus() == DiffStatus.DELETED ? baseId : branch.getVersionId();
                    List<SemanticTablePhysicalTables.Coordinate> sides = joinRepository.findByVersionIdAndName(versionId, name)
                            .map(j -> joinEndpoints.tablesTouchedBy(versionId, j.getExpr(),
                                            tablesByVersion.computeIfAbsent(versionId, tableRepository::findByVersionIdOrderByNameAsc))
                                    .stream().map(defaults::of).toList())
                            .orElse(List.of());
                    if (sides.isEmpty()) {
                        unresolvedJoins.add(name);
                    }
                    touched.addAll(sides);
                }
                default -> { }
            }
        }
        Map<SemanticTablePhysicalTables.Coordinate, OwnedTable> result = new LinkedHashMap<>();
        for (SlTableOwner row : rows) {
            SemanticTablePhysicalTables.Coordinate table = SlTableOwnerService.tableOf(defaults, row);
            // 소스를 모르는 항목(소스 없이 남은 옛 semantic table)은 테이블 이름으로만 맞춘다 — 덜 거는 것보다 더 거는 쪽이 안전하다.
            boolean hit = touched.contains(table)
                    || touched.stream().anyMatch(k -> k.universeSourceId() == null && Objects.equals(k.table(), table.table()));
            if (hit) {
                result.computeIfAbsent(table, k -> new OwnedTable(row.getUniverseSourceId(), row.getDbName(),
                                row.getSchemaName(), row.getTableName(), new LinkedHashSet<>()))
                        .owners().add(row.getUserId());
            }
        }
        return new TouchedOwners(List.copyOf(result.values()), unresolvedJoins);
    }

    /** Semantic Table 항목이 database·schema 를 바꾼 편집이면 바꾼 뒤의 좌표. */
    private static Optional<SemanticTablePhysicalTables.Coordinate> movedTo(SlDiffResult.DiffEntry entry,
                                                                    SemanticTablePhysicalTables.Defaults defaults) {
        if (entry.getCategory() != DiffCategory.TABLE || entry.getChanges() == null) {
            return Optional.empty();
        }
        String db = entry.getDbName();
        String schema = entry.getSchemaName();
        boolean moved = false;
        for (SlDiffResult.FieldChange change : entry.getChanges()) {
            if (SemanticTable.DB_NAME_FIELD.name().equals(change.getField())) {
                db = change.getNewValue();
                moved = true;
            } else if (SemanticTable.SCHEMA_NAME_FIELD.name().equals(change.getField())) {
                schema = change.getNewValue();
                moved = true;
            }
        }
        return moved
                ? Optional.of(defaults.of(entry.getSourceId(), db, schema, entry.getName()))
                : Optional.empty();
    }
}
