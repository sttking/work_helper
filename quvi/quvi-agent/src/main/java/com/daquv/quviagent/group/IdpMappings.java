package com.daquv.quviagent.group;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.settings.IdpGroupClaim;

/**
 * IdP 의 어느 값이 지닌 Request Attribute 가 되는지와 배포의 그룹 클레임 — Access Admin 만 읽고 바꾼다. 줄이 이름하지 않은 값은 지니지
 * 않는다. 바꾼 것은 다음 SCIM 요청·다음 IdP 로그인부터 선다.
 */
@Service
public class IdpMappings {

    /** 값이 어디서 오는가 — 저장되는 값이라 이름을 바꾸지 않는다. */
    public enum Source {
        /** SCIM User 의 속성 경로. */
        SCIM,
        /** ID token 의 클레임 이름. */
        CLAIM,
        /** 더 새 버전이 저장한, 이 버전이 모르는 값 — 어느 속성에도 맞추지 않는다. */
        UNREAD
    }

    /** {@code from} 의 값을 {@code name} 으로 지닌다. */
    public record Line(String from, String name) {
    }

    private static final int MAX_LINES = 100;
    private static final int MAX_FROM = 255;
    private static final int MAX_CLAIM = 100;

    private final QuringIdpAttributeMappingRepository lines;
    private final IdpGroupClaim groupClaim;
    private final Accounts accounts;
    private final AuditLog audit;
    private final TransactionTemplate tx;

    IdpMappings(QuringIdpAttributeMappingRepository lines, IdpGroupClaim groupClaim, Accounts accounts,
                AuditLog audit, PlatformTransactionManager txm) {
        this.lines = lines;
        this.groupClaim = groupClaim;
        this.accounts = accounts;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
    }

    // ===== 다른 기능이 읽는 것 =====

    public List<Line> lines(Source source) {
        List<Line> out = new ArrayList<>();
        for (QuringIdpAttributeMapping m : lines.findAllLines()) {
            if (m.getSource() == source) {
                out.add(new Line(m.getIdpName(), m.getAttributeName()));
            }
        }
        return out;
    }

    /** 그 출처의 줄이 지니는 이름 — 다른 출처가 IdP 몫을 갈 때 이 이름들은 남긴다. */
    public Set<String> names(Source source) {
        Set<String> out = new HashSet<>();
        lines(source).forEach(l -> out.add(l.name()));
        return out;
    }

    public Optional<String> groupClaim() {
        return groupClaim.get();
    }

    // ===== Access Admin =====

    public IdpApi.Mappings read(String actor) {
        requireAccessAdmin(actor);
        return view();
    }

    /**
     * 셋을 통째로 바꾼다.
     *
     * @param validScimPath SCIM 경로로 읽히는가 — SCIM 의 문법은 그 문이 쥔다
     */
    public IdpApi.Mappings replace(String actor, IdpApi.Mappings wanted, Predicate<String> validScimPath) {
        requireAccessAdmin(actor);
        if (wanted == null) {
            throw GroupRejected.invalid("a body is required");
        }
        String claim = wanted.groupClaim() == null || wanted.groupClaim().isBlank() ? null
                : wanted.groupClaim().strip();
        if (claim != null && (claim.length() > MAX_CLAIM || claim.chars().anyMatch(Character::isISOControl))) {
            throw GroupRejected.invalid("groupClaim is at most " + MAX_CLAIM + " characters");
        }
        List<Line> scim = clean(wanted.scim(), "scim", validScimPath);
        List<Line> claims = clean(wanted.claims(), "claims", from -> true);
        tx.executeWithoutResult(s -> {
            if (lines.findAllLines().stream().anyMatch(m -> m.getSource() == Source.UNREAD)) {
                throw GroupRejected.unread();
            }
            lines.deleteAllLines();
            LocalDateTime at = LocalDateTime.now(ZoneOffset.UTC);
            scim.forEach(l -> lines.save(new QuringIdpAttributeMapping(Source.SCIM, l.from(), l.name(), actor, at)));
            claims.forEach(l -> lines.save(new QuringIdpAttributeMapping(Source.CLAIM, l.from(), l.name(), actor,
                    at)));
            groupClaim.set(claim, actor);
        });
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.IDP_MAPPING_CHANGED,
                "idp-mappings", null, "replace", null, null));
        return view();
    }

    private IdpApi.Mappings view() {
        return new IdpApi.Mappings(groupClaim.get().orElse(null), wire(lines(Source.SCIM)),
                wire(lines(Source.CLAIM)));
    }

    private static List<IdpApi.AttributeMapping> wire(List<Line> lines) {
        return lines.stream().map(l -> new IdpApi.AttributeMapping(l.from(), l.name())).toList();
    }

    private static List<Line> clean(List<IdpApi.AttributeMapping> given, String field, Predicate<String> valid) {
        if (given == null) {
            return List.of();
        }
        if (given.size() > MAX_LINES) {
            throw GroupRejected.invalid(field + " has at most " + MAX_LINES + " lines");
        }
        List<Line> out = new ArrayList<>();
        Set<String> froms = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (IdpApi.AttributeMapping m : given) {
            if (m == null || m.from() == null || m.from().isBlank() || m.name() == null) {
                throw GroupRejected.invalid("a line of " + field + " names from and name");
            }
            String from = m.from().strip();
            if (from.length() > MAX_FROM || from.chars().anyMatch(Character::isISOControl) || !valid.test(from)) {
                throw GroupRejected.invalid("a line of " + field + " has a from that is not a usable name or path");
            }
            String name = m.name().strip();
            KeptAttributes.checkName(name);
            if (!froms.add(from) || !names.add(JoinCondition.normalize(name))) {
                throw GroupRejected.invalid(field + " names the same from or the same name twice");
            }
            out.add(new Line(from, name));
        }
        return out;
    }

    private void requireAccessAdmin(String actor) {
        if (accounts.usable(actor).map(a -> !a.roles().contains(Role.ACCESS_ADMIN)).orElse(true)) {
            audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.PERMISSION_REFUSED,
                    "role:ACCESS_ADMIN", null, "NOT_HELD", null, null));
            throw GroupRejected.forbidden("only an Access Admin reads and sets which IdP values are kept");
        }
    }
}
