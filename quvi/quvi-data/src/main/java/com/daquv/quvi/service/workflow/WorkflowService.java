package com.daquv.quvi.service.workflow;

import com.daquv.quvi.dto.trace.WorkflowFailure;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.inquirypurpose.InquiryPurposeGate;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.util.Utf8Text;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class WorkflowService {

    /** quvi_workflow 의 input_question 은 컬럼이 아니라 text_store 에 저장. */
    public static final String INPUT_QUESTION_FIELD = "inputQuestion";

    /** {@code quvi_workflow.parent_workflow_id} 의 길이. */
    public static final int PARENT_WORKFLOW_ID_MAX_LENGTH = 255;

    private final WorkflowRepository workflowRepository;
    private final TextStoreService textStoreService;
    private final SettingService settingService;
    private final InstanceIdProvider instanceIdProvider;

    @PersistenceContext
    private EntityManager entityManager;

    /**
     * Workflow 초기화. 기존 row 면 resume·input 갱신만, 없으면 신규 INSERT.
     *
     * @param workflowType 진입 분류 ({@link com.daquv.quvi.entity.WorkflowType} 상수).
     *                     신규 INSERT 시에만 박힌다 — sub-agent 위임으로 resume 분기 떨어지면
     *                     기존 값 유지 (한 turn = 한 type).
     */
    @Transactional
    public void initializeWorkflow(String workflowId, String userId, String inputQuestion,
                                   String workflowType) {
        initializeWorkflow(workflowId, userId, null, inputQuestion, workflowType);
    }

    /** @param universeId null 이면 그 사람의 지금 Universe — 남의 turn 을 대신 다루는 실행은 그 turn 의 것을 넘긴다 */
    @Transactional
    public void initializeWorkflow(String workflowId, String userId, Long universeId, String inputQuestion,
                                   String workflowType) {
        initializeWorkflow(workflowId, userId, universeId, inputQuestion, workflowType, null, null);
    }

    /**
     * @param parentWorkflowId 호출자가 알린 부모 turn(검증 전). 신규 INSERT 에만 적고 기존 행은 건드리지 않는다
     * @param sessionId 신규 INSERT 에만 적는다
     */
    @Transactional
    public void initializeWorkflow(String workflowId, String userId, Long universeId, String inputQuestion,
                                   String workflowType, String parentWorkflowId, String sessionId) {
        log.debug("initializeWorkflow start - workflowId: {}, workflowType: {}",
                workflowId, workflowType);

        Optional<Workflow> existingWorkflow = workflowRepository.findByWorkflowId(workflowId);

        if (existingWorkflow.isPresent()) {
            log.info("기존 Workflow 발견, 상태 업데이트 - workflowId: {}", workflowId);
            Workflow workflow = existingWorkflow.get();
            workflow.resume();
            workflow.setOwnerInstance(instanceIdProvider.get());
            workflow.setOwnerBootId(instanceIdProvider.bootId());
        } else {
            workflowRepository.save(newWorkflow(workflowId, userId, universeId, workflowType,
                    resolveParent(parentWorkflowId, userId, workflowId), sessionId));
        }

        // 길이 무제한 사용자 발화 — VARCHAR(4000) 컬럼이 아니라 text_store 에 분할 저장.
        // write() 는 delete-then-insert 라 resume 시 갱신도 동일 경로로 처리된다.
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, INPUT_QUESTION_FIELD, inputQuestion);

        log.debug("initializeWorkflow end - workflowId: {}", workflowId);
    }

    /**
     * 호출자가 정한 workflowId 로 새 turn 을 연다 — 그 행이 이미 있으면 동시에 들어온 같은 ID 가 먼저 커밋한 것이라도
     * 덮지 않고 {@link DataIntegrityViolationException} 을 던진다. {@link #initializeWorkflow} 와 달리 resume 하지 않는다.
     */
    @Transactional
    public void createWorkflow(String workflowId, String userId, String inputQuestion, String workflowType) {
        createWorkflow(workflowId, userId, inputQuestion, workflowType, null);
    }

    /** @param parentWorkflowId 호출자가 알린 부모 turn(검증 전) */
    @Transactional
    public void createWorkflow(String workflowId, String userId, String inputQuestion, String workflowType,
                               String parentWorkflowId) {
        createWorkflow(workflowId, userId, inputQuestion, workflowType, parentWorkflowId, null);
    }

    @Transactional
    public void createWorkflow(String workflowId, String userId, String inputQuestion, String workflowType,
                               String parentWorkflowId, String sessionId) {
        // save() 는 id 가 정해진 entity 를 merge 한다 — 그 SELECT 가 막 커밋된 행을 보면 UPDATE 로 남의 turn 을 덮는다.
        // persist 는 INSERT 만 내므로 기본키가 판정한다. 질문 쓰기 전에 flush 해야 덮기 전에 진다.
        try {
            entityManager.persist(newWorkflow(workflowId, userId, null, workflowType,
                    resolveParent(parentWorkflowId, userId, workflowId), sessionId));
            entityManager.flush();
        } catch (ConstraintViolationException e) {
            throw new DataIntegrityViolationException("workflowId 가 이미 있다 - " + workflowId, e);
        }
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, INPUT_QUESTION_FIELD, inputQuestion);
    }

    /** 그 turn 이 돈 Effort Preset 을 남긴다. null 이면 남기지 않는다 — 단계 없이 돈 turn 이다. 계약: 행을 만든 뒤에 부른다. */
    @Transactional
    public void recordEffortPreset(String workflowId, String effortPreset) {
        if (workflowId != null && effortPreset != null) {
            workflowRepository.updateEffortPreset(workflowId, effortPreset);
        }
    }

    /** 그 turn 이 물을 때 선 고른 기록을 남긴다 — {@link InquiryPurposeGate#UNDECLARED} 면 고른 기록 없이 선언 없는 turn 으로 남긴다. */
    @Transactional
    public void recordInquiryPurpose(String workflowId, Long inquiryPurposeChoiceId) {
        if (workflowId == null || inquiryPurposeChoiceId == null) {
            return;
        }
        if (inquiryPurposeChoiceId == InquiryPurposeGate.UNDECLARED) {
            workflowRepository.markInquiryPurposeUndeclared(workflowId);
        } else {
            workflowRepository.updateInquiryPurpose(workflowId, inquiryPurposeChoiceId);
        }
    }

    /** 그 turn 이 돈 Effort Preset. 단계 없이 돌았거나 기록 전의 turn 이면 null. */
    @Transactional(readOnly = true)
    public String effortPresetOf(String workflowId) {
        return workflowId == null ? null
                : workflowRepository.findByWorkflowId(workflowId).map(Workflow::getEffortPreset).orElse(null);
    }

    /**
     * 제출 — 어느 인스턴스도 가져가지 않은 {@code pending} 행과 입력을 남긴다. 호출자의 트랜잭션에 든다: 제출을 낳은 변경이
     * 커밋되면 이 행도 함께 남고, 되돌려지면 함께 사라진다.
     */
    @Transactional
    public void submitPending(String workflowId, String userId, Long universeId, String inputQuestion,
                              String workflowType) {
        Workflow workflow = newWorkflow(workflowId, userId, universeId, workflowType, null, null);
        workflow.setWorkflowStatus(WorkflowStatus.pending);
        workflow.setOwnerInstance(null);
        workflow.setOwnerBootId(null);
        workflowRepository.save(workflow);
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, INPUT_QUESTION_FIELD, inputQuestion);
    }

    /** 제출된 workflow 를 이 인스턴스가 가져간다 (pending → active, 조건부). 성공(true)은 정확히 한 호출에만 돌아간다. */
    @Transactional
    public boolean claimPending(String workflowId) {
        return workflowRepository.claimSubmitted(workflowId, WorkflowStatus.pending, WorkflowStatus.active,
                instanceIdProvider.get(), instanceIdProvider.bootId(), LocalDateTime.now()) == 1;
    }

    /**
     * 죽은 owner 의 active workflow 를 이 인스턴스가 가져간다 — owner 쌍이 지금도 ({@code oldOwner}, {@code oldBoot}) 일 때만(조건부).
     * {@code oldBoot} 가 null 이면 boot id 를 적지 않은 옛 행만 맞는다.
     *
     * <p>함정: "죽었다" 는 호출자가 <b>먼저</b> 판정해야 한다. 이 메서드는 owner 만 보므로 살아 있는 owner 의 turn 도 가져간다.
     */
    @Transactional
    public boolean takeOver(String workflowId, String oldOwner, String oldBoot) {
        String me = instanceIdProvider.get();
        String myBoot = instanceIdProvider.bootId();
        int taken;
        if (oldOwner == null) {
            taken = workflowRepository.takeOverUnowned(workflowId, WorkflowStatus.active, me, myBoot);
        } else if (oldBoot == null) {
            taken = workflowRepository.takeOverBootless(workflowId, WorkflowStatus.active, oldOwner, me, myBoot);
        } else {
            taken = workflowRepository.takeOver(workflowId, WorkflowStatus.active, oldOwner, oldBoot, me, myBoot);
        }
        return taken == 1;
    }

    // 이어 간 횟수와 시각 — 인수한 직후에는 마지막 node 저장이 옛것이라 이 시각을 보지 않으면 다른 인스턴스가 다시 가져간다.
    /** 이 workflow 를 지금까지 이어 간 횟수. */
    @Transactional(readOnly = true)
    public int resumeAttempts(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId)
                .map(Workflow::getResumeCount)
                .orElse(0);
    }

    /** 이 workflow 를 이어 갈 때마다 부른다 — 횟수를 올리고 이어 간 시각을 지금으로 적는다. */
    @Transactional
    public void recordResume(String workflowId) {
        workflowRepository.recordResume(workflowId, LocalDateTime.now());
    }

    /** 그 turn 에 LLM 이 Column Label 을 정한 SQL 항목 번호를 남긴다. */
    @Transactional
    public void recordDecidedLabelsIndex(String workflowId, int index) {
        workflowRepository.updateDecidedLabelsIndex(workflowId, index);
    }

    /** 사용자가 멈춘 turn 으로 표시한다 — history 와 시작 질문 수확이 읽는다. */
    @Transactional
    public void markUserStopped(String workflowId) {
        workflowRepository.markUserStopped(workflowId);
    }

    /** 마지막으로 이어 간 시각. 이어 간 적이 없으면 null. */
    @Transactional(readOnly = true)
    public LocalDateTime resumedAt(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).map(Workflow::getResumedAt).orElse(null);
    }

    /**
     * 호출자가 알린 부모를 쓸 수 있는 값으로 — 못 쓰면 null(부모 없는 turn). 기록은 화면 보조라 <b>거절하지 않고 무시한다</b>.
     *
     * <p>부모는 호출자의 turn 일 수도, 호출자만 아는 값일 수도 있어 quvi-data 에 있는지는 묻지 않는다. 있을 때만 그 turn 의 사람이
     * 호출자인지 본다 — 남의 turn 을 부모로 주장해 그 turn 의 질문 통계를 부풀리지 못하게 한다.
     */
    private String resolveParent(String raw, String userId, String childWorkflowId) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        // 받은 그대로 본다 — 앞뒤 공백을 깎아 쓰면 가시 ASCII 가 아닌 값이 다른 값으로 기록된다
        String parent = raw;
        if (parent.length() > PARENT_WORKFLOW_ID_MAX_LENGTH || !parent.chars().allMatch(c -> c > 0x20 && c < 0x7f)
                || parent.equals(childWorkflowId)) {
            log.warn("부모 workflowId 를 쓰지 않음(형식) - child: {}", childWorkflowId);
            return null;
        }
        boolean otherOwner = workflowRepository.findByWorkflowId(parent)
                .map(p -> p.getUserId() == null || !p.getUserId().equals(userId)).orElse(false);
        if (otherOwner) {
            log.warn("부모 workflowId 를 쓰지 않음(호출자의 turn 이 아님) - child: {}, parent: {}", childWorkflowId, parent);
            return null;
        }
        return parent;
    }

    // 출처를 읽다 실패해도(끝난 요청의 객체) turn 은 연다 — 출처만 빈다.
    private static AuditOrigin currentOrigin() {
        try {
            return AuditOrigin.current();
        } catch (RuntimeException e) {
            log.warn("turn 의 출처를 읽지 못해 비워 둡니다: {}", e.toString());
            return AuditOrigin.NONE;
        }
    }

    private Workflow newWorkflow(String workflowId, String userId, Long universeId, String workflowType,
                                 String parentWorkflowId, String sessionId) {
        AuditOrigin origin = currentOrigin();
        return Workflow.builder()
                .workflowId(workflowId)
                .clientIp(origin.clientIp())
                .channel(origin.channel())
                .parentWorkflowId(parentWorkflowId)
                .sessionId(sessionId)
                .userId(userId)
                // 답하는 Universe 를 그 turn 이 푸는 것과 같은 해소로 적는다 — 배정이 빈 행위자는 배포 기본
                .universeId(universeId != null ? universeId : settingService.universeIdOf(userId))
                .workflowStart(LocalDateTime.now())
                .workflowStatus(WorkflowStatus.active)
                .workflowType(workflowType)
                .ownerInstance(instanceIdProvider.get())
                .ownerBootId(instanceIdProvider.bootId())
                .build();
    }

    @Transactional
    public void completeWorkflow(String workflowId) {
        log.debug("completeWorkflow start - workflowId: {}", workflowId);
        workflowRepository.findByWorkflowId(workflowId).ifPresent(Workflow::complete);
        log.debug("completeWorkflow end - workflowId: {}", workflowId);
    }

    /** Trace 가 그 turn 에 보이는 걸린 시간 — 행이 없거나 아직 끝나지 않았으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Long> elapsedMs(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).map(Workflow::elapsedMs);
    }

    @Transactional
    public void markWorkflowError(String workflowId) {
        log.debug("markWorkflowError start - workflowId: {}", workflowId);
        workflowRepository.findByWorkflowId(workflowId).ifPresent(Workflow::markError);
        log.debug("markWorkflowError end - workflowId: {}", workflowId);
    }

    /**
     * error 로 끝난 turn 의 사유를 남긴다. 실패해도 turn 을 막지 않는다 — 상태 전이({@link #markWorkflowError})와 따로 부른다.
     */
    // @Transactional 을 달지 않는다 — 상태 전이와 한 트랜잭션이면 이 쓰기의 실패가 rollback-only 를 남겨 error 전이까지 되돌린다.
    public void recordFailure(String workflowId, WorkflowFailure failure) {
        try {
            workflowRepository.recordFailure(workflowId,
                    Utf8Text.truncateToBytes(failure.category(), Workflow.FAILURE_CATEGORY_MAX_BYTES),
                    Utf8Text.truncateToBytes(failure.message(), Workflow.FAILURE_MESSAGE_MAX_BYTES),
                    Utf8Text.truncateToBytes(failure.errorId(), Workflow.FAILURE_ERROR_ID_MAX_BYTES));
        } catch (Exception e) {
            log.warn("실패 사유 기록 실패 (무시) - workflowId={}, msg={}", workflowId, e.toString());
        }
    }

    /** 사용자 협조적 stop — 실행 중인 agent 를 끊지는 않는다(상태만 바꾼다). */
    @Transactional
    public void cancelWorkflow(String workflowId) {
        log.debug("cancelWorkflow start - workflowId: {}", workflowId);
        workflowRepository.findByWorkflowId(workflowId).ifPresent(Workflow::cancel);
        log.debug("cancelWorkflow end - workflowId: {}", workflowId);
    }

    /**
     * 되물음 대기 turn 을 재개로 가져온다 (waiting → active). 동시에 온 취소·재개 중 하나만 이긴다 —
     * 성공(true)은 정확히 한 호출에만 돌아간다.
     */
    @Transactional
    public boolean claimWaitingForResume(String workflowId) {
        // owner 도 같은 UPDATE 로 옮긴다 — 따로 쓰면 재개를 잡은 직후 죽은 turn 이 이전 owner 의 기동 정리에서 빠진다.
        return workflowRepository.claim(workflowId,
                WorkflowStatus.waiting, WorkflowStatus.active, instanceIdProvider.get(), instanceIdProvider.bootId()) == 1;
    }

    /** 명시 없이 새 질문이 온 session 의 대기 turn 을 끝낸다 (waiting → canceled, 조건부). */
    @Transactional
    public boolean retireWaiting(String workflowId) {
        return workflowRepository.compareAndSetStatus(workflowId,
                WorkflowStatus.waiting, WorkflowStatus.canceled, LocalDateTime.now()) == 1;
    }

    /** cancel-and-replace 로 앞 turn 을 끝낸다 (active → canceled, 조건부). 그 사이 끝난 turn 은 그대로 둔다. */
    @Transactional
    public boolean cancelForReplacement(String workflowId) {
        return workflowRepository.compareAndSetStatus(workflowId,
                WorkflowStatus.active, WorkflowStatus.canceled, LocalDateTime.now()) == 1;
    }

    // NL2SQL turn 의 실행 종단 셋 — active 일 때만 옮긴다. 교체·고아 정리가 먼저 끝낸 turn 을 다시 살리지 않는다
    // (다른 인스턴스가 교체한 turn 은 이 인스턴스에 취소 플래그가 없어 끝까지 돈다).

    @Transactional
    public boolean completeIfActive(String workflowId) {
        return workflowRepository.compareAndSetStatus(workflowId,
                WorkflowStatus.active, WorkflowStatus.completed, LocalDateTime.now()) == 1;
    }

    @Transactional
    public boolean markErrorIfActive(String workflowId) {
        return workflowRepository.compareAndSetStatus(workflowId,
                WorkflowStatus.active, WorkflowStatus.error, LocalDateTime.now()) == 1;
    }

    @Transactional
    public boolean waitingIfActive(String workflowId) {
        return workflowRepository.compareAndSetStatus(workflowId,
                WorkflowStatus.active, WorkflowStatus.waiting, null) == 1;
    }

    /**
     * 실행이 죽어 {@code active} 인 채 남은 turn 을 끝낸다 (active → error, 조건부).
     *
     * <p>함정: 호출자는 "죽었다"를 <b>먼저</b> 판정해야 한다. 이 메서드는 상태만 보므로 진행 중인 turn 에도 성공한다.
     *
     * <p>계약: 정리한 호출만 사유({@link WorkflowFailure#UNEXPECTED})를 남긴다 — 호출자가 따로 적지 않는다.
     */
    // @Transactional 을 달지 않는다 — 조건부 UPDATE 는 저장소가 제 트랜잭션으로 끝내고, 사유 쓰기의 실패가 그 전이를 되돌리지 않는다.
    public boolean retireOrphan(String workflowId) {
        if (workflowRepository.compareAndSetStatus(workflowId,
                WorkflowStatus.active, WorkflowStatus.error, LocalDateTime.now()) != 1) {
            return false;
        }
        // 죽은 실행은 사람에게 문장을 내지 못했다 — 문구 없이 분류와 오류 ID 만 남긴다.
        recordFailure(workflowId, new WorkflowFailure(WorkflowFailure.UNEXPECTED, null, workflowId));
        return true;
    }

    @Transactional(readOnly = true)
    public Optional<Workflow> findByWorkflowId(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId);
    }

}