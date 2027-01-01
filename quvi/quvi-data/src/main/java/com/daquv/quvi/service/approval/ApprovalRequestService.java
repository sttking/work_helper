package com.daquv.quvi.service.approval;

import com.daquv.quvi.dto.approval.ApprovalRequestPage;
import com.daquv.quvi.dto.approval.ApprovalRequestView;
import com.daquv.quvi.dto.approval.ReleaseStatus;
import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalRule;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApprovalState;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ApprovalRequestRepository;
import com.daquv.quvi.repository.ApprovalRuleRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.user.UserDeletionParticipant;
import com.daquv.quvi.util.PageBounds;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 신청 → 결정 → Permit 의 틀. 신청과 그 결말을 저장하고 결정마다 누가 결정할 수 있는지 다시 잰다.
 *
 * <p>invariant: 만료는 저장하지 않는다 — PENDING 의 기다림과 APPROVED 의 끝은 읽는 그때 시계로 잰다. 결정·취소·거둠은 신청 행을 잠가 한
 * 번에 하나만 선다. 신청·결정·바깥으로 보냄·바깥 결정을 받음마다 Audit Log 한 줄이 남고, 거절도 한 줄이다.
 */
@Service
public class ApprovalRequestService implements UserDeletionParticipant {

    /** 한 신청이 구할 수 있는 최장 일수 — Approval Rule 의 상한도 이 값을 넘지 못한다. */
    public static final int MAX_DAYS = ApprovalRuleService.MAX_DAYS_CEILING;

    static final int REASON_MAX = 2000;
    static final int NOTE_MAX = 2000;
    private static final String FIELD_REASON = "reason";
    private static final String FIELD_NOTE = "decisionNote";

    private final ApprovalRequestRepository requestRepository;
    private final ApprovalRuleRepository ruleRepository;
    private final UserRepository userRepository;
    private final SettingService settingService;
    private final TextStoreService textStoreService;
    private final ReleaseTargets targets;
    private final ExternalApprovalGateway gateway;
    private final ApprovalCapabilityService capability;
    private final ApprovalAuditTrail audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final int pendingDays;

    @Autowired
    public ApprovalRequestService(ApprovalRequestRepository requestRepository, ApprovalRuleRepository ruleRepository,
                                  UserRepository userRepository, SettingService settingService,
                                  TextStoreService textStoreService, ReleaseTargets targets,
                                  ExternalApprovalGateway gateway, ApprovalCapabilityService capability,
                                  ApprovalAuditTrail audit, ApplicationEventPublisher events,
                                  @Value("${quvi.approval.pending-days:14}") int pendingDays) {
        this(requestRepository, ruleRepository, userRepository, settingService, textStoreService, targets, gateway,
                capability, audit, events, Clock.systemDefaultZone(), pendingDays);
    }

    ApprovalRequestService(ApprovalRequestRepository requestRepository, ApprovalRuleRepository ruleRepository,
                           UserRepository userRepository, SettingService settingService,
                           TextStoreService textStoreService, ReleaseTargets targets,
                           ExternalApprovalGateway gateway, ApprovalCapabilityService capability,
                           ApprovalAuditTrail audit, ApplicationEventPublisher events, Clock clock, int pendingDays) {
        this.requestRepository = requestRepository;
        this.ruleRepository = ruleRepository;
        this.userRepository = userRepository;
        this.settingService = settingService;
        this.textStoreService = textStoreService;
        this.targets = targets;
        this.gateway = gateway;
        this.capability = capability;
        this.audit = audit;
        this.events = events;
        this.clock = clock;
        this.pendingDays = pendingDays;
    }

    /**
     * Permit 의 길이 — 신청한 일수, 결정이 정한 일수(정했다면), Approval Rule 의 상한 중 가장 짧은 것. 결정이 신청보다 넓힐 수 없다.
     *
     * @param decided 결정이 정한 일수, 정하지 않았으면 null
     */
    public static int clampDays(int requested, Integer decided, int ruleCap) {
        return Math.min(Math.min(requested, decided == null ? Integer.MAX_VALUE : decided), ruleCap);
    }

