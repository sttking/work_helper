package com.daquv.quvi.service.sl.branch;

import com.daquv.quvi.service.sl.SlDiffMemo;
import com.daquv.quvi.service.sl.SlVersionDataCopyService;
import com.daquv.quvi.service.sl.SlVersionDeletionService;
import com.daquv.quvi.service.sl.SlVersionDiffApplyService;
import com.daquv.quvi.service.sl.SlVersionDiffService;
import com.daquv.quvi.service.sl.SlVersionQueryService;
import com.daquv.quvi.service.sl.SlValidationService;
import com.daquv.quvi.service.sl.UnverifiedTables;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.config.observability.StepTimings;
import com.daquv.quvi.dto.sl.ConflictCheckResult;
import com.daquv.quvi.dto.sl.DiffCategory;
import com.daquv.quvi.dto.sl.DiffStatus;
import com.daquv.quvi.dto.sl.RebaseRequest;
import com.daquv.quvi.dto.sl.RebaseResult;
import com.daquv.quvi.dto.sl.SlDiffResult;
import com.daquv.quvi.dto.sl.SlValidationResult;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffEntry;
import com.daquv.quvi.dto.sl.SlDiffResult.DiffSummary;
import com.daquv.quvi.dto.sl.SlDiffResult.FieldChange;
import com.daquv.quvi.dto.sl.EvalCaseMergeCascadeDto;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.service.document.DocumentMaskingGuard;
import com.daquv.quvi.service.sl.spec.ApplyMode;
import com.daquv.quvi.service.sql.mask.SensitiveAtRestKeyGuard;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.util.UniqueViolation;
import com.daquv.quvi.util.Utf8Text;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * SL domain 의 merge / rebase / revert / partial-merge 그리고 그 preflight 정보(diff/conflict
 * /cascade preview)를 한 책임 단위로 모은다. PR / branch lifecycle / cascade delete와는 분리.
 *
 * <p>의존 dependency가 가장 빽빽한 클래스 — 3-way merge, rebase resolution, EvalCase cascade
 * orchestration이 모두 같은 mental semantic table 안에서 동작하기 때문에 같은 클래스에 둔다.
 *
 * <p>⚠️ 전 merge 경로가 공유하는 <b>순서 제약</b>: {@code applyDiff} <b>전에</b>
 * {@code entityManager.clear()} — diffVersions 가 로드한 TextStore stale 엔티티를 방출하지 않으면
 * {@code applyDiff} 의 {@code @Modifying} DELETE 가 영속성 컨텍스트를 우회해, 남은 managed 엔티티가
 * flush 시 {@code OptimisticLockException} 을 던진다.
 *
 * <p>캐시 무효화 판정은 <b>실제 적용된 diff</b> 로 한다 — 부분 merge 에서 전체 diff 를 넘기면 main 에
 * 도달하지도 않은 변경으로 캐시를 버린다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlMergeService {

    private final LayerVersionRepository versionRepository;
    private final SlVersionQueryService queryService;
    private final SlVersionDeletionService deletionService;
    private final SlVersionDiffService diffService;
    private final SlMergeCheckService mergeCheckService;
    private final SlVersionDiffApplyService diffApplyService;
    private final SlVersionDataCopyService dataCopyService;
    private final SlMergeEvalCaseCascadeService evalCaseCascadeService;
    private final SlValidationService validationService;
    private final EvalRunService evalRunService;
    private final VersionWriteGuard versionWriteGuard;
    private final SlBranchWriters branchWriters;
    private final SensitiveAtRestKeyGuard atRestKeyGuard;
    private final DocumentMaskingGuard documentMaskingGuard;
    private final UnverifiedTables unverifiedTables;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher eventPublisher;

    /**
     * {@code quvi_layer_version.message} 는 {@code VARCHAR(1000)} 이고 그 1000 이 PostgreSQL 에선
     * 문자, Oracle 에선 바이트라 <b>바이트</b> 기준으로 잰다.
     */
    private static final int MERGE_MESSAGE_MAX_BYTES = 1000;

    private static final String MAIN_JUST_ADVANCED =
            "다른 머지가 방금 반영되었습니다. 화면을 새로고침한 뒤 다시 시도해주세요.";

    /**
     * main history 에 남는 커밋 메시지. Branch 설명이 비면 구분자를 붙이지 않는다 — 붙이면
     * {@code "Merge: 새 Branch - "} 처럼 꼬리가 매달린 채 영구히 남는다(설명 없이 만드는 Branch 가
     * 다수다).
     *
     * <p>절단은 Branch 라벨만 한다: 예산을 넘겼다고 뒤의 {@code "(8/10 items)"} 를 잘라내면 부분
     * merge 인지 아닌지가 기록에서 사라진다. 자르지 않으면 설명이 긴 Branch 는 merge 자체가 DB 에서
     * 실패하는데, 라벨 때문에 반영이 막히는 것보다 잘리는 편이 낫다.
     *
     * <p>⚠️ {@code prefix}/{@code suffix} 는 ASCII 리터럴만 넘긴다 — 예산을 {@code length()} 로 잰다.
     */
    private String mergeMessage(String prefix, LayerVersion branch, String suffix) {
        String description = branch.getMessage();
        String label = (description == null || description.isBlank())
                ? branch.getBranchName()
                : branch.getBranchName() + " - " + description.trim();
        int budget = MERGE_MESSAGE_MAX_BYTES - prefix.length() - suffix.length();
        return prefix + Utf8Text.truncateToBytes(label, Math.max(0, budget)) + suffix;
    }

    /**
     * 옛 main 을 내린다. 이미 내려가 있으면 그사이 다른 merge 가 반영된 것이므로 **중단한다**.
     *
     * <p>재시도하지 않는 이유: 이 트랜잭션의 판정(충돌 검사·diff·3-way 복사)이 전부 옛 main 을
     * 기준으로 끝난 상태다. 조용히 다시 돌리면 stale 기준으로 검증된 머지를 새 main 위에 얹게
     * 된다. 사람이 새 main 을 보고 다시 판단해야 한다.
     *
     * <p>UNIQUE(universe_id, branch_name, version) 와 짝이다 — 상대가 아직 커밋 전이면 같은
     * version 번호라 UNIQUE 가 잡고, 이미 커밋했으면 여기서 0 행으로 잡힌다.
     *
     * <p>호출 전에 그 커밋의 managed 사본을 영속성 컨텍스트에서 치워야 한다 — 조건부 UPDATE 가
     * 컨텍스트를 우회하므로 남아 있으면 ACTIVE 인 채로 stale 해진다.
     */
    private void retireMainOrAbort(Long currentMainId) {
        if (versionRepository.retireActiveMain(currentMainId) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, MAIN_JUST_ADVANCED);
        }
    }

    // ===== Merge =====

    @Transactional
    public LayerVersion merge(String userId, Long branchVersionId) {
        try (SlDiffMemo.Scope diffMemo = SlDiffMemo.open()) {
            return doMerge(userId, branchVersionId);
        }
    }

    private LayerVersion doMerge(String userId, Long branchVersionId) {
        StepTimings timings = new StepTimings();
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireMergeableBranch(branch, "merge");

        LayerVersion currentMain = queryService.getMainVersion(branch.getUniverseId());

        // conflict 검사
        ConflictCheckResult conflictResult = mergeCheckService.doCheckConflicts(branch, currentMain);
        if (conflictResult.isHasConflicts()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "충돌이 감지되었습니다. Branch 에서 충돌을 해결한 후 다시 시도해주세요.");
        }
        timings.mark("conflicts");

        SlDiffResult branchDiff = mergeCheckService.computeMergeDiff(branch, currentMain);
        timings.mark("diff");

        String branchName = branch.getBranchName();
        Long newMainId = commitNewMain(userId, branch, currentMain, mergeMessage("Merge: ", branch, ""),
                branchDiff, "branch merge", timings);

        log.info("Branch merged: branch={}, newMainVersionId={}, mergedBy={}, timing: {}",
                branchName, newMainId, userId, timings.summary());
        return versionRepository.findById(newMainId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    /** merge·partial merge·rebase 가 함께 거는 Branch 사전 검사. {@code verb} 는 거절 문구에 들어간다. */
    private static void requireMergeableBranch(LayerVersion branch, String verb) {
        if (MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main Branch 는 " + verb + "할 수 없습니다.");
        }
        if (branch.getStatus() != LayerVersionStatus.ACTIVE) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "활성 상태의 Branch 만 " + verb + "할 수 있습니다.");
        }
    }

    /**
     * merge·partial merge 의 공통 뒷부분: {@code currentMain} 을 새 main 으로 복사하고 {@code diffToApply} 를 얹은 뒤
     * 옛 main 을 내리고 Branch 를 닫는다. 새 main 의 versionId 를 돌려준다 — 이 호출 뒤 영속성 컨텍스트는 비어 있어
     * {@code branch}·{@code currentMain} 은 detached 다.
     *
     * <p>{@code diffToApply} 는 <b>실제 적용할</b> diff 만 받는다 — 캐시 무효화 판정(위 클래스독)이 이것으로 한다.
     * 복사 전에 계산해 넘겨도 된다: 복사는 새 main 에만 쓰고 base·branch 는 건드리지 않는다.
     */
    private Long commitNewMain(String userId, LayerVersion branch, LayerVersion currentMain, String commitMessage,
                               SlDiffResult diffToApply, String kind, StepTimings timings) {
        // entityManager.clear() 이후에도 쓰이므로 엔티티가 아니라 값으로 들고 간다.
        Long currentMainId = currentMain.getVersionId();
        Long branchId = branch.getVersionId();
        String branchName = branch.getBranchName();

        // 새 main 은 어느 branch 에서 왔는지를 든다 — 이력이 그 branch 의 제안자·판정·merge 한 사람을 읽는다.
        Long newMainId = saveNewMain(branch.getUniverseId(), commitMessage, branchId, userId).getVersionId();

        // 3-way merge: currentMain 을 기반으로 복사 + Branch diff 적용
        dataCopyService.copyVersionData(currentMainId, newMainId);
        timings.mark("copySl");
        dataCopyService.copyContextToVersion(currentMainId, newMainId);
        timings.mark("copyContext");

        // copy 의 TextStore 쓰기를 DB에 반영하고, applyDiff 전 stale 엔티티를 방출한다(위 클래스독 순서 제약).
        entityManager.flush();
        entityManager.clear();
        timings.mark("flush");

        diffApplyService.applyDiff(diffToApply, newMainId, branchId);

        // applyDiff가 TextStore에 write → dirty entities를 flush 후 clear하여
        // 이후 retire·Branch 닫기의 @Modifying 쿼리와 stale entity 충돌 방지
        entityManager.flush();
        entityManager.clear();
        timings.mark("apply");

        // 충돌이 아니어도 Branch 의 변경과 그사이 main 에 오른 변경이 새 main 에서 처음 만난다.
        documentMaskingGuard.rejectIfAnyDocumentQueryReadsMaskedColumn(newMainId);
        documentMaskingGuard.rejectIfAnyDocumentQueryReadsKeyedColumn(newMainId);
        unverifiedTables.rejectIfAny(newMainId);

        // currentMain 은 다시 잡지 않는다 — 아래 조건부 UPDATE 가 영속성 컨텍스트를 거치지 않으므로,
        // managed 사본이 있으면 stale 상태로 남는다.
        retireMainOrAbort(currentMainId);

        // run 은 Branch 에 남는다 — 새 main 은 sourceVersionId 로 Branch 를 거슬러 그 결과를 baseline 으로 본다.
        // 결과가 가리키는 Branch 의 Eval Case 는 닫힐 때 지워지므로 그 전에 새 main 의 사본으로 다시 잇는다.
        evalRunService.relinkResultsToVersion(branchId, newMainId);
        timings.mark("retireMain");

        // Branch 를 닫는다 — partial 이든 full 이든 정의 data 는 지우고 행과 PR 기록은 남긴다(이력의 출처).
        deletionService.retireMergedBranch(branchId, userId);
        timings.mark("closeBranch");

        // semantic 캐시: 새 main 의 manifest entry 는 MainVersionCommitted 구독자가 커밋 직후 비운다. branch 캐시는
        // retireMergedBranch 가 surgical 처리. 여기선 old main entry만 정리 (memory hygiene).
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(currentMainId));

        if (hasAgentConfigChange(diffToApply)) {
            eventPublisher.publishEvent(new SemanticCacheEvents.AgentConfigChanged(
                    kind + " (branch=" + branchName + ", newMainVersionId=" + newMainId + ")"));
        }

        eventPublisher.publishEvent(new MainVersionCommitted(newMainId, currentMainId, commitMessage));
        timings.mark("events");
        return newMainId;
    }

    /**
     * 번호 충돌은 {@link #retireMainOrAbort} 와 짝인 다른 한쪽이라 같은 말로 중단한다. 여기서 flush 해야 그 충돌이 이 자리에서
     * 난다 — 미루면 뒤의 복사가 flush 할 때 까닭을 알 수 없는 오류로 올라간다.
     */
    private LayerVersion saveNewMain(Long universeId, String message, Long sourceVersionId, String userId) {
        Integer maxVersion = versionRepository.findMaxVersionByUniverseIdAndBranchName(universeId, MAIN_BRANCH_NAME);
        try {
            return versionRepository.saveAndFlush(LayerVersion.builder()
                    .universeId(universeId)
                    .version(maxVersion + 1)
                    .message(message)
                    .branchName(MAIN_BRANCH_NAME)
                    .sourceVersionId(sourceVersionId)
                    .status(LayerVersionStatus.ACTIVE)
                    .createdBy(userId)
                    .build());
        } catch (DataIntegrityViolationException e) {
            if (UniqueViolation.isOn(e, LayerVersion.NUMBER_CONSTRAINT)) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT, MAIN_JUST_ADVANCED, e);
            }
            throw e;
        }
    }

    // ===== Rebase =====

    /**
     * Branch 의 base를 현재 main commit으로 갱신한다.
     * forward apply: diff(oldBase → newBase)를 Branch 위에 적용 → Branch = newBase + Branch 편집.
     *
     * <p>두 모드:
     * <ul>
     *   <li>resolutions == null → 자동 시도. 같은 필드 충돌 시 throw 대신 needs_resolution 응답 반환.</li>
     *   <li>resolutions != null → 사용자가 ours/theirs 선택을 동봉. 같은 필드 충돌의 ours-선택 필드는 main 변경 적용 대상에서 제외.
     *       모든 충돌이 해소돼야 적용 가능 (누락 시 needs_resolution 재반환).</li>
     * </ul>
     *
     * <p>prompt·tool·response format·node 배선도 version 의 값이라 함께 옮겨 온다 — branch 에서 도는 agent 가
     * 분기 뒤 main 에 붙은 도구를 받는 길이 이것이다.
     */
    @Transactional
    public RebaseResult rebaseBranch(String userId, Long branchVersionId, List<RebaseRequest.Resolution> resolutions) {
        try (SlDiffMemo.Scope diffMemo = SlDiffMemo.open()) {
            return doRebaseBranch(userId, branchVersionId, resolutions);
        }
    }

    private RebaseResult doRebaseBranch(String userId, Long branchVersionId, List<RebaseRequest.Resolution> resolutions) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireMergeableBranch(branch, "rebase");

        LayerVersion currentMain = queryService.getMainVersion(branch.getUniverseId());
        Long oldBaseId = branch.getSourceVersionId();
        Long newBaseId = currentMain.getVersionId();
        Long branchId = branch.getVersionId();

        if (oldBaseId == null) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "sourceVersionId가 없는 Branch 는 rebase할 수 없습니다.");
        }
        if (newBaseId.equals(oldBaseId)) {
            return RebaseResult.builder().status(RebaseResult.Status.APPLIED).branch(branch).build();
        }

        // 항상 conflict 재검출 (resolutions가 와도 그 사이 main 또 advance했을 수 있음 — recompute 패턴)
        ConflictCheckResult conflictResult = mergeCheckService.doCheckConflicts(branch, currentMain);
        if (conflictResult.isHasConflicts()) {
            // 충돌이 있는데 resolutions 없거나 누락이면 needs_resolution 반환
            Map<String, Map<String, RebaseRequest.Choice>> resolutionMap = buildResolutionMap(resolutions);
            if (!allConflictsResolved(conflictResult.getConflicts(), resolutionMap)) {
                return RebaseResult.builder()
                        .status(RebaseResult.Status.NEEDS_RESOLUTION)
                        .conflicts(conflictResult.getConflicts())
                        .build();
            }
            // 모든 같은 필드 충돌이 해소됐으면 진행
        }
        // rebase 는 쓰기 게이트를 타지 않지만 branch 내용을 정한다(충돌의 어느 쪽을 남길지) — 한 사람은 그 PR 의 제안자다.
        branchWriters.recordCurrentWriter(branch);

        // forward apply 용 mainDiff (mergeBase → currentMain).
        SlDiffResult mainDiff = mergeCheckService.computeMainAdvanceDiff(branch, currentMain);
        // 해소와 충돌은 branch 쪽 entryKey 로 오고 mainDiff 의 같은 항목은 다른 entryKey 를 들 수 있다 — 짝짓기 키로 맞춘다.
        Map<String, String> pairing = SlMergeCheckService.pairingKeysByEntryKey(conflictResult.getBranchDiff());
        Map<String, Map<String, RebaseRequest.Choice>> resolutionMap = new HashMap<>();
        buildResolutionMap(resolutions).forEach((k, v) -> resolutionMap.put(pairing.getOrDefault(k, k), v));
        Map<String, ConflictCheckResult.ConflictEntry> bothAdded = new HashMap<>();
        for (ConflictCheckResult.ConflictEntry c : conflictResult.getConflicts()) {
            if (Boolean.TRUE.equals(c.getBothAdded())) {
                bothAdded.put(pairing.getOrDefault(c.getEntryKey(), c.getEntryKey()), c);
            }
        }
        List<DiffEntry> applicableEntries = mainDiff.getEntries() == null
                ? List.of()
                : mainDiff.getEntries().stream()
                        .map(e -> {
                            String key = SlMergeCheckService.pairingKeyOf(e);
                            return bothAdded.containsKey(key)
                                    ? resolveBothAdded(e, key, bothAdded.get(key), resolutionMap)
                                    : applyResolutionsToEntry(e, key, resolutionMap);
                        })
                        .filter(e -> e.getStatus() != DiffStatus.MODIFIED || (e.getChanges() != null && !e.getChanges().isEmpty()))
                        .collect(Collectors.toList());

        if (applicableEntries.isEmpty()) {
            // SL 코어 변경 없음 — sourceVersionId만 갱신
            moveBaseIfStillActive(branchId, newBaseId);
            branch = versionRepository.findById(branchId)
                    .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
            log.info("Branch rebased (no-op apply): branchId={}, oldBaseId={} -> newBaseId={}, by={}",
                    branchId, oldBaseId, newBaseId, userId);
            return RebaseResult.builder().status(RebaseResult.Status.APPLIED).branch(branch).build();
        }

        SlDiffResult applicableDiff = SlDiffResult.builder()
                .summary(DiffSummary.of(applicableEntries))
                .entries(applicableEntries)
                .build();

        // 편집은 Branch 를 먼저 쥐고 정의 행을 고친다 — 여기서 정의 행부터 고치면 편집과 서로를 기다려 데드락이다.
        if (versionRepository.lockIfActive(branchId).isEmpty()) {
            throw branchLeftActive();
        }
        // applyDiff 전 stale 엔티티 방출(위 클래스독 순서 제약).
        entityManager.clear();
        diffApplyService.applyDiff(applicableDiff, branchId, newBaseId);

        entityManager.flush();
        entityManager.clear();
        // main 에서 온 변경과 Branch 의 변경이 여기서 처음 만난다 — merge 와 같다.
        documentMaskingGuard.rejectIfAnyDocumentQueryReadsMaskedColumn(branchId);
        documentMaskingGuard.rejectIfAnyDocumentQueryReadsKeyedColumn(branchId);

        moveBaseIfStillActive(branchId, newBaseId);
        branch = versionRepository.findById(branchId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        // applyDiff 는 Branch 의 Semantic Table·Expression·Join·Eval Case 를 in-place 로 바꾼다 — 그 versionId 의 색인이 stale.
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(branchId));

        log.info("Branch rebased: branchId={}, oldBaseId={} -> newBaseId={}, applied={} entries, by={}",
                branchId, oldBaseId, newBaseId, applicableEntries.size(), userId);
        return RebaseResult.builder().status(RebaseResult.Status.APPLIED).branch(branch).build();
    }

    // 처음 읽은 ACTIVE 판정은 잠그지 않은 읽기다 — 그사이 PR 이 열렸으면 멈춘다(던지면 앞서 적용한 diff 도 함께 되돌려진다).
    private void moveBaseIfStillActive(Long branchId, Long newBaseId) {
        if (versionRepository.rebaseIfActive(branchId, newBaseId, LocalDateTime.now()) == 0) {
            throw branchLeftActive();
        }
    }

    private static BusinessException branchLeftActive() {
        return new BusinessException(ExceptionMessage.INVALID_INPUT,
                "그사이 PR 이 열렸거나 Branch 가 닫혔습니다 — 화면을 새로고침해 주세요.");
    }

    /**
     * 적용된 diff 에 main scope node config 캐시에 영향을 주는 카테고리(prompt/tool/response_format)가
     * 있는지. 이들은 글로벌(main=NULL row)이라 한 항목 변경이 임의 setting 의 resolve 결과에 영향 →
     * merge-to-main 시 {@code NodeConfigResolver} 캐시를 무효화해야 한다.
     */
    private boolean hasAgentConfigChange(SlDiffResult diff) {
        if (diff == null || diff.getEntries() == null) return false;
        return diff.getEntries().stream().anyMatch(e ->
                e.getCategory() == DiffCategory.PROMPT
                        || e.getCategory() == DiffCategory.TOOL
                        || e.getCategory() == DiffCategory.RESPONSE_FORMAT
                        || e.getCategory() == DiffCategory.AGENT);
    }

    /** resolutions를 (entryKey -> field -> choice) 맵으로 인덱싱. null/empty면 빈 맵. */
    private Map<String, Map<String, RebaseRequest.Choice>> buildResolutionMap(List<RebaseRequest.Resolution> resolutions) {
        Map<String, Map<String, RebaseRequest.Choice>> map = new HashMap<>();
        if (resolutions == null) return map;
        for (RebaseRequest.Resolution r : resolutions) {
            if (r.getEntryKey() == null || r.getField() == null || r.getChoice() == null) continue;
            map.computeIfAbsent(r.getEntryKey(), k -> new HashMap<>()).put(r.getField(), r.getChoice());
        }
        return map;
    }

    /**
     * 각 같은 필드 충돌마다 ours/theirs 선택이 채워졌는지. 한쪽이라도 DELETED 인 entity-level 충돌은
     * {@code fieldConflicts} 가 null 이라 항상 fail 이다 — 필드 단위로 쪼갤 수가 없어 V1 은 지원하지 않는다.
     */
    private boolean allConflictsResolved(List<ConflictCheckResult.ConflictEntry> conflicts,
                                         Map<String, Map<String, RebaseRequest.Choice>> resolutionMap) {
        for (ConflictCheckResult.ConflictEntry c : conflicts) {
            if (c.getFieldConflicts() == null || c.getFieldConflicts().isEmpty()) {
                return false;
            }
            Map<String, RebaseRequest.Choice> entryRes = resolutionMap.get(c.getEntryKey());
            if (entryRes == null) return false;
            for (ConflictCheckResult.FieldConflict fc : c.getFieldConflicts()) {
                if (entryRes.get(fc.getField()) == null) return false;
            }
        }
        return true;
    }

    /**
     * MODIFIED entry의 FieldChange 리스트에서 ours-선택 필드를 제거.
     * 결과적으로 main의 변경 중 사용자가 ours 선택한 필드는 branch에 적용되지 않음 → branch의 기존 값이 유지됨.
     */
    private DiffEntry applyResolutionsToEntry(DiffEntry entry, String key,
                                              Map<String, Map<String, RebaseRequest.Choice>> resolutionMap) {
        if (entry.getStatus() != DiffStatus.MODIFIED) return entry;
        Map<String, RebaseRequest.Choice> entryRes = resolutionMap.get(key);
        if (entryRes == null || entryRes.isEmpty()) return entry;
        if (entry.getChanges() == null) return entry;

        List<FieldChange> kept = new ArrayList<>();
        for (FieldChange fc : entry.getChanges()) {
            if (entryRes.get(fc.getField()) != RebaseRequest.Choice.OURS) kept.add(fc);
        }
        return DiffEntry.builder()
                .category(entry.getCategory())
                .name(entry.getName())
                .description(entry.getDescription())
                .entryKey(entry.getEntryKey())
                .sourceId(entry.getSourceId())
                .dbName(entry.getDbName())
                .schemaName(entry.getSchemaName())
                .status(entry.getStatus())
                .changes(kept)
                .build();
    }

    /**
     * 양쪽이 각각 새로 만든 항목의 main 쪽 ADDED 를, theirs 를 고른 field 만 Branch 의 행에 덮는 MODIFIED 로 바꾼다.
     * ADDED 그대로 두면 applier 마다 "이미 있으면 건너뛰기"·"전부 덮기" 로 갈려 고른 것이 지켜지지 않는다.
     * 전부 ours 면 변경이 비어 적용 대상에서 빠지고, rebase 뒤 그 항목은 Branch 값의 MODIFIED 로 merge 된다.
     */
    private DiffEntry resolveBothAdded(DiffEntry mainEntry, String key, ConflictCheckResult.ConflictEntry conflict,
                                       Map<String, Map<String, RebaseRequest.Choice>> resolutionMap) {
        Map<String, RebaseRequest.Choice> entryRes = resolutionMap.getOrDefault(key, Map.of());
        List<FieldChange> taken = new ArrayList<>();
        for (ConflictCheckResult.FieldConflict fc : conflict.getFieldConflicts()) {
            if (entryRes.get(fc.getField()) != RebaseRequest.Choice.THEIRS) continue;
            taken.add(FieldChange.builder()
                    .field(fc.getField())
                    .oldValue(fc.getBranchValue())
                    .newValue(fc.getMainValue())
                    .build());
            // 종류가 갈린 custom context 의 적용 조건은 고를 거리로 나오지 않는다 — main 의 종류를 고르면 main 의 조건도 함께 온다.
            // main 이 memory 면 조건이 없고, Branch 의 조건은 applier 가 행을 갈아 세우며 비운다.
            if (mainEntry.getCategory() == DiffCategory.CUSTOM_CONTEXT
                    && SlVersionDiffService.CUSTOM_CONTEXT_KIND.equals(fc.getField())) {
                mainEntry.getChanges().stream()
                        .filter(c -> SlVersionDiffService.CUSTOM_CONTEXT_WHEN.equals(c.getField()))
                        .forEach(taken::add);
            }
        }
        return DiffEntry.builder()
                .category(mainEntry.getCategory())
                .name(mainEntry.getName())
                .description(mainEntry.getDescription())
                .entryKey(mainEntry.getEntryKey())
                .sourceId(mainEntry.getSourceId())
                .dbName(mainEntry.getDbName())
                .schemaName(mainEntry.getSchemaName())
                .status(DiffStatus.MODIFIED)
                .changes(taken)
                .build();
    }

    // ===== Partial Merge =====

    /**
     * 선택 집합의 저장 표현에 의존하지 않도록 {@link PrSelectionMatcher} 를 받는다 — PR 경로는 고정된
     * 선택을, 비-PR 경로는 호출자가 넘긴 평문 키를 싣고 온다.
     */
    @Transactional
    public LayerVersion partialMerge(String userId, Long branchVersionId, PrSelectionMatcher selection) {
        return partialMerge(userId, branchVersionId, selection, selection);
    }

    /**
     * @param fixedSelection merge 시점에 diff 에서 전부 발견되어야 하는 집합 — 승인자가 {@code selection} 으로 좁혀도
     *                       고정된 선택 전체를 본다. {@code selection} 을 포함해야 한다.
     */
    @Transactional
    public LayerVersion partialMerge(String userId, Long branchVersionId, PrSelectionMatcher selection,
                                     PrSelectionMatcher fixedSelection) {
        try (SlDiffMemo.Scope diffMemo = SlDiffMemo.open()) {
            return doPartialMerge(userId, branchVersionId, selection, fixedSelection);
        }
    }

    private LayerVersion doPartialMerge(String userId, Long branchVersionId, PrSelectionMatcher selection,
                                        PrSelectionMatcher fixedSelection) {
        StepTimings timings = new StepTimings();
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        requireMergeableBranch(branch, "merge");
        if (selection == null || selection.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "최소 1개 항목을 선택해주세요.");
        }

        LayerVersion currentMain = queryService.getMainVersion(branch.getUniverseId());

        // base 기준 Branch diff 계산
        SlDiffResult branchDiff = mergeCheckService.computeMergeDiff(branch, currentMain);
        timings.mark("diff");

        // 선택 항목이 전부 branch 변경분에 실재하는지 검증.
        // PR freeze 하에서는 일어날 수 없다 — 발생 자체가 freeze 가 뚫렸다는 신호이므로
        // 조용히 누락시키지 않고 거부한다. 확장(cascade)은 선택의 파생이므로 확장 *전*에 본다.
        List<String> branchDiffKeys = branchDiff.getEntries().stream()
                .map(SlMergeCheckService::entryKeyOf)
                .collect(Collectors.toList());
        // diff 가 제품 소유 항목을 빼기 전에 열린 PR 은 그 항목을 선택에 들고 있다 — 없어진 변경이 아니라 main 이 이미
        // 같은 표준값을 가진 항목이라 거부하지 않고 건너뛴다.
        List<String> present = new ArrayList<>(branchDiffKeys);
        present.addAll(branchDiff.getProductOwnedKeys());
        // Tool Tuning 은 merge 가 받지 않아 diff 에서 빠졌다 — 그것을 고른 선택은 건너뛰고 거부하지 않는다.
        present.addAll(branchDiff.getUnmergeableKeys());
        // 비운 schema 가 null 이냐 빈 글이냐만 다른 semantic table 은 바뀐 것이 없다 — 변경으로 보이던 때 연 PR 이 고른 것이다.
        present.addAll(branchDiff.getBlankAddressKeys());
        List<String> missing = fixedSelection.unmatchedLabels(present);
        if (!missing.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "선택한 항목이 Branch 변경분에 없습니다 (" + missing.size() + "건): " + String.join(", ", missing));
        }

        // cascade 의존성 확장
        Set<String> selectedKeys = selection.selectedAmong(branchDiffKeys);
        Set<String> expandedKeys = mergeCheckService.expandWithDependencies(selectedKeys, branchDiff.getEntries(),
                mergeCheckService.resolveMergeBase(branch, currentMain), branchVersionId);
        timings.mark("expand");

        // 충돌 검사 — 확장된 선택 항목 중 충돌 있으면 에러
        ConflictCheckResult conflictResult = mergeCheckService.doCheckConflicts(branch, currentMain);
        if (conflictResult.isHasConflicts()) {
            Set<String> conflictKeys = conflictResult.getConflicts().stream()
                    .map(ConflictCheckResult.ConflictEntry::getEntryKey)
                    .collect(Collectors.toSet());
            Set<String> selectedConflicts = new HashSet<>(expandedKeys);
            selectedConflicts.retainAll(conflictKeys);
            if (!selectedConflicts.isEmpty()) {
                throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                        "선택된 항목 중 충돌이 있습니다: " + selectedConflicts);
            }
        }
        timings.mark("conflicts");

        // 전체 선택인지 확인
        boolean isFullMerge = expandedKeys.size() >= branchDiff.getEntries().size();

        String commitMessage = isFullMerge
                ? mergeMessage("Merge: ", branch, "")
                : mergeMessage("Partial merge: ", branch, " (" + expandedKeys.size() + "/"
                        + branchDiff.getEntries().size() + " items)");

        // 선택된 항목만 필터링하여 적용 (entryKey 기반, 없으면 category:name으로 fallback)
        List<DiffEntry> filteredEntries = branchDiff.getEntries().stream()
                .filter(e -> {
                    String k = SlMergeCheckService.entryKeyOf(e);
                    return expandedKeys.contains(k);
                })
                .collect(Collectors.toList());

        SlDiffResult filteredDiff = SlDiffResult.builder()
                .summary(DiffSummary.of(filteredEntries))
                .entries(filteredEntries)
                .build();

        String branchName = branch.getBranchName();
        Long newMainId = commitNewMain(userId, branch, currentMain, commitMessage, filteredDiff,
                "partial merge", timings);

        log.info("Partial merge: branch={}, newMainVersionId={}, merged={}/{}, mergedBy={}, timing: {}",
                branchName, newMainId, expandedKeys.size(),
                branchDiff.getEntries().size(), userId, timings.summary());
        return versionRepository.findById(newMainId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
    }

    // ===== Revert =====

    @Transactional
    public LayerVersion revertMain(String userId, Long targetVersionId) {
        LayerVersion targetVersion = versionRepository.findById(targetVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        if (!MAIN_BRANCH_NAME.equals(targetVersion.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main 커밋만 revert할 수 있습니다.");
        }

        LayerVersion currentMain = queryService.getMainVersion(targetVersion.getUniverseId());
        if (currentMain.getVersionId().equals(targetVersionId)) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "현재 main을 revert할 수 없습니다.");
        }
        // 닫힌 main 은 키가 있던 시절의 Hide from everyone 을 들고 있을 수 있다 — 되살리면 다음 재기동이 선다.
        atRestKeyGuard.rejectIfRaised(targetVersionId, atRestKeyGuard.hiddenFromEveryone(currentMain.getVersionId()));

        LayerVersion newMain = saveNewMain(targetVersion.getUniverseId(),
                "Revert to v" + targetVersion.getVersion(), targetVersionId, userId);

        // target 데이터를 새 main에 복사
        dataCopyService.copyVersionData(targetVersionId, newMain.getVersionId());
        dataCopyService.copyContextToVersion(targetVersionId, newMain.getVersionId());
        entityManager.flush();
        // 되살리는 main 은 이 검사가 없던 시절에 두 변경을 함께 받았을 수 있다.
        documentMaskingGuard.rejectIfAnyDocumentQueryReadsMaskedColumn(newMain.getVersionId());
        documentMaskingGuard.rejectIfAnyDocumentQueryReadsKeyedColumn(newMain.getVersionId());

        // merge 계열과 달리 여기엔 clear() 지점이 없다 — currentMain 이 managed 인 채로 조건부
        // UPDATE 를 돌리면 컨텍스트에 ACTIVE 사본이 남는다.
        entityManager.detach(currentMain);
        retireMainOrAbort(currentMain.getVersionId());

        // revert 는 active main 을 통째로 갈아끼운다 — 그 Universe 의 어느 version 컨텍스트로도
        // 옛 main 을 해석하던 entry 가 남으면 안 되므로 sweep.
        eventPublisher.publishEvent(new SemanticCacheEvents.UniverseChanged(targetVersion.getUniverseId()));
        eventPublisher.publishEvent(new MainReverted(targetVersion.getUniverseId(), newMain.getVersionId(),
                currentMain.getVersionId()));

        log.info("Main reverted: to v{}, newMainVersionId={}, by={}",
                targetVersion.getVersion(), newMain.getVersionId(), userId);
        return newMain;
    }

    // ===== Discard (branch 변경 되돌리기) =====

    /**
     * branch 의 변경 중 선택 항목을 base(fork 지점) 상태로 되돌린다. 편집 화면에서 잘못 고친 expr /
     * description 을 Branch 를 버리지 않고 항목 단위로 원복하는 경로.
     *
     * <p><b>main commit chain 의 revert 와는 다른 연산이다.</b>
     * revert 는 운영 시점 복구라 새 main commit 을 만들지만, 이건 작업본(branch)을 자기 base 로 되돌리는
     * 것이라 commit 이 생기지 않는다 — git 으로 치면 {@code revert} 가 아니라 {@code checkout --} 쪽.
     * "branch 는 revert 대상이 아니다"라는 원칙과 충돌하지 않는다.
     *
     * <p>구현은 merge 의 정확한 역방향이다: merge 가 diff(base→branch)를 main 에 적용한다면, 여기서는
     * diff(branch→base)를 branch 에 적용한다. 되돌린 결과가 base 와 같아지므로 그 항목은 이후 branch
     * diff 에서 사라진다.
     *
     * @return 적용을 시도한 항목 수 (의존 확장 포함). 앞선 검증이 선택 항목의 실재를 보장하므로 실제
     *         되돌린 수와 같지만, applier 는 대상 행이 없으면 조용히 no-op 이라 "시도"가 정확한 표현이다.
     */
    @Transactional
    public int discardBranchChanges(String userId, Long branchVersionId, List<String> entryKeys) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        if (MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "main 은 항목 단위 되돌리기 대상이 아닙니다. 이전 commit 으로 revert 하세요.");
        }
        // PR freeze 하의 branch 편집 금지 — 되돌리기도 편집이다.
        versionWriteGuard.rejectIfNotWritable(branchVersionId);
        if (branch.getStatus() != LayerVersionStatus.ACTIVE) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "활성 상태의 Branch 만 되돌릴 수 있습니다.");
        }
        if (entryKeys == null || entryKeys.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "되돌릴 항목을 최소 1개 선택해주세요.");
        }

        LayerVersion currentMain = queryService.getMainVersion(branch.getUniverseId());
        Long branchId = branch.getVersionId();
        Long baseVersionId = mergeCheckService.resolveMergeBase(branch, currentMain);

        // 선택 항목이 실제 branch 변경분인지 검증 — 없는 항목을 조용히 무시하면 "되돌렸다"는 보고가
        // 거짓이 된다 (partial merge 의 실재 검증과 같은 취지).
        SlDiffResult branchDiff = diffService.diffVersions(baseVersionId, branchId);
        Map<String, DiffEntry> branchEntryByKey = new HashMap<>();
        for (DiffEntry e : branchDiff.getEntries()) {
            branchEntryByKey.put(SlMergeCheckService.entryKeyOf(e), e);
        }
        List<String> missing = entryKeys.stream()
                .filter(k -> !branchEntryByKey.containsKey(k))
                .collect(Collectors.toList());
        if (!missing.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "선택한 항목이 Branch 변경분에 없습니다 (" + missing.size() + "건): " + String.join(", ", missing));
        }
        // 역방향 diff (branch → base). 이걸 branch 에 적용하면 선택 항목이 base 상태로 돌아간다.
        SlDiffResult reverseDiff = diffService.diffVersions(branchId, baseVersionId);
        // diff 는 대소문자만 다른 tableName 을 from 쪽 표기로 짝짓는다 — 그 semantic table 과 그 아래 semantic column·
        // Access Rule 은 두 방향에서 다른 entryKey 를 든다. 선택을 역방향의 키로 옮기고, 못 옮기면 조용히 빼지 않고 거부한다.
        Map<String, String> reverseKeyByFolded = new HashMap<>();
        for (DiffEntry e : reverseDiff.getEntries()) {
            reverseKeyByFolded.put(tableNameFoldedKeyOf(e), SlMergeCheckService.entryKeyOf(e));
        }
        Set<String> selectedKeys = new HashSet<>();
        List<String> unmatched = new ArrayList<>();
        for (String k : entryKeys) {
            String reverseKey = reverseKeyByFolded.get(tableNameFoldedKeyOf(branchEntryByKey.get(k)));
            if (reverseKey == null) {
                unmatched.add(k);
            } else {
                selectedKeys.add(reverseKey);
            }
        }
        if (!unmatched.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "선택한 항목을 base 로 되돌릴 변경에서 찾지 못했습니다 (" + unmatched.size() + "건): "
                            + String.join(", ", unmatched));
        }
        // 의존 확장 기준 version 은 base — 역방향 diff 의 ADDED 는 "base 에 있던 것을 되살린다"는 뜻이라
        // 그 자식 참조가 base 에 있다.
        Set<String> expandedKeys = mergeCheckService.expandWithDependencies(
                selectedKeys, reverseDiff.getEntries(), branchId, baseVersionId, ApplyMode.RESTORE);

        List<DiffEntry> entries = reverseDiff.getEntries().stream()
                .filter(e -> expandedKeys.contains(SlMergeCheckService.entryKeyOf(e)))
                .collect(Collectors.toList());
        if (entries.isEmpty()) return 0;

        SlDiffResult restoreDiff = SlDiffResult.builder().entries(entries).build();
        // base 가 닫힌 main 이면 키가 있던 시절의 Hide from everyone 을 되살릴 수 있다 — revert 와 같은 이유.
        Set<Long> hiddenBefore = atRestKeyGuard.hiddenFromEveryone(branchId);

        // applyDiff 전 stale 엔티티 방출(위 클래스독 순서 제약).
        entityManager.clear();
        diffApplyService.applyDiff(restoreDiff, branchId, baseVersionId);
        entityManager.flush();
        entityManager.clear();
        atRestKeyGuard.rejectIfRaised(branchId, hiddenBefore);
        // 컬럼만 되돌리면 그 뒤 Branch 에 단 Document Query 가 되살아난 Masking 을 읽을 수 있다.
        documentMaskingGuard.rejectIfAnyDocumentQueryReadsMaskedColumn(branchId);
        documentMaskingGuard.rejectIfAnyDocumentQueryReadsKeyedColumn(branchId);

        // branch 자신의 semantic 캐시만 stale — surgical 무효화.
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(branchId));

        log.info("Branch changes discarded: branchId={}, base={}, selected={}, applied={}, by={}",
                branchId, baseVersionId, entryKeys.size(), entries.size(), userId);
        return entries.size();
    }

    // 한 version 안에서 tableName 은 대소문자를 가리지 않고 유일하다(SL-I6) — 접어도 두 항목이 한 키로 뭉치지 않는다.
    // semantic column 이름은 접지 않는다.
    private static String tableNameFoldedKeyOf(DiffEntry e) {
        String key = SlMergeCheckService.entryKeyOf(e);
        String name = e.getName();
        if (e.getSourceId() == null || name == null || !key.endsWith(name)) return key;
        int dot = e.getCategory() == DiffCategory.COLUMN ? name.indexOf('.') : -1;
        String tableName = dot > 0 ? name.substring(0, dot) : name;
        return key.substring(0, key.length() - name.length())
                + tableName.toLowerCase(Locale.ROOT) + name.substring(tableName.length());
    }

    // ===== Diff & Conflict / Cascade preview =====

    @Transactional(readOnly = true)
    public SlDiffResult diffVersions(Long fromVersionId, Long toVersionId) {
        return diffService.diffVersions(fromVersionId, toVersionId);
    }

    @Transactional(readOnly = true)
    public ConflictCheckResult checkConflicts(Long branchVersionId) {
        ConflictCheckResult result = mergeCheckService.checkConflicts(branchVersionId);
        // 전체 entry 기준 EvalCase cascade preview를 함께 반환 — UI가 BranchDiffModal에 통합 표시.
        // partial 선택은 별도 endpoint(evalCaseCascadePreview)로 재계산.
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (!MAIN_BRANCH_NAME.equals(branch.getBranchName()) && result.getBranchDiff() != null) {
            LayerVersion currentMain = queryService.getMainVersion(branch.getUniverseId());
            EvalCaseMergeCascadeDto preview = evalCaseCascadeService.computeImpact(
                    currentMain.getVersionId(), branch.getUniverseId(), result.getBranchDiff());
            result.setEvalCaseCascadePreview(preview);
        }
        return result;
    }

    /**
     * Branch 가 merge base 에 없던 검증 issue 를 얼마나 들이는가 — 고른 항목과 상관없이 Branch 전체로 잰다. 그사이 main 에 오른
     * 변경과 만나서야 생기는 것은 잡지 못한다: merge 한 모습은 merge 가 돌아야 생기고, 그것을 미리 지으면 미리보기마다 merge 한
     * 번의 값이 든다. 트랜잭션을 열지 않는다 — version 전체를 두 번 검증하는 동안 연결을 붙들지 않는다.
     */
    public SlValidationResult previewValidation(Long branchVersionId) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main Branch 는 merge 미리보기 대상이 아닙니다.");
        }
        Long base = mergeCheckService.resolveMergeBase(branch, queryService.getMainVersion(branch.getUniverseId()));
        return validationService.introducedSince(validationService.baseline(base), branchVersionId);
    }

    /**
     * 부분 선택된 entry 기준으로 EvalCase cascade preview 재계산. BranchDiffModal 에서 checkbox
     * 토글 시 호출.
     */
    @Transactional(readOnly = true)
    public EvalCaseMergeCascadeDto previewEvalCaseCascade(
            Long branchVersionId, List<String> selectedEntryKeys) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        if (MAIN_BRANCH_NAME.equals(branch.getBranchName())) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "main Branch 는 cascade preview 대상이 아닙니다.");
        }
        LayerVersion currentMain = queryService.getMainVersion(branch.getUniverseId());
        SlDiffResult branchDiff = mergeCheckService.computeMergeDiff(branch, currentMain);

        Set<String> selectedKeys = selectedEntryKeys == null ? Set.of() : new HashSet<>(selectedEntryKeys);
        Set<String> expandedKeys = mergeCheckService.expandWithDependencies(selectedKeys, branchDiff.getEntries(),
                mergeCheckService.resolveMergeBase(branch, currentMain), branchVersionId);

        List<DiffEntry> filteredEntries = branchDiff.getEntries() == null ? List.of()
                : branchDiff.getEntries().stream()
                .filter(e -> {
                    String k = SlMergeCheckService.entryKeyOf(e);
                    return expandedKeys.contains(k);
                })
                .collect(Collectors.toList());
        SlDiffResult filteredDiff = SlDiffResult.builder().entries(filteredEntries).build();

        return evalCaseCascadeService.computeImpact(
                currentMain.getVersionId(), branch.getUniverseId(), filteredDiff);
    }

}
