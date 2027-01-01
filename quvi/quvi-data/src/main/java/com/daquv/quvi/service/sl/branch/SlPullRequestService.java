package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.service.sl.LayerVersionTextLimits;
import com.daquv.quvi.service.sl.SlDiffMemo;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.config.observability.StepTimings;
import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.PrSelectedEntry;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.util.Utf8Text;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pull Request 라이프사이클 — open / cancel / list / merge.
 *
 * <p>merge 는 승인이 선 PR 만 반영한다({@link SlReviewService#requireMergeable}). main 이 바뀌는 길은 이
 * 경로와 승인자의 revert 뿐이다 — 설치 흐름의 첫 들여오기는 예외로 그 자리에 적혀 있다.
 *
 * <p>⚠️ PR merge 는 branch status 를 <b>트랜잭션 안에서 ACTIVE 로 되돌린 뒤</b> {@link SlMergeService}
 * 의 merge/partialMerge 를 그대로 재활용한다 — merge 로직이 ACTIVE 를 전제하기 때문이다. 실패하면
 * 트랜잭션이 롤백돼 FROZEN 으로 돌아가므로, 이 전환을 트랜잭션 밖으로 빼지 말 것.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlPullRequestService {

    /**
     * {@code quvi_pr_selected_entry.entry_key} 는 v2.6.0 부터 표시 전용 라벨이다. 컬럼은
     * {@code VARCHAR(500)} 인데 그 500 이 PostgreSQL 에선 문자, Oracle 에선 바이트라 <b>바이트</b>
     * 기준으로 자른다 (바이트로 자르면 문자 수는 반드시 그 이하라 양쪽을 동시에 만족).
     */
    private static final int ENTRY_KEY_LABEL_MAX_BYTES = 500;

    private final LayerVersionRepository versionRepository;
    private final PrSelectedEntryRepository prSelectedEntryRepository;
    private final SlMergeService mergeService;
    private final SlMergeCheckService mergeCheckService;
    private final SlReviewService reviewService;
    private final SlVersionQueryService queryService;
    private final SemanticTableRepository semanticTableRepository;

    @Transactional
    public LayerVersion openPullRequest(Long branchVersionId, String title, String description,
                                         List<String> selectedEntries) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        if (LayerVersion.MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main에서는 PR을 생성할 수 없습니다.");
        }
        if (branch.getStatus() != LayerVersionStatus.ACTIVE) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "ACTIVE Branch 만 PR을 생성할 수 있습니다.");
        }
        if (title == null || title.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "PR 제목을 입력해주세요.");
        }
        LayerVersionTextLimits.requireWithinBytes(
                title, LayerVersionTextLimits.PR_TITLE_MAX_BYTES, "PR 제목");
        LayerVersionTextLimits.requireWithinBytes(
                description, LayerVersionTextLimits.PR_DESCRIPTION_MAX_BYTES, "PR 설명");
        if (selectedEntries == null || selectedEntries.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "PR에 포함할 항목을 최소 1개 선택해주세요.");
        }
        // 빈 키는 저장 칸(NOT NULL)에서야 터지고 Tool Tuning 판정도 건너뛴다 — 아래 판정과 저장이 같은 목록을 보도록 여기서 거절한다.
        if (selectedEntries.stream().anyMatch(k -> k == null || k.isBlank())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "PR에 포함할 항목 중 빈 값이 있습니다.");
        }

        // Tool Tuning 은 Branch 의 실험이라 main 으로 오르지 않는다 — 고르면 merge 때 조용히 빠지는 대신 여기서 알린다.
        String tuningPrefix = DiffCategory.TOOL_TUNING.getValue() + ":";
        List<String> tuningKeys = selectedEntries.stream().filter(k -> k.startsWith(tuningPrefix)).toList();
        if (!tuningKeys.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "Tool Tuning 은 main 에 오르지 않아 PR 에 포함할 수 없습니다 (" + tuningKeys.size() + "건)");
        }

        prSelectedEntryRepository.deleteByVersionId(branchVersionId);
        Set<String> uniqueKeys = new HashSet<>(selectedEntries);
        for (String key : uniqueKeys) {
            // identity 를 고정폭 지문으로 저장하는 이유: expression 의 identity 는 SQL 본문 전체라
            // 원문으로는 어떤 컬럼 폭을 잡아도 경계가 남는다 — 종류 접두사가 붙는 순간 본문 폭과 같은
            // 값으로는 구조적으로 부족해지고, 다국어에서는 바이트가 먼저 소진된다.
            prSelectedEntryRepository.save(PrSelectedEntry.builder()
                    .versionId(branchVersionId)
                    .entryKey(Utf8Text.truncateToBytes(key, ENTRY_KEY_LABEL_MAX_BYTES))
                    .entryKeyHash(PrSelectionMatcher.tokenOf(key))
                    .build());
        }

        // 위의 ACTIVE 판정은 잠그지 않은 읽기다 — 그사이 다른 PR 이 열렸거나 닫혔으면 여기서 멈추고, 선택 집합 저장도 함께 롤백된다.
        if (versionRepository.openPullRequestIfActive(branchVersionId, title, description,
                AuthContext.getCurrentUserIdOrNull(), reviewService.nextOpeningAt(branchVersionId)) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 PR 이 열렸거나 Branch 가 닫혔습니다 — 화면을 새로고침해 주세요.");
        }
        log.info("PR opened: branch={}, title={}, selected={}",
                branch.getBranchName(), title, uniqueKeys.size());
        return versionRepository.findById(branchVersionId).orElseThrow();
    }

    @Transactional
    public LayerVersion cancelPullRequest(Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        if (branch.getStatus() != LayerVersionStatus.PR_OPEN) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "PR_OPEN 상태의 Branch 만 취소할 수 있습니다.");
        }
        reviewService.requireProposerToCancel(branch);

        // 위의 PR_OPEN 판정은 잠그지 않은 읽기다 — 그사이 merge 되거나 닫혔으면 여기서 멈춰야 그 끝이 편집할 수 있는 branch 로 덮이지 않는다.
        if (versionRepository.cancelIfPrOpen(branchVersionId, LocalDateTime.now()) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 PR 이 merge 되었거나 닫히거나 취소되었습니다 — 화면을 새로고침해 주세요.");
        }
        prSelectedEntryRepository.deleteByVersionId(branchVersionId);
        log.info("PR cancelled: branch={}", branch.getBranchName());
        return versionRepository.findById(branchVersionId).orElseThrow();
    }

    /**
     * 남의 PR 을 merge 하지 않고 닫는다 — branch 는 CLOSED 가 된다. 선택 집합·판정·PR 제목은 남긴다: 제안자가 무엇이
     * 왜 들지 않았는지 읽는다. 제안자가 다시 열면 편집할 수 있는 branch 로 돌아오고, 닫기는 판정으로 남아 막는다.
     */
    @Transactional
    public LayerVersion declinePullRequest(Long branchVersionId, String reason) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        reviewService.recordDecline(branch, reason);
        // 조건을 DB 에 맡긴다 — 위 판정 뒤 그사이 merge 가 시작됐거나 끝났으면 0 이고, 닫기 판정 기록도 함께 롤백된다.
        if (versionRepository.declineIfPrOpen(branchVersionId, LocalDateTime.now(),
                AuthContext.getCurrentUserIdOrNull()) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 PR 이 merge 되었거나 닫히거나 취소되었습니다 — 화면을 새로고침해 주세요.");
        }
        log.info("PR declined: branch={}", branch.getBranchName());
        return versionRepository.findById(branchVersionId).orElseThrow();
    }

    @Transactional
    public LayerVersion mergePullRequest(String userId, Long branchVersionId) {
        try (SlDiffMemo.Scope diffMemo = SlDiffMemo.open()) {
            return doMergePullRequest(userId, branchVersionId);
        }
    }

    private LayerVersion doMergePullRequest(String userId, Long branchVersionId) {
        StepTimings timings = new StepTimings();
        LayerVersion branch = loadOpenPr(branchVersionId);

        reviewService.requireMergeable(branchVersionId, null);
        PrSelectionMatcher storedSelection = PrSelectionMatcher.ofStored(
                prSelectedEntryRepository.findByVersionId(branchVersionId));
        // 열 때 최소 1개를 요구하니 빈 선택은 깨진 PR 이다 — branch 전체로 대신하면 검토하지 않은 변경이 main 에 든다.
        if (storedSelection.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "PR 에 고정된 선택 항목이 없어 merge할 수 없습니다 — PR 을 취소하고 항목을 골라 다시 여세요.");
        }

        preflight(branch, timings);

        return mergeService.partialMerge(userId, branchVersionId, storedSelection);
    }

    @Transactional
    public LayerVersion mergePullRequest(String userId, Long branchVersionId, List<String> selectedEntries) {
        try (SlDiffMemo.Scope diffMemo = SlDiffMemo.open()) {
            return doMergePullRequest(userId, branchVersionId, selectedEntries);
        }
    }

    private LayerVersion doMergePullRequest(String userId, Long branchVersionId, List<String> selectedEntries) {
        StepTimings timings = new StepTimings();
        LayerVersion branch = loadOpenPr(branchVersionId);

        // UI 는 PR 범위로 필터된 diff 만 보여줘 정상 흐름에서는 걸리지 않는다 — 이 검증은 API 직접
        // 호출로 검토되지 않은 변경이 승인자 손을 거쳐 운영에 들어가는 경로를 막는다.
        PrSelectionMatcher storedSelection = PrSelectionMatcher.ofStored(
                prSelectedEntryRepository.findByVersionId(branchVersionId));
        List<String> notProposed = storedSelection.keysNotSelected(selectedEntries);
        if (!notProposed.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "PR에 제안되지 않은 항목은 merge할 수 없습니다 (" + notProposed.size() + "건): "
                            + String.join(", ", notProposed));
        }
        reviewService.requireMergeable(branchVersionId, selectedEntries);

        preflight(branch, timings);

        // 고른 부분집합만이 아니라 고정된 선택 전체를 diff 에 비춘다 — 빠진 항목을 좁힘 뒤로 숨기지 않는다.
        return mergeService.partialMerge(userId, branchVersionId,
                PrSelectionMatcher.ofPlainKeys(selectedEntries), storedSelection);
    }

    private LayerVersion loadOpenPr(Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (branch.getStatus() != LayerVersionStatus.PR_OPEN) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "PR_OPEN 상태의 Branch 만 merge할 수 있습니다.");
        }
        return branch;
    }

    private void preflight(LayerVersion branch, StepTimings timings) {
        beginMergeOrAbort(branch.getVersionId());
        timings.mark("requireMergeable");
        log.info("PR merge preflight: branch={}, timing: {}", branch.getBranchName(), timings.summary());
    }

    // 위의 PR_OPEN 판정은 잠그지 않은 읽기다 — 그사이 Maintainer 가 닫았으면 여기서 멈춰야 닫힌 PR 이 merge 되지 않는다.
    private void beginMergeOrAbort(Long branchVersionId) {
        if (versionRepository.beginMergeIfPrOpen(branchVersionId) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 PR 이 닫히거나 취소되었거나 merge 되었습니다 — 화면을 새로고침해 주세요.");
        }
    }

    /**
     * Maintainer 가 자기 branch 를 한 걸음에 들인다 — PR 을 열고 같은 트랜잭션에서 merge 한다. main 은 여전히 PR 로만
     * 바뀌고 이력에도 PR 로 남는다(제목은 branch 이름). 바로 들일 수 없으면 PR 도 열지 않는다.
     *
     * @param selectedEntries {@code null} 이면 바뀐 항목 전부
     */
    @Transactional
    public LayerVersion mergeDirectly(String userId, Long branchVersionId, List<String> selectedEntries) {
        // 바뀐 항목 고르기·오너 요건 두 번·merge 가 같은 diff 를 다시 부른다 — 한 번만 계산한다.
        try (SlDiffMemo.Scope diffMemo = SlDiffMemo.open()) {
            return doMergeDirectly(userId, branchVersionId, selectedEntries);
        }
    }

    private LayerVersion doMergeDirectly(String userId, Long branchVersionId, List<String> selectedEntries) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        StepTimings timings = new StepTimings();
        List<String> entries = selectedEntries != null ? selectedEntries : changedEntryKeys(branch);
        timings.mark("changedKeys");
        reviewService.requireDirectlyMergeable(branchVersionId, entries);
        timings.mark("requireDirectlyMergeable");
        openPullRequest(branchVersionId, branch.getBranchName(), null, entries);
        timings.mark("openPr");
        log.info("Direct merge preflight: branch={}, timing: {}", branch.getBranchName(), timings.summary());
        return mergePullRequest(userId, branchVersionId);
    }

    /**
     * 빈 main 에 첫 들여오기 — Semantic Table 이 하나도 없는 main 의 빈 칸을 채우는 설치 흐름이라 승인 없이 자기 branch 를
     * 들인다. main 에 Semantic Table 이 있거나 branch 가 지금의 main 에서 갈라지지 않았으면 거절한다: 그 뒤는 운영 중인
     * 범위의 변경이라 PR 을 탄다. branch 에 Semantic Table 이 없어도 거절한다: 들여오기가 아니고 빈 칸도 채우지 않는다.
     */
    @Transactional
    public LayerVersion mergeFirstImport(String userId, Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        LayerVersion main = queryService.getMainVersion(branch.getUniverseId());
        if (!main.getVersionId().equals(branch.getSourceVersionId())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 main 이 바뀌었습니다 — 화면을 새로고침한 뒤 다시 들여오세요.");
        }
        if (semanticTableRepository.existsByVersionId(main.getVersionId())) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이미 Semantic Table 이 있는 main 입니다 — 이 변경은 PR 을 열어 들입니다.");
        }
        // 빈 main 에 Semantic Table 이 없는 branch 를 들이면 main 은 여전히 비어 이 길이 닫히지 않는다 — 승인 없는 변경이 되풀이된다.
        if (!semanticTableRepository.existsByVersionId(branchVersionId)) {
            throw new BusinessException(ExceptionMessage.NOT_AUTHORIZED,
                    "이 Branch 에는 들여온 Semantic Table 이 없습니다 — 이 변경은 PR 을 열어 들입니다.");
        }
        return mergeService.merge(userId, branchVersionId);
    }

    // merge 가 대조하는 base→branch diff 와 같은 집합이어야 한다 — 현재 main 과 견주면 다른 branch 가 먼저 들인
    // 항목이 "branch 에서 지워짐" 으로 섞여 들어가 partialMerge 의 실재 검증에 걸린다.
    private List<String> changedEntryKeys(LayerVersion branch) {
        SlDiffResult diff = mergeCheckService.computeMergeDiff(
                branch, queryService.getMainVersion(branch.getUniverseId()));
        return diff.getEntries() == null ? List.of() : diff.getEntries().stream()
                .map(SlMergeCheckService::entryKeyOf)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<LayerVersion> listPullRequestsForUniverse(Long universeId) {
        return versionRepository.findByUniverseIdAndStatusOrderByPrCreatedAtDesc(
                universeId, LayerVersionStatus.PR_OPEN);
    }
}