    // ── 신청 ────────────────────────────────────────────────────────────────

    /**
     * Masking Release 를 신청한다. 신청자의 Universe 에 그 동작의 Approval Rule 이 없거나 쓸 수 없는 승인 방식이면 거절한다.
     * 가리키는 결과는 신청자가 질문한 turn 의 것이어야 하고, 같은 결과로 진행 중인 신청이나 유효한 Permit 가 있으면 거절한다.
     */
    @Transactional
    public ApprovalRequestView request(String userId, String workflowId, Integer itemIndex, String reason, Integer days) {
        String scope = "workflow=" + workflowId + " item=" + itemIndex + " days=" + days;
        try {
            return place(userId, workflowId, itemIndex, reason, days, scope);
        } catch (ApprovalRefusalException e) {
            audit.refused(userId, ApprovalAuditTrail.REQUEST, workflowId + "#" + itemIndex, e.getRefusal(),
                    "action=" + ApprovalAction.MASKING_RELEASE + " " + scope);
            throw e;
        }
    }

    private ApprovalRequestView place(String userId, String workflowId, Integer itemIndex, String reason,
                                      Integer days, String scope) {
        LocalDateTime now = LocalDateTime.now(clock);
        Long universeId = settingService.universeIdOf(userId);
        // 규칙 행을 잠가 같은 결과로 겹쳐 오는 두 신청이 둘 다 서지 않게 한다.
        ApprovalRule rule = universeId == null ? null
                : ruleRepository.lockByUniverseIdAndAction(universeId, ApprovalAction.MASKING_RELEASE).orElse(null);
        String cleanReason = refuseUnlessPlaceable(userId, rule, workflowId, itemIndex, reason, days, now);
        ApprovalRequest saved = requestRepository.save(ApprovalRequest.builder()
                .universeId(universeId)
                .action(ApprovalAction.MASKING_RELEASE)
                .source(rule.getSource())
                .requesterUserId(userId)
                .workflowId(workflowId)
                .itemIndex(itemIndex)
                .requestedDays(days)
                .state(ApprovalState.PENDING)
                .createdAt(now)
                .build());
        textStoreService.write(TextStoreEntityType.APPROVAL_REQUEST, String.valueOf(saved.getApprovalRequestId()),
                FIELD_REASON, cleanReason);
        audit.done(userId, ApprovalAuditTrail.REQUEST, ApprovalAuditTrail.requestTarget(saved.getApprovalRequestId()),
                "action=" + saved.getAction() + " source=" + saved.getSource() + " " + scope);
        if (saved.getSource() == ApprovalSource.EXTERNAL) {
            // 바깥으로 보내는 일은 이 transaction 이 커밋된 뒤에 한다 — 안에서 보내면 되돌아간 신청이 바깥에서는 살아 있다.
            events.publishEvent(new ExternalApprovalRequested(saved.getApprovalRequestId()));
        }
        return view(saved, now);
    }

    /**
     * {@link #request} 가 지금 거절할 신청이면 같은 거절로 던진다 — 아무것도 쓰지 않는다. 신청 전에 사람에게 물을 때, 답해도 쓰이지
     * 않을 물음을 내지 않으려고 쓴다. 거절의 Audit Log 줄은 부른 쪽이 남긴다.
     */
    @Transactional(readOnly = true)
    public void checkRequest(String userId, String workflowId, Integer itemIndex, String reason, Integer days) {
        Long universeId = settingService.universeIdOf(userId);
        ApprovalRule rule = universeId == null ? null
                : ruleRepository.findByUniverseIdAndAction(universeId, ApprovalAction.MASKING_RELEASE).orElse(null);
        refuseUnlessPlaceable(userId, rule, workflowId, itemIndex, reason, days, LocalDateTime.now(clock));
    }

