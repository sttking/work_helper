package com.daquv.quvi.service.workflow;

import com.daquv.quvi.entity.SupportCallLink;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.GenerationRepository;
import com.daquv.quvi.repository.Nl2sqlResultRepository;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.RewriteProposalClaimRepository;
import com.daquv.quvi.repository.SupportCallLinkRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.AnalysisEvidenceStore;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultRowStore;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.stream.Collectors;

/**
 * turn(Workflow) 하나와 그 아래 기록, 그 turn 을 대상으로 부른 Support Call 을 DB 에서 지운다 — 만료 정리({@link WorkflowPurgeScheduler},
 * {@link ConversationRetentionScheduler})가 같은 사슬을 쓴다.
 *
 * <p>호출 순서: 결과 본문과 행은 {@link #emptyResultSlice} 로 조각마다 커밋하며 먼저 비우고, {@link #deleteWorkflow} 는 그 뒤에
 * 한 트랜잭션으로 부른다. 둘을 한 번에 하면 결과 하나가 수백만 행일 때 한 문장이 같은 표의 다른 쓰기를 오래 막는다.
 */
@Component
@RequiredArgsConstructor
public class WorkflowDataEraser {

    // 결과 하나가 수백만 행일 수 있어 한 문장으로 지우면 그동안 같은 테이블의 다른 쓰기가 그 뒤에 줄을 선다.
    // 조각마다 커밋해 문장 하나를 짧게 유지한다 — OrphanResultSweepScheduler 와 같은 값이다.
    private static final int SLICE_FIELDS = 1000;
    private static final int SLICE_ROWS = 1000;

    private final GenerationRepository generationRepository;
    private final NodeRepository nodeRepository;
    private final WorkflowRepository workflowRepository;
    private final TextStoreService textStoreService;
    private final AnalysisEvidenceStore analysisEvidenceStore;
    private final Nl2sqlResultRepository nl2sqlResultRepository;
    private final RewriteProposalClaimRepository rewriteProposalClaimRepository;
    private final SupportCallLinkRepository supportCallLinkRepository;
    private final Nl2sqlResultRowStore resultRowStore;

    /**
     * 결과 본문(text_store)을 먼저, 다 비면 결과 행을 한 조각 지운다. turn 은 둘 다 빌 때만 지우므로 중간에 멈춰도
     * 다음 주기에 다시 잡힌다.
     */
    public int emptyResultSlice(String workflowId) {
        int deleted = textStoreService.deleteFieldsSlice(TextStoreEntityType.NL2SQL_RESULT, workflowId, SLICE_FIELDS);
        return deleted != 0 ? deleted : resultRowStore.deleteSlice(workflowId, SLICE_ROWS);
    }

    public void deleteWorkflow(String workflowId) {
        // 그 turn 을 대상으로 부른 Support Call 은 발화와 앞선 발화를 요청 본문에 담는다 — 링크 행이 지워지기 전에 읽어 같이 지운다.
        // 대상 없는 호출(색인·수확·설정)은 대화 본문이 없어 여기서 찾지 않는다.
        List<String> callIds = supportCallLinkRepository.findBySubjectWorkflowId(workflowId).stream()
                .map(SupportCallLink::getCallWorkflowId).collect(Collectors.toList());
        for (String callId : callIds) {
            deleteRecords(callId);
        }
        deleteRecords(workflowId);
    }

    private void deleteRecords(String workflowId) {
        // text_store 사전 삭제 (본 테이블 삭제 전)
        textStoreService.deleteByEntityIds(TextStoreEntityType.GENERATION,
                generationRepository.findIdsByWorkflowId(workflowId));
        textStoreService.deleteByEntityIds(TextStoreEntityType.NODE, nodeRepository.findIdsByWorkflowId(workflowId));
        // workflow.input_question 은 text_store(WORKFLOW) 에 있으므로 본 테이블 삭제 전 정리.
        textStoreService.deleteByEntityIds(TextStoreEntityType.WORKFLOW, List.of(workflowId));
        analysisEvidenceStore.deleteTags(workflowId);
        rewriteProposalClaimRepository.deleteByWorkflowId(workflowId);
        supportCallLinkRepository.deleteByWorkflowId(workflowId);
        // 결과 저장소도 workflowId 로 키된다 — 본문과 행은 앞서 비웠고, 여기서는 결과 메타만 남아 있다.
        nl2sqlResultRepository.deleteByWorkflowIdIn(List.of(workflowId));

        // FK 순서: generation → node → workflow
        generationRepository.deleteByWorkflowId(workflowId);
        nodeRepository.deleteByWorkflowId(workflowId);
        workflowRepository.deleteByWorkflowId(workflowId);
    }
}
