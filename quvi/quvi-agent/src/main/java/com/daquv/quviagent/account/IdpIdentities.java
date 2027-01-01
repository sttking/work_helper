package com.daquv.quviagent.account;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.relay.AuditEntry;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * IdP 가 확인한 신원을 계정에 잇는다. 계정 키는 quring 의 {@code user_id} 이고 IdP 신원은 그 계정에 묶인 {@code (iss, sub)} 다.
 *
 * <p>불변식: 묶음이 있으면 그것만 본다 — email 은 키가 아니다. 묶음이 없는 첫 로그인에서만 확인된 email 로 계정을 한 번 찾아 묶고,
 * 없으면 비밀번호 없는 계정을 만든다. 같은 IdP 의 다른 {@code sub} 가 이미 묶인 계정은 email 로 다시 묶지 않는다 — IdP 쪽에서
 * email 을 바꾼 다른 사람이 그 계정을 가져가지 못하게.
 */
@Service
public class IdpIdentities {

    private final QuringUserRepository users;
    private final QuringUserIdpIdentityRepository identities;
    private final QuringUserRoleRepository roles;
    private final QuringRoleIdpMappingRepository mappings;
    private final QuringCustomRoleIdpMappingRepository customRoleMappings;
    private final QuringCustomRoleMemberRepository customRoleMembers;
    private final QuringCustomRoleIdpHoldRepository idpHolds;
    private final AccountAudit audit;
    private final TransactionTemplate tx;
    // Group 기능이 계정을 읽으므로 생성 때 잡지 않고 부를 때 찾는다.
    private final ObjectProvider<IdpSignIns> signIns;

    IdpIdentities(QuringUserRepository users, QuringUserIdpIdentityRepository identities,
                  QuringUserRoleRepository roles, QuringRoleIdpMappingRepository mappings,
                  QuringCustomRoleIdpMappingRepository customRoleMappings,
                  QuringCustomRoleMemberRepository customRoleMembers, QuringCustomRoleIdpHoldRepository idpHolds,
                  AccountAudit audit, PlatformTransactionManager txm, ObjectProvider<IdpSignIns> signIns) {
        this.users = users;
        this.identities = identities;
        this.roles = roles;
        this.mappings = mappings;
        this.customRoleMappings = customRoleMappings;
        this.customRoleMembers = customRoleMembers;
        this.idpHolds = idpHolds;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.signIns = signIns;
    }

    /**
     * @param email 확인된 email 일 때만 넘긴다 — 확인되지 않은 email 로 계정을 찾지 않는다
     * @return 이 신원의 계정 id
     */
    public String accountFor(String issuer, String subject, String email, String name) {
        try {
            return tx.execute(s -> bind(issuer, subject, email, name));
        } catch (DataIntegrityViolationException e) {
            // 같은 신원의 첫 로그인 둘이 다퉜다 — 이긴 쪽의 묶음을 읽는다.
            return identities.findById(new QuringUserIdpIdentity.Key(issuer, subject))
                    .map(QuringUserIdpIdentity::getUserId)
                    .orElseThrow(() -> new AuthRejected(AuthRejected.IDP_FAILED, 409, "the identity could not be bound"));
        }
    }

    /** 이 신원이 이미 묶인 계정. */
    Optional<String> boundAccount(String issuer, String subject) {
        return identities.findById(new QuringUserIdpIdentity.Key(issuer, subject)).map(QuringUserIdpIdentity::getUserId);
    }

    /** IdP 신원이 묶인 계정 가운데 id(묶일 때의 email)의 도메인이 이 목록 밖인 것들. */
    public List<String> boundOutside(AllowedDomains domains) {
        return identities.findBoundUserIds().stream().filter(id -> !domains.allowsEmail(id)).toList();
    }

    /** IdP 신원이 묶인 계정 가운데 id(묶일 때의 email)가 이 목록에 있는 것들. */
    public List<String> boundTo(AllowedEmails emails) {
        return emails.emails().isEmpty() ? List.of()
                : identities.findBoundUserIds().stream().filter(emails::contains).toList();
    }

    private String bind(String issuer, String subject, String email, String name) {
        Optional<QuringUserIdpIdentity> bound = identities.findById(new QuringUserIdpIdentity.Key(issuer, subject));
        if (bound.isPresent()) {
            return bound.get().getUserId();
        }
        if (email == null || email.isBlank()) {
            throw refused(null, "NO_VERIFIED_EMAIL", new AuthRejected(AuthRejected.IDP_FAILED, 403,
                    "the identity provider did not give a verified email for the first sign-in"));
        }
        String userId;
        Optional<QuringUser> existing = users.findLiveIgnoreCase(email.strip());
        if (existing.isPresent()) {
            userId = existing.get().getUserId();
            if (identities.existsByIssuerAndUserId(issuer, userId)) {
                throw refused(userId, "ALREADY_BOUND", new AuthRejected(AuthRejected.IDP_FAILED, 403,
                        "the account is already bound to another identity of this provider"));
            }
        } else {
            userId = email.strip();
            if (users.countIgnoreCase(userId) > 0) {
                // 묘비 — 지운 id 는 다시 태어나지 않는다.
                throw refused(userId, AuthRejected.ACCOUNT_UNAVAILABLE, AuthRejected.unavailable());
            }
            String display = name == null || name.isBlank() ? userId : name.strip();
            users.save(QuringUser.builder().userId(userId).userPwd("")
                    .userNm(display.length() > 100 ? display.substring(0, 100) : display).build());
        }
        identities.saveAndFlush(new QuringUserIdpIdentity(issuer, subject, userId, now()));
        audit.record(userId, AuditEntry.Action.IDP_BOUND, "idp", "OK");
        return userId;
    }