    /** @return 다듬은 사유 */
    private String refuseUnlessPlaceable(String userId, ApprovalRule rule, String workflowId, Integer itemIndex,
                                         String reason, Integer days, LocalDateTime now) {
        placeRefusal(userId, rule, workflowId, itemIndex, now).ifPresent(r -> {
            throw new ApprovalRefusalException(r);
        });
        String cleanReason = reason == null ? "" : reason.strip();
        if (cleanReason.isEmpty()) {
            throw new ApprovalRefusalException(ApprovalRefusal.REASON_REQUIRED);
        }
        if (cleanReason.length() > REASON_MAX) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "신청 사유는 " + REASON_MAX + "자 이하여야 합니다.");
        }
        if (days == null || days < 1 || days > MAX_DAYS) {
            throw new ApprovalRefusalException(ApprovalRefusal.DAYS_OUT_OF_RANGE);
        }
        return cleanReason;
    }

    /** 이 사람이 이 결과로 지금 새 신청을 낼 수 있는가 — 낼 수 없으면 까닭. 사유·기간은 따지지 않는다. */
    private Optional<ApprovalRefusal> placeRefusal(String userId, ApprovalRule rule, String workflowId,
                                                   Integer itemIndex, LocalDateTime now) {
        if (!usable(rule)) {
            return Optional.of(ApprovalRefusal.NO_APPROVAL_RULE);
        }
        if (workflowId == null || workflowId.isBlank() || itemIndex == null) {
            return Optional.of(ApprovalRefusal.NO_SUCH_RESULT);
        }
        Optional<ApprovalRefusal> unreachable = targets.refusal(userId, workflowId, itemIndex);
        if (unreachable.isPresent()) {
            return unreachable;
        }
        if (!requestRepository.findLiveForResult(userId, workflowId, itemIndex, rule.getAction(),
                ApprovalState.PENDING, ApprovalState.APPROVED, now.minusDays(pendingDays), now).isEmpty()) {
            return Optional.of(ApprovalRefusal.ALREADY_REQUESTED);
        }
        return Optional.empty();
    }

    private boolean usable(ApprovalRule rule) {
        return rule != null && (rule.getSource() != ApprovalSource.EXTERNAL || gateway.available());
    }

    /** 이 사람의 Universe 가 Masking Release 신청을 받는가 — 결과마다의 까닭(가려진 행, 진행 중인 신청)은 따지지 않는다. */
    @Transactional(readOnly = true)
    public boolean takesRequests(String userId) {
        Long universeId = settingService.universeIdOf(userId);
        return universeId != null && usable(
                ruleRepository.findByUniverseIdAndAction(universeId, ApprovalAction.MASKING_RELEASE).orElse(null));
    }

    @Transactional(readOnly = true)
    public boolean hasRequested(String userId) {
        return requestRepository.existsByRequesterUserId(userId);
    }

    /** 그 결과에 대한 이 사람의 지금 모습 — 새 신청이 받아들여지는지와 가장 최근 신청. */
    @Transactional(readOnly = true)
    public ReleaseStatus forResult(String userId, String workflowId, int itemIndex) {
        LocalDateTime now = LocalDateTime.now(clock);
        Long universeId = settingService.universeIdOf(userId);
        ApprovalRule rule = universeId == null ? null
                : ruleRepository.findByUniverseIdAndAction(universeId, ApprovalAction.MASKING_RELEASE).orElse(null);
        Optional<ApprovalRefusal> refusal = placeRefusal(userId, rule, workflowId, itemIndex, now);
        ApprovalRequestView latest = requestRepository
                .findFirstByRequesterUserIdAndWorkflowIdAndItemIndexAndActionOrderByApprovalRequestIdDesc(
                        userId, workflowId, itemIndex, ApprovalAction.MASKING_RELEASE)
                .map(r -> view(r, now)).orElse(null);
        return new ReleaseStatus(refusal.isEmpty(), refusal.map(ApprovalRefusal::name).orElse(null), latest);
    }

    // ── 신청자 ──────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public ApprovalRequestPage mine(String userId, int page, int size) {
        Page<ApprovalRequest> rows = requestRepository.findByRequesterUserIdOrderByApprovalRequestIdDesc(userId,
                PageBounds.of(page, size));
        return new ApprovalRequestPage(views(rows.getContent()), rows.getTotalElements(), page, size);
    }

    /** 남의 신청과 없는 신청은 같은 거절이다. */
    @Transactional(readOnly = true)
    public ApprovalRequestView mineOne(String userId, Long id) {
        ApprovalRequest request = requestRepository.findById(id)
                .filter(r -> r.getRequesterUserId().equals(userId))
                .orElseThrow(() -> new ApprovalRefusalException(ApprovalRefusal.NO_SUCH_REQUEST));
        return view(request, LocalDateTime.now(clock));
    }

    /** {@link #cancel} 이 지금 거절할 취소면 같은 거절로 던지고, 아니면 그 신청 — 아무것도 쓰지 않는다. */
    @Transactional(readOnly = true)
    public ApprovalRequestView checkCancel(Long id, String userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        ApprovalRequest request = requestRepository.findById(id)
                .filter(r -> r.getRequesterUserId().equals(userId))
                .orElseThrow(() -> new ApprovalRefusalException(ApprovalRefusal.NO_SUCH_REQUEST));
        requirePending(request, now);
        return view(request, now);
    }

    @Transactional
    public ApprovalRequestView cancel(Long id, String userId) {
        LocalDateTime now = LocalDateTime.now(clock);
        Optional<ApprovalRequest> locked = requestRepository.lockById(id)
                .filter(r -> r.getRequesterUserId().equals(userId));
        try {
            ApprovalRequest request = locked.orElseThrow(() -> new ApprovalRefusalException(ApprovalRefusal.NO_SUCH_REQUEST));
            requirePending(request, now);
            request.setState(ApprovalState.CANCELED);
            request.setDecidedBy(userId);
            request.setDecidedAt(now);
            requestRepository.save(request);
            audit.done(userId, ApprovalAuditTrail.CANCEL, ApprovalAuditTrail.requestTarget(id), summaryOf(request));
            return view(request, now);
        } catch (ApprovalRefusalException e) {
            audit.refused(userId, ApprovalAuditTrail.CANCEL, ApprovalAuditTrail.requestTarget(id), e.getRefusal(), null);
            throw e;
        }
    }

    // ── 결정 ────────────────────────────────────────────────────────────────

    /**
     * 그 사람이 지금 결정할 수 있는 신청 — 결정을 기다리는 PENDING 과, Permit 의 끝이 지나지 않아 거둘 수 있는 APPROVED. 최신순이고 신청자
     * 본인의 것은 없다. 둘은 {@code state} 로 가른다.
     */
    @Transactional(readOnly = true)
    public ApprovalRequestPage decidable(String deciderUserId, int page, int size) {
        PageRequest paging = PageBounds.of(page, size);
        Set<ApprovalAction> actions = capability.decidableActions(deciderUserId);
        Long universeId = settingService.universeIdOf(deciderUserId);
        if (actions.isEmpty() || universeId == null) {
            return new ApprovalRequestPage(List.of(), 0, page, size);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Page<ApprovalRequest> rows = requestRepository.findDecidable(universeId, ApprovalState.PENDING,
                ApprovalState.APPROVED, ApprovalSource.BUILT_IN, actions, deciderUserId, now.minusDays(pendingDays), now,
                paging);
        return new ApprovalRequestPage(views(rows.getContent()), rows.getTotalElements(), page, size);
    }

    /** 결정을 기다리는 것만 센다 — 거둘 수 있는 APPROVED 는 "결정할 일" 이 아니다. */
    @Transactional(readOnly = true)
    public long decidableCount(String deciderUserId) {
        Set<ApprovalAction> actions = capability.decidableActions(deciderUserId);
        Long universeId = settingService.universeIdOf(deciderUserId);
        if (actions.isEmpty() || universeId == null) {
            return 0;
        }
        return requestRepository.countDecidablePending(universeId, ApprovalState.PENDING, ApprovalSource.BUILT_IN,
                actions, deciderUserId, LocalDateTime.now(clock).minusDays(pendingDays));
    }

    /**
     * @param days 결정이 정하는 일수 — 신청한 일수와 Approval Rule 의 상한 가운데 더 짧은 쪽이 Permit 의 길이다
     */
    @Transactional
    public ApprovalRequestView approve(Long id, String deciderUserId, Integer days, String note) {
        return decide(id, deciderUserId, ApprovalAuditTrail.APPROVE, days, note);
    }

    @Transactional
    public ApprovalRequestView reject(Long id, String deciderUserId, String note) {
        return decide(id, deciderUserId, ApprovalAuditTrail.REJECT, null, note);
    }

    /** 승인된 Permit 를 일찍 거둔다 — 다음 읽기부터 없다. */
    @Transactional
    public ApprovalRequestView revoke(Long id, String deciderUserId, String note) {
        return decide(id, deciderUserId, ApprovalAuditTrail.REVOKE, null, note);
    }

    private ApprovalRequestView decide(Long id, String deciderUserId, String verb, Integer days, String note) {
        LocalDateTime now = LocalDateTime.now(clock);
        String target = ApprovalAuditTrail.requestTarget(id);
        try {
            ApprovalRequest request = requestRepository.lockById(id)
                    .orElseThrow(() -> new ApprovalRefusalException(ApprovalRefusal.NO_SUCH_REQUEST));
            ApprovalRule rule = ruleOf(request);
            refuseUnlessDecider(request, rule, deciderUserId);
            String cleanNote = cleanNote(note);
            refuseUnlessDecidableNow(request, verb, days, now);
            switch (verb) {
                case ApprovalAuditTrail.APPROVE -> grant(request, rule, deciderUserId, days, now);
                case ApprovalAuditTrail.REJECT -> close(request, ApprovalState.REJECTED, deciderUserId, now);
                case ApprovalAuditTrail.REVOKE -> {
                    request.setPermitUntil(now);
                    close(request, ApprovalState.REVOKED, deciderUserId, now);
                }
                default -> throw new IllegalStateException(verb);
            }
            requestRepository.save(request);
            writeNote(id, cleanNote);
            audit.done(deciderUserId, verb, target, summaryOf(request));
            return view(request, now);
        } catch (ApprovalRefusalException e) {
            audit.refused(deciderUserId, verb, target, e.getRefusal(), days == null ? null : "days=" + days);
            throw e;
        }
    }

    /** {@link #approve} 가 지금 거절할 결정이면 같은 거절로 던지고, 아니면 그 신청 — 아무것도 쓰지 않는다. */
    @Transactional(readOnly = true)
    public ApprovalRequestView checkApprove(Long id, String deciderUserId, Integer days, String note) {
        return checkDecision(id, deciderUserId, ApprovalAuditTrail.APPROVE, days, note);
    }

    /** {@link #reject} 가 지금 거절할 결정이면 같은 거절로 던지고, 아니면 그 신청 — 아무것도 쓰지 않는다. */
    @Transactional(readOnly = true)
    public ApprovalRequestView checkReject(Long id, String deciderUserId, String note) {
        return checkDecision(id, deciderUserId, ApprovalAuditTrail.REJECT, null, note);
    }

    /** {@link #revoke} 가 지금 거절할 결정이면 같은 거절로 던지고, 아니면 그 신청 — 아무것도 쓰지 않는다. */
    @Transactional(readOnly = true)
    public ApprovalRequestView checkRevoke(Long id, String deciderUserId, String note) {
        return checkDecision(id, deciderUserId, ApprovalAuditTrail.REVOKE, null, note);
    }

    private ApprovalRequestView checkDecision(Long id, String deciderUserId, String verb, Integer days, String note) {
        LocalDateTime now = LocalDateTime.now(clock);
        ApprovalRequest request = requestRepository.findById(id)
                .orElseThrow(() -> new ApprovalRefusalException(ApprovalRefusal.NO_SUCH_REQUEST));
        refuseUnlessDecider(request, ruleOf(request), deciderUserId);
        cleanNote(note);
        refuseUnlessDecidableNow(request, verb, days, now);
        return view(request, now);
    }

    private ApprovalRule ruleOf(ApprovalRequest request) {
        return ruleRepository.findByUniverseIdAndAction(request.getUniverseId(), request.getAction()).orElse(null);
    }

    private void refuseUnlessDecider(ApprovalRequest request, ApprovalRule rule, String deciderUserId) {
        // 바깥 승인의 신청은 사람이 여기서 결정하지 못한다 — 그 결정은 바깥 시스템의 것이다(receiveExternal).
        if (request.getSource() != ApprovalSource.BUILT_IN) {
            throw new ApprovalRefusalException(ApprovalRefusal.NOT_DECIDER);
        }
        Optional<ApprovalRefusal> notAllowed = capability.refusalToDecide(deciderUserId, request, rule);
        if (notAllowed.isPresent()) {
            throw new ApprovalRefusalException(notAllowed.get());
        }
    }

    private void refuseUnlessDecidableNow(ApprovalRequest request, String verb, Integer days, LocalDateTime now) {
        switch (verb) {
            case ApprovalAuditTrail.APPROVE -> {
                requirePending(request, now);
                if (days != null && days < 1) {
                    throw new ApprovalRefusalException(ApprovalRefusal.DAYS_OUT_OF_RANGE);
                }
            }
            case ApprovalAuditTrail.REJECT -> requirePending(request, now);
            case ApprovalAuditTrail.REVOKE -> {
                if (!request.permitLive(now)) {
                    throw new ApprovalRefusalException(ApprovalRefusal.NOT_APPROVED);
                }
            }
            default -> throw new IllegalStateException(verb);
        }
    }

    // 결정이 정한 일수는 1 이상이어야 한다 — 0 이하를 "정하지 않음" 으로 읽으면 아무도 정하지 않은 길이로 Permit 가 선다.
    private void grant(ApprovalRequest request, ApprovalRule rule, String decidedBy, Integer days, LocalDateTime now) {
        if (days != null && days < 1) {
            throw new ApprovalRefusalException(ApprovalRefusal.DAYS_OUT_OF_RANGE);
        }
        int granted = clampDays(request.getRequestedDays(), days, rule.getMaxDays());
        request.setState(ApprovalState.APPROVED);
        request.setDecidedBy(decidedBy);
        request.setDecidedAt(now);
        request.setPermitUntil(now.plusDays(granted));
    }

    private static void close(ApprovalRequest request, ApprovalState state, String decidedBy, LocalDateTime now) {
        request.setState(state);
        request.setDecidedBy(decidedBy);
        request.setDecidedAt(now);
    }

    private void requirePending(ApprovalRequest request, LocalDateTime now) {
        if (request.getState() != ApprovalState.PENDING || request.pendingExpired(now, pendingDays)) {
            throw new ApprovalRefusalException(ApprovalRefusal.NOT_PENDING);
        }
    }

    // ── 바깥 결정 ───────────────────────────────────────────────────────────

    /**
     * 바깥 승인 시스템의 결정을 받아들인다. 서명·시각은 이 앞(받는 문)이 가린다 — 여기서는 그 뒤의 줄들만: 설정된 바깥 주소가 있는가,
     * 그 신청이 바깥 것이고 아직 PENDING 인가, 결정한 사람이 신청자가 아닌가, 승인 또는 거절인가. 그 밖은 아무것도 바꾸지 않는다.
     */
    @Transactional
    public ApprovalRequestView receiveExternal(Long id, ExternalDecision decision) {
        LocalDateTime now = LocalDateTime.now(clock);
        String decidedBy = decision == null || decision.decidedBy() == null ? null : decision.decidedBy().strip();
        String target = ApprovalAuditTrail.requestTarget(id);
        try {
            if (!gateway.available()) {
                throw new ApprovalRefusalException(ApprovalRefusal.EXTERNAL_UNAVAILABLE);
            }
            ApprovalRequest request = requestRepository.lockById(id)
                    .filter(r -> r.getSource() == ApprovalSource.EXTERNAL)
                    .orElseThrow(() -> new ApprovalRefusalException(ApprovalRefusal.NO_SUCH_REQUEST));
            requirePending(request, now);
            if (decidedBy != null && decidedBy.equalsIgnoreCase(request.getRequesterUserId())) {
                throw new ApprovalRefusalException(ApprovalRefusal.SELF_DECISION);
            }
            // 결정한 사람 이름이 없는 결정은 누가 한 것인지 남길 수 없어 받지 않는다.
            if (decision == null || decidedBy == null || decidedBy.isEmpty()
                    || decision.outcome() == null || decision.outcome() == ExternalDecision.Outcome.NONE) {
                throw new ApprovalRefusalException(ApprovalRefusal.INVALID_DECISION);
            }
            // 너무 긴 메모를 입력 오류로 던지면 거절 줄 없이 끝난다 — 받지 않는 결정으로 거절해 결정한 사람의 이름으로 줄을 남긴다.
            if (decision.note() != null && decision.note().strip().length() > NOTE_MAX) {
                throw new ApprovalRefusalException(ApprovalRefusal.INVALID_DECISION);
            }
            String stored = decidedBy.length() > DECIDED_BY_MAX ? decidedBy.substring(0, DECIDED_BY_MAX) : decidedBy;
            if (decision.outcome() == ExternalDecision.Outcome.APPROVED) {
                ApprovalRule rule = ruleRepository.findByUniverseIdAndAction(request.getUniverseId(), request.getAction())
                        .orElseThrow(() -> new ApprovalRefusalException(ApprovalRefusal.NO_APPROVAL_RULE));
                grant(request, rule, stored, decision.days(), now);
            } else {
                close(request, ApprovalState.REJECTED, stored, now);
            }
            requestRepository.save(request);
            writeNote(id, cleanNote(decision.note()));
            audit.done(decidedBy, ApprovalAuditTrail.RECEIVE, target, summaryOf(request));
            return view(request, now);
        } catch (ApprovalRefusalException e) {
            audit.refused(decidedBy, ApprovalAuditTrail.RECEIVE, target, e.getRefusal(), "source=EXTERNAL");
            throw e;
        }
    }

    private static final int DECIDED_BY_MAX = 200;

    /** 바깥 시스템에 아직 결정을 묻지 못한 신청 — 기다림이 한도 안인 바깥 PENDING 전부. */
    @Transactional(readOnly = true)
    public List<ApprovalRequest> externalPending() {
        return requestRepository.findPendingBySource(ApprovalState.PENDING, ApprovalSource.EXTERNAL,
                LocalDateTime.now(clock).minusDays(pendingDays));
    }

    /** 바깥으로 보낼 신청과 그 곁 자료 — 보낼 수 있는 신청이면. */
    record ForwardSource(ApprovalRequest request, String reason, String requesterNm) {
    }

    /**
     * 아직 바깥에 보내지 않은 신청 — 바깥 것이고 PENDING 이고 기다림이 한도 안이며 참조가 아직 없다. 신청을 저장한 transaction 의
     * 커밋 뒤에 불리므로 새 transaction 에서 읽는다.
     */
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    public Optional<ForwardSource> forwardSource(Long id) {
        LocalDateTime now = LocalDateTime.now(clock);
        return requestRepository.findById(id)
                .filter(r -> r.getSource() == ApprovalSource.EXTERNAL && r.getState() == ApprovalState.PENDING
                        && r.getExternalRef() == null && !r.pendingExpired(now, pendingDays))
                .map(r -> {
                    String requesterNm = userRepository.findLive(r.getRequesterUserId()).map(User::getUserNm)
                            .orElse(r.getRequesterUserId());
                    String reason = textStoreService.read(TextStoreEntityType.APPROVAL_REQUEST,
                            String.valueOf(id), FIELD_REASON);
                    return new ForwardSource(r, reason == null ? "" : reason, requesterNm);
                });
    }

    /**
     * 바깥 시스템이 붙인 참조를 적는다. 바깥 신청이 아니거나, 이미 참조가 있거나, 더는 PENDING 이 아니면 아무것도 하지 않는다.
     * 새 transaction 이다 — 신청을 저장한 transaction 이 끝난 자리(커밋 뒤)에서 불려도 적힌다.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void markForwarded(Long id, String externalRef) {
        requestRepository.lockById(id)
                .filter(r -> r.getSource() == ApprovalSource.EXTERNAL && r.getState() == ApprovalState.PENDING
                        && r.getExternalRef() == null)
                .ifPresent(r -> {
                    r.setExternalRef(externalRef.length() > DECIDED_BY_MAX ? externalRef.substring(0, DECIDED_BY_MAX)
                            : externalRef);
                    requestRepository.save(r);
                });
    }

    // ── 정리 ────────────────────────────────────────────────────────────────

    /** 지워지는 사람의 신청과 그 글을 지운다 — 그 사람이 받은 Permit 도 함께 사라진다. */
    @Override
    @Transactional
    public void purgeForUserDeletion(String userId) {
        List<ApprovalRequest> rows = requestRepository.findByRequesterUserId(userId);
        if (rows.isEmpty()) {
            return;
        }
        textStoreService.deleteByEntityIds(TextStoreEntityType.APPROVAL_REQUEST,
                rows.stream().map(r -> String.valueOf(r.getApprovalRequestId())).toList());
        requestRepository.deleteByRequesterUserId(userId);
    }

    // ── 읽기 ────────────────────────────────────────────────────────────────

    private ApprovalRequestView view(ApprovalRequest r, LocalDateTime now) {
        String id = String.valueOf(r.getApprovalRequestId());
        String requesterNm = userRepository.findLive(r.getRequesterUserId()).map(User::getUserNm)
                .orElse(r.getRequesterUserId());
        return toView(r, requesterNm, textStoreService.read(TextStoreEntityType.APPROVAL_REQUEST, id, FIELD_REASON),
                textStoreService.read(TextStoreEntityType.APPROVAL_REQUEST, id, FIELD_NOTE), now);
    }

    private List<ApprovalRequestView> views(List<ApprovalRequest> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        LocalDateTime now = LocalDateTime.now(clock);
        List<String> ids = rows.stream().map(r -> String.valueOf(r.getApprovalRequestId())).toList();
        Map<String, String> reasons = textStoreService.readBatch(TextStoreEntityType.APPROVAL_REQUEST, ids, FIELD_REASON);
        Map<String, String> notes = textStoreService.readBatch(TextStoreEntityType.APPROVAL_REQUEST, ids, FIELD_NOTE);
        Map<String, String> names = userRepository
                .findAllLiveById(rows.stream().map(ApprovalRequest::getRequesterUserId).distinct().toList()).stream()
                .collect(Collectors.toMap(User::getUserId, User::getUserNm));
        return rows.stream().map(r -> {
            String id = String.valueOf(r.getApprovalRequestId());
            return toView(r, names.getOrDefault(r.getRequesterUserId(), r.getRequesterUserId()), reasons.get(id),
                    notes.get(id), now);
        }).toList();
    }

    private ApprovalRequestView toView(ApprovalRequest r, String requesterNm, String reason, String note,
                                       LocalDateTime now) {
        return new ApprovalRequestView(r.getApprovalRequestId(), r.getAction().name(), r.getState().name(),
                r.displayState(now, pendingDays).name(), r.getSource().name(), r.getWorkflowId(), r.getItemIndex(),
                r.getRequestedDays(), reason, note, r.getRequesterUserId(), requesterNm, r.getCreatedAt(),
                r.getDecidedAt(), r.getDecidedBy(), r.getPermitUntil(), r.getExternalRef());
    }

    private static String summaryOf(ApprovalRequest r) {
        return "action=" + r.getAction() + " source=" + r.getSource() + " requester=" + r.getRequesterUserId()
                + " workflow=" + r.getWorkflowId() + " item=" + r.getItemIndex() + " state=" + r.getState()
                + (r.getPermitUntil() == null ? "" : " until=" + r.getPermitUntil());
    }

    private static String cleanNote(String note) {
        if (note == null || note.isBlank()) {
            return null;
        }
        String clean = note.strip();
        if (clean.length() > NOTE_MAX) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "결정 메모는 " + NOTE_MAX + "자 이하여야 합니다.");
        }
        return clean;
    }

    private void writeNote(Long id, String note) {
        if (note != null) {
            textStoreService.write(TextStoreEntityType.APPROVAL_REQUEST, String.valueOf(id), FIELD_NOTE, note);
        }
    }
}
