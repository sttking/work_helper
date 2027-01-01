package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.branch.SlBranchWriters;
import com.daquv.quvi.entity.LayerVersion;
import com.daquv.quvi.entity.LayerVersionStatus;
import com.daquv.quvi.entity.SemanticTable;
import com.daquv.quvi.service.event.SemanticCacheEvents;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.LayerVersionRepository;
import com.daquv.quvi.repository.PrSelectedEntryRepository;
import com.daquv.quvi.repository.SlPrReviewRepository;
import com.daquv.quvi.repository.RetrievalConfigRepository;
import com.daquv.quvi.repository.SemanticColumnRepository;
import com.daquv.quvi.repository.SemanticExpressionRepository;
import com.daquv.quvi.repository.SemanticJoinRepository;
import com.daquv.quvi.repository.SemanticTableRepository;
import com.daquv.quvi.repository.SemanticAccessRuleRepository;
import com.daquv.quvi.service.agentcustomcontext.AgentCustomContextService;
import com.daquv.quvi.service.tooltuning.ToolTuningService;
import com.daquv.quvi.service.prompt.PromptManagementService;
import com.daquv.quvi.service.decision.DecisionExampleVersionService;
import com.daquv.quvi.service.decoding.DecodingRuleVersionService;
import com.daquv.quvi.service.document.DocumentVersionService;
import com.daquv.quvi.service.sl.codemapping.CodeMappingVersionService;
import com.daquv.quvi.service.responseformat.ResponseFormatManagementService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.eval.EvalRunService;
import com.daquv.quvi.service.tool.ToolManagementService;
import com.daquv.quvi.service.agent.WiringVersioning;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

import static com.daquv.quvi.entity.LayerVersion.MAIN_BRANCH_NAME;

