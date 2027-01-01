package com.daquv.quvi.service.approval;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.ApprovalAction;
import com.daquv.quvi.entity.ApprovalRule;
import com.daquv.quvi.entity.ApprovalSource;
import com.daquv.quvi.entity.ApproverKind;
import com.daquv.quvi.entity.CustomRole;
import com.daquv.quvi.entity.CustomRoleMember;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.entity.AuditLog;
import com.daquv.quvi.repository.ApprovalRequestRepository;
import com.daquv.quvi.repository.ApprovalRuleRepository;
import com.daquv.quvi.repository.AuditLogRepository;
import com.daquv.quvi.repository.CustomRoleMemberRepository;
import com.daquv.quvi.repository.CustomRoleRepository;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 승인 틀의 통합 테스트가 쓰는 바닥 — 실제 H2 위에 Universe·사람·Custom Role·Approval Rule 을 세우고, 움직이는 시계를 넣은 서비스를 짓는다.
 * 같은 Spring 컨텍스트를 쓴다(새 컨텍스트 변종을 만들지 않는다).
 */
abstract class ApprovalIntegrationTest extends BaseIntegrationTest {

    static final String WORKFLOW = "wf-approval-1";
    static final int ITEM = 0;

    @Autowired UniverseRepository universes;
    @Autowired UserRepository users;
    @Autowired UserRoleRepository userRoles;
    @Autowired CustomRoleRepository customRoles;
    @Autowired CustomRoleMemberRepository customRoleMembers;
    @Autowired ApprovalRuleRepository rules;
    @Autowired ApprovalRequestRepository requests;
    @Autowired AuditLogRepository auditLogs;
    @Autowired SettingService settingService;
    @Autowired TextStoreService textStoreService;
    @Autowired ApprovalCapabilityService capability;
    @Autowired ApprovalAuditTrail audit;

    final MutableClock clock = new MutableClock(Instant.parse("2026-03-02T09:00:00Z"));

    /** 모든 결과를 가리킬 수 있는 것으로 둔 가리킬 곳 — 가리킬 곳 자체의 판정은 따로 시험한다. */
    static final ReleaseTargets ANY_RESULT = (userId, workflowId, itemIndex) -> Optional.empty();

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    /** 서비스가 낸 사건 — 커밋 뒤 일(바깥으로 보내기)을 시험이 손으로 이어 가려고 모은다. */
    final List<Object> published = new CopyOnWriteArrayList<>();

    ApprovalRequestService requestService(ReleaseTargets targets, ExternalApprovalGateway gateway) {
        return new ApprovalRequestService(requests, rules, users, settingService, textStoreService, targets, gateway,
                capability, audit, published::add, clock, 14);
    }

    /** 커밋 뒤에 바깥으로 보내는 일을 맡은 쪽 — 이 시험의 서비스와 시계를 쓴다. */
    ExternalApprovalForwarder forwarder(ApprovalRequestService service, ExternalApprovalGateway gateway) {
        return new ExternalApprovalForwarder(service, gateway, audit, clock, Duration.ofMinutes(1));
    }

    ApprovalRequestService requestService() {
        return requestService(ANY_RESULT, new DisabledExternalApprovalGateway());
    }

    PermitService permitService() {
        return new PermitService(requests, audit, clock);
    }

    Long universe() {
        return universes.save(Universe.builder().name("ap-" + UUID.randomUUID()).build()).getUniverseId();
    }

    /** Universe 에 선 저장된 사람 — 역할은 저장소의 행으로 선다(판정이 읽는 자리). */
    String person(Long universeId, QuviRole... roleList) {
        String userId = "ap_" + UUID.randomUUID().toString().substring(0, 8);
        User user = users.save(User.builder().userId(userId).userPwd("").userNm("name " + userId).build());
        user.assignUniverse(universeId);
        users.saveAndFlush(user);
        for (QuviRole role : roleList) {
            userRoles.save(UserRole.builder().userId(userId).role(role).source(UserRoleSource.DIRECT)
                    .grantedBy("test").build());
        }
        userRoles.flush();
        return userId;
    }

    void withdraw(String userId, QuviRole role) {
        userRoles.findByUserId(userId).stream().filter(r -> r.getRole() == role).forEach(userRoles::delete);
        userRoles.flush();
    }

    CustomRole customRole(String name, String... holders) {
        CustomRole role = customRoles.save(CustomRole.builder().roleNm(name + "-" + UUID.randomUUID())
                .createdBy("test").createdAt(LocalDateTime.now()).build());
        for (String holder : holders) {
            customRoleMembers.save(CustomRoleMember.builder().customRoleId(role.getCustomRoleId()).userId(holder)
                    .grantedBy("test").build());
        }
        return role;
    }

    ApprovalRule rule(Long universeId, ApprovalSource source, ApproverKind kind, Long customRoleId, int maxDays) {
        return rules.save(ApprovalRule.builder().universeId(universeId).action(ApprovalAction.MASKING_RELEASE)
                .source(source).approverKind(kind).customRoleId(customRoleId).maxDays(maxDays)
                .updatedBy("test").updatedAt(LocalDateTime.now()).build());
    }

    /** 요청 thread 의 신원을 그 사람으로 세운다 — 서비스는 저장된 역할을 읽으므로 여기 싣는 역할은 쓰기 문턱용이다. */
    void actAs(String userId, QuviRole... roleList) {
        User user = users.findLive(userId).orElseThrow();
        Set<QuviRole> held = roleList.length == 0 ? Set.of() : EnumSet.copyOf(List.of(roleList));
        QuviUserDetails details = new QuviUserDetails(user, held);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }

    List<AuditLog> auditLinesOf(String actor) {
        return auditLogs.findByActorOrderByLoggedAtDescAuditLogIdDesc(actor, PageRequest.of(0, 50)).getContent();
    }

    /** 시험이 손으로 옮기는 시계 — UTC 로 둬 서버 시간대와 무관하다. */
    static final class MutableClock extends Clock {

        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