    /**
     * IdP 로그인 하나가 계정에 주는 것을 이번 ID token 으로 다시 맞춘다 — 역할·Custom Role 보유({@link #syncRoles}), 그리고 클레임이
     * 말하는 IdP group 구성원과 지닌 Request Attribute.
     */
    public void signedIn(String userId, JsonNode claims) {
        syncRoles(userId, claims);
        signIns.orderedStream().forEach(s -> s.signedIn(userId, claims));
    }

    /**
     * 이번 로그인의 IdP 속성으로 IdP 출처 역할과 Custom Role 보유를 통째로 바꾼다 — 매핑이 없으면 IdP 는 주지 않고, 속성이 사라진
     * 것은 빠진다. 배포 전체 역할은 매핑으로 받지 못한다. Access Admin 이 준 보유는 건드리지 않는다.
     */
    public void syncRoles(String userId, JsonNode claims) {
        tx.executeWithoutResult(s -> {
            Set<Role> wanted = EnumSet.noneOf(Role.class);
            for (QuringRoleIdpMapping m : mappings.findAll()) {
                if (!m.getRole().deploymentWide() && matches(claims, m.getAttrName(), m.getAttrValue())) {
                    wanted.add(m.getRole());
                }
            }
            roles.deleteBySource(userId, RoleSource.IDP);
            LocalDateTime now = now();
            for (Role role : wanted) {
                roles.save(QuringUserRole.builder().userId(userId).role(role).source(RoleSource.IDP)
                        .grantedBy("IdP").grantedAt(now).build());
            }
            Set<Long> wantedCustom = new TreeSet<>();
            for (QuringCustomRoleIdpMapping m : customRoleMappings.findAll()) {
                if (matches(claims, m.getAttrName(), m.getAttrValue())) {
                    wantedCustom.add(m.getCustomRoleId());
                }
            }
            Set<Long> byIdp = new HashSet<>();
            for (QuringCustomRoleIdpHold hold : idpHolds.findByUserId(userId)) {
                byIdp.add(hold.getCustomRoleMemberId());
                idpHolds.delete(hold);
            }
            for (QuringCustomRoleMember held : customRoleMembers.findByUserId(userId)) {
                if (byIdp.contains(held.getCustomRoleMemberId())) {
                    customRoleMembers.delete(held);
                } else {
                    wantedCustom.remove(held.getCustomRoleId());
                }
            }
            // 뺀 줄을 먼저 내보낸다 — 이번에도 받는 역할의 새 줄을 넣는 INSERT 가 앞서면 quvi 의 (역할, 사람) UNIQUE 에 걸린다.
            customRoleMembers.flush();
            for (Long customRoleId : wantedCustom) {
                QuringCustomRoleMember given = customRoleMembers.save(QuringCustomRoleMember.builder()
                        .customRoleId(customRoleId).userId(userId).grantedBy("IdP").grantedAt(now).build());
                idpHolds.save(new QuringCustomRoleIdpHold(given));
            }
        });
        // 로그인은 사람이 했어도 역할을 준 것은 IdP 다 — 그 사람은 대상이다.
        audit.record("IdP", AuditEntry.Action.IDP_ROLES_SYNCED, "user:" + userId, "OK");
    }

    // 행위자는 그 신원이 가리킨 계정이다 — 아직 계정을 고르지 못했으면 비어 있다(IdP 단계 실패와 같다).
    private AuthRejected refused(String userId, String code, AuthRejected e) {
        audit.record(userId, AuditEntry.Action.LOGIN_REFUSED, "idp", code);
        return e;
    }

    // 미리보기가 로그인과 같은 판정을 쓴다 — 미리보기에서 맞은 줄이 로그인에서도 맞는다.
    static boolean matches(JsonNode claims, String name, String want) {
        JsonNode value = claimOf(claims, name);
        if (value == null) {
            return false;
        }
        if (value.isArray()) {
            for (JsonNode v : value) {
                if (v.isValueNode() && want.equals(v.asText())) {
                    return true;
                }
            }
            return false;
        }
        return value.isValueNode() && want.equals(value.asText());
    }

    // 이름의 대소문자와 구분자 차이는 같은 이름이다 — quvi-data 의 화면이 적은 매핑 줄(deptCd)이 클레임 dept_cd 를 받던 규칙이다.
    // 다르게 적힌 두 클레임이 한 이름으로 접히면 어느 것도 고르지 않는다: 잘못 고르면 역할을 잘못 준다.
    private static JsonNode claimOf(JsonNode claims, String name) {
        if (claims.has(name)) {
            return claims.get(name);
        }
        String wanted = folded(name);
        JsonNode found = null;
        for (Map.Entry<String, JsonNode> claim : claims.properties()) {
            if (!wanted.isEmpty() && wanted.equals(folded(claim.getKey()))) {
                if (found != null) {
                    return null;
                }
                found = claim.getValue();
            }
        }
        return found;
    }

    private static String folded(String name) {
        StringBuilder out = new StringBuilder(name.length());
        name.chars().filter(Character::isLetterOrDigit).map(Character::toLowerCase).forEach(c -> out.append((char) c));
        return out.toString();
    }

    private static LocalDateTime now() {
        return LocalDateTime.now(ZoneOffset.UTC);
    }
}
