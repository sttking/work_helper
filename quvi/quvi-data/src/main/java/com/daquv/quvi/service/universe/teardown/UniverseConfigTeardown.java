package com.daquv.quvi.service.universe.teardown;

import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.migration.boot.CustomContextNodesBackfill;
import com.daquv.quvi.repository.ApprovalRequestRepository;
import com.daquv.quvi.repository.ApprovalRuleRepository;
import com.daquv.quvi.repository.DetectionRepository;
import com.daquv.quvi.repository.McpBranchPointerRepository;
import com.daquv.quvi.repository.NodeConfigRepository;
import com.daquv.quvi.repository.QuviBotBranchPointerRepository;
import com.daquv.quvi.repository.SignupCodeRepository;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.repository.StarterQuestionRepository;
import com.daquv.quvi.repository.UniverseConfigRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.anomaly.AnomalyRulesStore;
import com.daquv.quvi.repository.ConversationTriggerFireRepository;
import com.daquv.quvi.repository.ConversationTriggerRunRepository;
import com.daquv.quvi.service.guardrail.GuardrailPolicyService;
import com.daquv.quvi.service.listfolder.ListFolderService;
import com.daquv.quvi.service.mcpevent.McpEventStore;
import com.daquv.quvi.service.notification.NotificationLedger;
import com.daquv.quvi.service.notification.NotificationSettings;
import com.daquv.quvi.service.notification.NotificationSettingsStore;
import com.daquv.quvi.service.agent.ContextScopeService;
import com.daquv.quvi.service.sl.SlTableOwnerService;
import com.daquv.quvi.service.sl.drift.DriftWatchStore;
import com.daquv.quvi.service.starterquestion.StarterQuestionService;
import com.daquv.quvi.service.eval.EvalProfileService;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * node 배선·Universe 설정·콘솔 agent·MCP 채널의 Branch 포인터·Signup Code·Starter Question·Semantic Table Owner·Approval Rule·Approval Request·Assignment Condition·Universe 에 매인
 * text_store 칸 — 전부 그 Universe 의 id 하나로 잡힌다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UniverseConfigTeardown implements UniverseTeardownStep {

    private final SignupCodeRepository signupCodeRepository;
    private final DetectionRepository detectionRepository;
    private final QuviBotBranchPointerRepository quvibotBranchPointerRepository;
    private final McpBranchPointerRepository mcpBranchPointerRepository;
    private final StarterQuestionRepository starterQuestionRepository;
    private final StarterQuestionService starterQuestionService;
    private final SlTableOwnerService slTableOwnerService;
    private final SlTableOwnerRepository slTableOwnerRepository;
    private final ApprovalRuleRepository approvalRuleRepository;
    private final ApprovalRequestRepository approvalRequestRepository;
    private final NodeConfigRepository nodeConfigRepository;
    private final ContextScopeService contextScopeService;
    private final UniverseConfigRepository universeConfigRepository;
    private final UniverseAssignmentService assignmentService;
    private final ListFolderService listFolderService;
    private final TextStoreService textStoreService;
    private final ConversationTriggerRunRepository conversationTriggerRuns;
    private final ConversationTriggerFireRepository conversationTriggerFires;
    private final NotificationSettingsStore notificationSettingsStore;
    private final NotificationLedger notificationLedger;
    private final McpEventStore mcpEventStore;
    private final GuardrailPolicyService guardrailPolicyService;
    private final AnomalyRulesStore anomalyRulesStore;
    private final DriftWatchStore driftWatchStore;
    private final EvalProfileService evalProfileService;
    private final CustomContextNodesBackfill customContextNodesBackfill;

    @Override
    public void count(Long universeId, UniverseDeletionSummary.UniverseDeletionSummaryBuilder summary) {
        summary.signupCodes(signupCodeRepository.countByUniverseId(universeId))
                .starterQuestions(starterQuestionRepository.countByUniverseId(universeId))
                .semanticTableOwners(slTableOwnerRepository.countByUniverseId(universeId))
                .approvalRules(approvalRuleRepository.countByUniverseId(universeId))
                .approvalRequests(approvalRequestRepository.countByUniverseId(universeId))
                .assignmentConditions(assignmentService.conditionOf(universeId) != null ? 1 : 0)
                .detections(detectionRepository.countByUniverseId(universeId))
                .quvibotBranchPointers(quvibotBranchPointerRepository.countByUniverseId(universeId))
                .mcpBranchPointers(mcpBranchPointerRepository.countByUniverseId(universeId))
                .notificationRecipients(storedNotificationRecipients(universeId))
                .mcpEvents(mcpEventStore.entries(universeId).size())
                .mcpEventSubscriptions(mcpEventStore.count(universeId))
                .guardrailRules(universeGuardrailRules(universeId))
                .anomalyWatches(anomalyRulesStore.stored(universeId) ? 1 : 0)
                .driftWatches(driftWatchStore.stored(universeId) ? 1 : 0)
                .evalProfiles(evalProfileService.names(universeId).size())
                .listFolders(listFolderService.countInUniverse(universeId))
                .universeSettings(universeConfigRepository.findByUniverseId(universeId).size());
    }

    // 저장한 적 없는 Universe 가 보이는 옛 받는 곳은 배포 설정에서 온 것이라 해체가 지우지 않는다.
    private long storedNotificationRecipients(Long universeId) {
        NotificationSettingsStore.Loaded loaded = notificationSettingsStore.load(universeId);
        List<NotificationSettings.Recipient> recipients = loaded.settings().getRecipients();
        return loaded.stored() && recipients != null ? recipients.size() : 0;
    }

    // 깨진 정책 문서 하나가 요약을 통째로 실패시키면 해체 자체를 시작할 수 없다 — 해체는 그 칸을 읽지 않고 지운다.
    private long universeGuardrailRules(Long universeId) {
        try {
            return guardrailPolicyService.read(universeId).rules().size();
        } catch (RuntimeException e) {
            log.warn("[universe-teardown] Guardrail 규칙 수를 세지 못함 (universeId={}): {}", universeId, e.toString());
            return 0;
        }
    }

    @Override
    public List<Runnable> deletions(Long universeId) {
        return List.of(() -> {
            // 이 Universe 로 발행된 코드는 갈 곳이 사라진다. 남겨 두면 가입 경로가 매번 실재하지 않는
            // Universe 를 찾다 거절하는데, 그 거절은 코드가 잘못됐다는 답과 구별되지 않는다.
            signupCodeRepository.deleteByUniverseId(universeId);
            detectionRepository.deleteByUniverseId(universeId);
            // 사람이 콘솔 agent·MCP 채널에서 마지막에 쓰던 Branch — 가리키는 Universe 와 Branch 가 함께 사라진다.
            quvibotBranchPointerRepository.clearUniverse(universeId);
            mcpBranchPointerRepository.clearUniverse(universeId);
            starterQuestionService.deleteByUniverse(universeId);
            // 사람이 고를 수 있는 모델 목록도 그 Universe 의 것이다.
            textStoreService.deleteByEntity(
                    TextStoreEntityType.ALLOWED_LLM_MODELS, String.valueOf(universeId));
            // 오너와 조건은 지운 것으로 남긴다 — 고친 적 없는 항목도 직전 모습이 남아야 한다(각 서비스가 남긴다).
            slTableOwnerService.deleteFor(universeId);
            // Approval Rule 과 그 Universe 의 신청 — 신청의 글(사유·결정 메모)이 신청 id 로 text_store 에 있어 행보다 먼저 지운다.
            // Custom Role 은 배포 전체의 것이라 남는다.
            textStoreService.deleteByEntityIds(TextStoreEntityType.APPROVAL_REQUEST,
                    approvalRequestRepository.findIdsByUniverseId(universeId).stream().map(String::valueOf).toList());
            approvalRequestRepository.deleteByUniverseId(universeId);
            approvalRuleRepository.deleteByUniverseId(universeId);
            // θ/k override 는 더 쓰지 않지만 옛 행이 남아 있을 수 있다 — Universe 와 함께 지운다.
            nodeConfigRepository.deleteAll(nodeConfigRepository.findAllRowsByUniverseId(universeId));
            contextScopeService.deleteLegacy(universeId);
            customContextNodesBackfill.forgetUniverse(universeId);
            // Assignment Condition 의 수명은 그 Universe 의 수명이다 — 남기면 사라진 Universe 를 가리키는 조건이 남고,
            // 그 조건은 아무 목록에도 문제로 안 잡힌 채 다른 조건과 "복수로 걸림" 을 만든다. 조건은 설정 행에 살므로 행보다 먼저.
            if (assignmentService.conditionOf(universeId) != null) {
                assignmentService.deleteFor(universeId);
            }
            textStoreService.deleteByEntity(
                    TextStoreEntityType.UNIVERSE_ASSIGNMENT, String.valueOf(universeId));
            // 배포 축 설정 행은 universe_id 가 비어 있어 매칭되지 않는다 — 남는 것이 맞다.
            universeConfigRepository.deleteAll(universeConfigRepository.findByUniverseId(universeId));
            // Eval Profile 은 그 Universe 의 Eval Case 가 쓰는 입력이다 — Eval Case 와 함께 간다.
            textStoreService.deleteByEntity(
                    TextStoreEntityType.EVAL_PROFILE, String.valueOf(universeId));
            // Masking Exception 의 옛 칸(컬럼보다 길어 옮기지 못한 것)이 남아 있을 수 있다 — 새 값은 설정 행과 함께 간다.
            textStoreService.deleteByEntity(
                    TextStoreEntityType.MASKING_EXCEPTION, String.valueOf(universeId));
            // 방치 branch 자동 닫기의 옛 칸(규칙·마지막 정리 시각)이 남아 있을 수 있다 — 새 값은 설정 행과 함께 간다.
            textStoreService.deleteByEntity(
                    TextStoreEntityType.BRANCH_AUTO_CLOSE, String.valueOf(universeId));
            textStoreService.deleteByEntity(
                    TextStoreEntityType.CONVERSATION_TRIGGER, String.valueOf(universeId));
            // Trigger 마다의 받은 사람 기록·실패 사유 칸(entityId = "{universeId}:{triggerId}").
            textStoreService.deleteByEntityIdPrefix(TextStoreEntityType.CONVERSATION_TRIGGER, universeId + ":");
            conversationTriggerRuns.deleteByUniverseId(universeId);
            conversationTriggerFires.deleteByUniverseId(universeId);
            textStoreService.deleteByEntity(TextStoreEntityType.MCP_EVENT, String.valueOf(universeId));
            // 그 Universe 의 목록 폴더 전부(Trigger·MCP Event·Notification·Document·Code Mapping).
            listFolderService.purgeUniverse(universeId);
            mcpEventStore.deleteUniverse(universeId);
            // Notification 의 받는 곳·조건은 그 Universe 의 binding 에서 도는 SQL 이라 Universe 밖에서는 판정할 수 없다.
            textStoreService.deleteByEntity(
                    TextStoreEntityType.NOTIFICATION, String.valueOf(universeId));
            notificationLedger.deleteFor(universeId);
            textStoreService.deleteByEntity(TextStoreEntityType.ANOMALY_WATCH, String.valueOf(universeId));
            driftWatchStore.deleteUniverse(universeId);
            textStoreService.deleteByEntity(TextStoreEntityType.CHAT_SCREEN_TEXT, String.valueOf(universeId));
            textStoreService.deleteByEntity(TextStoreEntityType.WEB_SEARCH, String.valueOf(universeId));
            // 그 Universe 의 Guardrail 규칙 층. 이벤트는 감사 근거라 남는다.
            textStoreService.deleteByEntity(TextStoreEntityType.GUARDRAIL, GuardrailPolicyService.entityIdOf(universeId));
        });
    }
}