/**
 * SL version의 cascade delete 단일 책임. 한 version row 삭제 시 따라가야 할 정리를 모두 모은다.
 *
 * <p>Code Mapping 은 그 version 의 정의·수기 값만 지운다 — 수집 값은 version 들이 함께 쓰므로 남는다.
 *
 * <p>ACTIVE main version 과 살아 있는 Branch 가 갈라져 나온 version 은 삭제 거부. merge 흐름에서 Branch
 * 정리, revert 흐름에서 stale main 정리, 사용자 명시 삭제 모두 이 단일 경로로 흐른다.
 *
 * <p>⛔ 아래 자식들은 <b>enforced FK 가 없는 논리 참조</b>다 — DB 가 대신 지워주지 않으므로 여기서
 * 빠뜨리면 그대로 고아 행이 된다. 새 자식 테이블을 붙일 때 이 경로에 삭제를 추가하는 것이
 * 이 repo 의 규약이다 (참조무결성·cascade 는 app 이 단일 소유).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SlVersionDeletionService {

    private final LayerVersionRepository versionRepository;
    private final SemanticTableRepository tableRepository;
    private final SemanticColumnRepository columnRepository;
    private final SemanticExpressionRepository expressionRepository;
    private final SemanticJoinRepository joinRepository;
    private final SemanticAccessRuleRepository accessRuleRepository;
    private final RetrievalConfigRepository retrievalConfigRepository;
    private final PrSelectedEntryRepository prSelectedEntryRepository;
    private final SlPrReviewRepository prReviewRepository;
    private final SlBranchWriters branchWriters;
    private final PromptManagementService promptManagementService;
    private final ToolManagementService toolManagementService;
    private final ResponseFormatManagementService responseFormatManagementService;
    private final WiringVersioning wiringVersioning;
    private final ColumnDescriptionHelper columnDescriptionHelper;
    private final TableSourceCommentHelper tableSourceCommentHelper;
    private final EvalRunService evalRunService;
    private final EvalCaseVersionService evalCaseVersionService;
    private final AgentCustomContextService agentCustomContextService;
    private final CodeMappingVersionService codeMappingVersionService;
    private final DocumentVersionService documentVersionService;
    private final DecodingRuleVersionService decodingRuleVersionService;
    private final DecisionExampleVersionService decisionExampleVersionService;
    private final VersionSettingService versionSettingService;
    private final ToolTuningService toolTuningService;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional
    public void deleteVersion(Long versionId) {
        LayerVersion version = versionRepository.findById(versionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));

        if (MAIN_BRANCH_NAME.equals(version.getBranchName()) && version.getStatus() == LayerVersionStatus.ACTIVE) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "활성 main Version 은 삭제할 수 없습니다.");
        }
        // 지우면 PR 기록이 판정과 함께 사라진다 — 제안자는 취소하고, 남의 PR 은 Maintainer 가 닫은 뒤 지운다.
        if (version.getStatus() == LayerVersionStatus.PR_OPEN) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "PR 이 열린 Branch 는 지울 수 없습니다 — 제안자가 PR 을 취소하거나 Semantic Layer Maintainer 가 닫은 뒤 지우세요.");
        }
        // 살아 있는 Branch 의 merge 는 이 version 을 기준으로 충돌을 잰다 — 지우면 기준 없이 merge 될 자리가 생긴다.
        // 옛 main 끼리의 사슬과 닫힌 Branch 는 막지 않는다: 막으면 이력을 영영 정리할 수 없다.
        List<String> forkedFromHere = versionRepository.findBySourceVersionIdAndBranchNameNotAndStatusIn(
                        versionId, MAIN_BRANCH_NAME, List.of(LayerVersionStatus.ACTIVE, LayerVersionStatus.PR_OPEN))
                .stream().map(LayerVersion::getBranchName).toList();
        if (!forkedFromHere.isEmpty()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "이 version 에서 갈라져 나온 Branch 가 아직 살아 있어 삭제할 수 없습니다: "
                            + String.join(", ", forkedFromHere)
                            + ". 그 Branch 를 merge·rebase 하거나 닫은 뒤 다시 시도하세요.");
        }
        // 위의 PR_OPEN 판정은 잠그지 않은 읽기다 — 그사이 PR 이 열렸으면 여기서 멈춰야 열린 PR 이 판정 기록과 함께 지워지지 않는다.
        if (versionRepository.claimForDeleteUnlessPrOpen(versionId, LocalDateTime.now()) == 0) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "그사이 PR 이 열렸거나 version 이 지워졌습니다 — 화면을 새로고침해 주세요.");
        }
        cascadeDeleteVersion(version);
    }

    /**
     * 범위 해체 전용 진입점 — <b>활성 main 도 지운다.</b> 위 {@link #deleteVersion} 의 거부는 "이 범위는
     * 계속 산다" 를 전제로 배포된 Semantic Layer 를 지키는 것인데, 해체에서는 그 전제가 없다: 활성 main 을
     * 남기면 anchor 를 못 지워 범위가 영영 반쯤 지워진 채로 남는다.
     *
     * <p>멱등 — 이미 지워진 version 은 no-op 다. 해체는 중간에 끊고 재실행하는 것이 정상 경로라
     * 없는 것을 못 찾았다고 던지면 재실행이 첫 단계에서 죽는다.
     */
    @Transactional
    public void deleteVersionForTeardown(Long versionId) {
        if (versionId == null) return;
        versionRepository.findById(versionId).ifPresent(this::cascadeDeleteVersion);
    }

    /**
     * merge 가 끝난 branch 를 닫는다 — 정의 data 는 지우고 <b>행과 PR 기록(선택 집합·판정), 그 branch 에서 돈
     * run 은 남긴다.</b> 새 main 이 {@code sourceVersionId} 로 이 행을 가리켜, 이력이 "누가 제안하고 누가 승인하고
     * 누가 들였나" 를 답하고 테스트 결과가 이 행을 거쳐 이어진다. 닫힌 행은 사람이 지울 때({@link #deleteVersion})
     * 기록·run 과 함께 간다 — 그 뒤로는 새 main 이 이 행 너머의 결과를 잃는다.
     */
    @Transactional
    public void retireMergedBranch(Long branchVersionId, String mergedBy) {
        LayerVersion branch = versionRepository.findById(branchVersionId)
                .orElseThrow(() -> new BusinessException(ExceptionMessage.NOT_FOUND));
        deleteVersionData(branch, RunRetention.KEEP);
        branch.markMerged(mergedBy);
        versionRepository.save(branch);
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(branchVersionId));
        log.info("Merged Branch closed: versionId={}, mergedBy={}", branchVersionId, mergedBy);
    }

    /** 손자 → 자식 → 부모 순으로 정리한다. 삭제 가능 여부 가드는 호출자가 책임진다. */
    private void cascadeDeleteVersion(LayerVersion version) {
        Long versionId = version.getVersionId();
        prSelectedEntryRepository.deleteByVersionId(versionId);
        prReviewRepository.deleteByVersionId(versionId);
        branchWriters.deleteForVersion(versionId);
        deleteVersionData(version, RunRetention.DELETE);
        versionRepository.deleteById(versionId);
        eventPublisher.publishEvent(new SemanticCacheEvents.VersionChanged(versionId));
        log.info("SL version deleted: versionId={}", versionId);
    }

    /** version 에 매달린 정의 data 전부 — version 행과 PR 기록은 건드리지 않는다. */
    private void deleteVersionData(LayerVersion version, RunRetention runs) {
        Long versionId = version.getVersionId();
        SlDiffMemo.forget(versionId);

        joinRepository.deleteByVersionId(versionId);
        expressionRepository.deleteByVersionId(versionId);
        List<SemanticTable> tables = tableRepository.findByVersionIdOrderByNameAsc(versionId);
        for (SemanticTable table : tables) {
            // RLS 는 version 이 아니라 semantic table 의 자식이라 이 루프 안에서 지운다.
            accessRuleRepository.deleteByVersionIdAndTableId(table.getVersionId(), table.getTableId());
            columnDescriptionHelper.deleteByTable(table.getVersionId(), table.getTableId());
            columnRepository.deleteByVersionIdAndTableId(table.getVersionId(), table.getTableId());
        }
        tableSourceCommentHelper.deleteAll(versionId, tables.stream().map(SemanticTable::getTableId).toList());
        tableRepository.deleteByVersionId(versionId);

        // Prompt/Tool/ResponseFormat 의 domain cleanup(예: Prompt content TextStore 분할 row)
        // 은 각 ManagementService 가 책임.
        promptManagementService.deleteByScope(versionId);
        toolManagementService.deleteByScope(versionId);
        responseFormatManagementService.deleteByScope(versionId);
        agentCustomContextService.deleteByScope(versionId);
        wiringVersioning.deleteByScope(versionId);
        codeMappingVersionService.deleteByScope(versionId);
        documentVersionService.deleteByScope(versionId);
        decodingRuleVersionService.deleteByScope(versionId);
        decisionExampleVersionService.deleteByScope(versionId);
        versionSettingService.deleteByScope(versionId);
        toolTuningService.deleteByScope(versionId);

        // global config(version_id IS NULL)는 매칭되지 않아 보존된다.
        retrievalConfigRepository.deleteByVersionId(versionId);

        if (runs == RunRetention.DELETE) {
            evalRunService.deleteRunsByVersionId(versionId);
        }
        // run 뒤에 지운다 — 결과가 먼저 사라져야 Eval Case 삭제가 남의 결과 포인터를 비우지 않는다.
        evalCaseVersionService.deleteByVersion(versionId);
    }

    private enum RunRetention { KEEP, DELETE }
}
