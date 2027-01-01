package com.daquv.quvi.service.approval;

import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRequest;
import com.daquv.quvi.entity.ApprovalRule;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.exception.ApprovalRefusal;
import com.daquv.quvi.repository.ApprovalRuleRepository;
import com.daquv.quvi.repository.CustomRoleMemberRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.user.UserRoleService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 누가 결정할 수 있는가 — 결정마다 저장소의 지금 자리에서 읽는다(요청이 든 세션의 역할을 믿지 않는다). 그래서 거둔 Custom Role 과
 * Universe Admin 은 다음 결정부터 서지 못한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ApprovalCapabilityService {

    private final ApprovalRuleRepository ruleRepository;
    private final CustomRoleMemberRepository memberRepository;
    private final UserRepository userRepository;
    private final UserRoleService userRoleService;
    private final SettingService settingService;

    /**
     * 그 사람이 이 신청을 결정할 수 있는가. 위에서부터 처음 맞는 줄이 이긴다: 신청자 본인, 다른 Universe, Custom Role 의 구성원,
     * Universe Admin, 그 밖.
     *
     * @param rule 그 Universe·동작의 지금 Approval Rule, 없으면 null — 아무도 결정하라고 맡기지 않은 것이라 거절된다
     */
    public Optional<ApprovalRefusal> refusalToDecide(String personId, ApprovalRequest request, ApprovalRule rule) {
        if (personId != null && personId.equalsIgnoreCase(request.getRequesterUserId())) {
            return Optional.of(ApprovalRefusal.SELF_DECISION);
        }
        if (!Objects.equals(settingService.universeIdOf(personId), request.getUniverseId())) {
            return Optional.of(ApprovalRefusal.NOT_DECIDER);
        }
        if (rule == null || !standsAsDecider(personId, rule)) {
            return Optional.of(ApprovalRefusal.NOT_DECIDER);
        }
        return Optional.empty();
    }

    /** 이 사람이 그 Approval Rule 이 가리킨 승인할 사람인가 — Universe 와 신청자는 따지지 않는다. */
    public boolean standsAsDecider(String personId, ApprovalRule rule) {
        if (rule.getSource() != ApprovalSource.BUILT_IN) {
            return false;
        }
        Optional<User> person = userRepository.findLive(personId).filter(User::isUsableNow);
        if (person.isEmpty()) {
            return false;
        }
        if (rule.getApproverKind() == ApproverKind.CUSTOM_ROLE) {
            return rule.getCustomRoleId() != null
                    && memberRepository.existsByCustomRoleIdAndUserId(rule.getCustomRoleId(), personId);
        }
        return userRoleService.rolesOf(person.get()).contains(QuviRole.UNIVERSE_ADMIN);
    }

    /** 그 사람의 Universe 에서 그 사람이 결정할 수 있는 동작들. */
    public Set<ApprovalAction> decidableActions(String personId) {
        Long universeId = settingService.universeIdOf(personId);
        Set<ApprovalAction> actions = EnumSet.noneOf(ApprovalAction.class);
        if (universeId == null) {
            return actions;
        }
        List<ApprovalRule> rules = ruleRepository.findByUniverseIdOrderByActionAsc(universeId);
        for (ApprovalRule rule : rules) {
            if (standsAsDecider(personId, rule)) {
                actions.add(rule.getAction());
            }
        }
        return actions;
    }

    /** 결정할 신청이 올 수 있는 사람인가 — 화면이 "결정할 신청" 자리를 보일지 가른다. */
    public boolean canDecide(String personId) {
        return !decidableActions(personId).isEmpty();
    }
}
