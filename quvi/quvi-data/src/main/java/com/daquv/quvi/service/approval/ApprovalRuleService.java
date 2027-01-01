package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.AuthContext;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.ApprovalRulesView;
import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRule;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.CustomRole;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.exception.ApprovalRefusalException;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.repository.ApprovalRuleRepository;
import com.daquv.quvi.repository.CustomRoleRepository;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Universe 가 승인이 필요한 동작 하나마다 정하는 방법. 그 Universe 안의 운영이라 범위 게이트를 받는다. 규칙을 지워도 이미 낸 신청과 받은
 * Permit 는 그대로다 — 새 신청이 거절되고, 남은 PENDING 은 결정할 사람이 없어 만료로 끝난다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApprovalRuleService {

    /** Permit 의 최장 일수로 정할 수 있는 상한 — 신청 기간의 상한과 같다. */
    public static final int MAX_DAYS_CEILING = 90;

    private final ApprovalRuleRepository ruleRepository;
    private final CustomRoleRepository roleRepository;
    private final ExternalApprovalGateway gateway;
    private final UniverseScopeGuard scopeGuard;

    @Transactional(readOnly = true)
    public ApprovalRulesView rulesOf(Long universeId) {
        AuthContext.requireAnyRole(QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR);
        scopeGuard.requireUniverse(universeId);
        List<ApprovalRule> rules = ruleRepository.findByUniverseIdOrderByActionAsc(universeId);
        Map<Long, String> roleNames = roleRepository.findAllById(rules.stream()
                        .map(ApprovalRule::getCustomRoleId).filter(Objects::nonNull).toList())
                .stream().collect(Collectors.toMap(CustomRole::getCustomRoleId, CustomRole::getRoleNm));
        return new ApprovalRulesView(gateway.available(),
                Arrays.stream(ApprovalAction.values()).map(Enum::name).toList(),
                rules.stream().map(r -> new ApprovalRulesView.Rule(r.getAction().name(), r.getSource().name(),
                        r.getApproverKind().name(), r.getCustomRoleId(), roleNames.get(r.getCustomRoleId()),
                        r.getMaxDays())).toList());
    }

    /**
     * 그 동작의 규칙을 정한다 — 있으면 고치고 없으면 만든다. 승인 방식 EXTERNAL 은 이 배포가 바깥 주소를 설정했을 때만, 승인할 사람이
     * CUSTOM_ROLE 이면 실재하는 Custom Role 이 있어야 한다. BUILT_IN 이 아닌 규칙은 승인할 사람을 쓰지 않아 UNIVERSE_ADMIN 으로 적고
     * Custom Role 은 비운다.
     */
    @Transactional
    public ApprovalRulesView upsert(Long universeId, String action, String source, String approverKind,
                                    Long customRoleId, Integer maxDays) {
        AuthContext.requireUniverseAdminAccess();
        scopeGuard.requireUniverse(universeId);
        ApprovalAction parsedAction = parse(ApprovalAction.class, action, "동작");
        ApprovalSource parsedSource = parse(ApprovalSource.class, source, "승인 방식");
        if (parsedSource == ApprovalSource.EXTERNAL && !gateway.available()) {
            throw new ApprovalRefusalException(ApprovalRefusal.EXTERNAL_UNAVAILABLE);
        }
        if (maxDays == null || maxDays < 1 || maxDays > MAX_DAYS_CEILING) {
            throw new ApprovalRefusalException(ApprovalRefusal.DAYS_OUT_OF_RANGE);
        }
        ApproverKind kind = ApproverKind.UNIVERSE_ADMIN;
        Long roleId = null;
        if (parsedSource == ApprovalSource.BUILT_IN) {
            kind = parse(ApproverKind.class, approverKind, "승인할 사람");
            if (kind == ApproverKind.CUSTOM_ROLE) {
                roleId = customRoleId;
                if (roleId == null || !roleRepository.existsById(roleId)) {
                    throw new BusinessException(ExceptionMessage.INVALID_INPUT, "승인할 Custom Role 을 골라야 합니다.");
                }
            }
        }
        ApprovalRule rule = ruleRepository.findByUniverseIdAndAction(universeId, parsedAction)
                .orElseGet(() -> ApprovalRule.builder().universeId(universeId).action(parsedAction).build());
        rule.setSource(parsedSource);
        rule.setApproverKind(kind);
        rule.setCustomRoleId(roleId);
        rule.setMaxDays(maxDays);
        rule.setUpdatedBy(AuthContext.getCurrentUserId());
        rule.setUpdatedAt(LocalDateTime.now());
        ruleRepository.save(rule);
        log.info("Approval Rule 저장: universeId={}, action={}, source={}, approver={}, maxDays={}", universeId,
                parsedAction, parsedSource, kind, maxDays);
        return rulesOf(universeId);
    }

    @Transactional
    public ApprovalRulesView delete(Long universeId, String action) {
        AuthContext.requireUniverseAdminAccess();
        scopeGuard.requireUniverse(universeId);
        ApprovalAction parsedAction = parse(ApprovalAction.class, action, "동작");
        ruleRepository.findByUniverseIdAndAction(universeId, parsedAction).ifPresent(ruleRepository::delete);
        return rulesOf(universeId);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String what) {
        try {
            return Enum.valueOf(type, value == null ? "" : value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, what + " 값이 올바르지 않습니다: " + value);
        }
    }
}
