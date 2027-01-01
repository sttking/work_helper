package com.daquv.quviagent.account;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.contract.PeopleApi;
import com.daquv.quviagent.group.SignupCodeGroups;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * Signup Code 를 만들고 거둔다 — 코드가 그것으로 선 계정의 역할·quring group·만료·발급 사유를 정한다.
 *
 * <p>불변식: 배포 전체 역할은 코드에 실리지 않는다. 역할을 싣는 코드는 Access Admin 만 만들고 거둔다. System Admin·Access Admin 은
 * 어느 코드든, Universe Admin 은 실은 Group 이 닿는 Universe 가 모두 자기 Universe 인(닿는 Universe 가 없으면 코드에 적힌 Universe 가 자기
 * 것인) 역할 없는 코드만 다룬다. 코드는 quring group 만 싣는다. 원문은 만든 응답에서 한 번만 나가고 저장되는 것은 해시뿐이다.
 *
 * <p>quvi-data 의 코드 표는 Universe 칸을 비우지 못하고 quvi-data 의 가입이 그 칸을 읽는다 — 실은 Group 이 닿는 Universe 가운데 가장 작은 id 를,
 * 닿는 Universe 가 없으면 요청이 적은 Universe 나 발급한 사람의 기본 Universe 를 적는다.
 */
@Service
public class SignupCodes {

    private static final Set<Role> ISSUERS = EnumSet.of(Role.ACCESS_ADMIN, Role.SYSTEM_ADMIN, Role.UNIVERSE_ADMIN);
    private static final int MAX_USES = 10_000;
    // quvi-data 의 코드와 같은 꼴 — 헷갈리는 글자(0/O, 1/I/L)를 뺀 31자, 다섯 자씩 네 묶음.
    private static final char[] ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789".toCharArray();
    private static final int GROUPS = 4;
    private static final int GROUP_LENGTH = 5;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final QuringSignupCodeRepository codes;
    private final SignupCodeGroups codeGroups;
    private final Accounts accounts;
    private final AuditLog audit;
    private final TransactionTemplate tx;
    private final int defaultValidityDays;

    SignupCodes(QuringSignupCodeRepository codes, SignupCodeGroups codeGroups, Accounts accounts, AuditLog audit,
                PlatformTransactionManager txm,
                @Value("${quvi.agent.signup-code.default-validity-days:14}") int defaultValidityDays) {
        this.codes = codes;
        this.codeGroups = codeGroups;
        this.accounts = accounts;
        this.audit = audit;
        this.tx = new TransactionTemplate(txm);
        this.defaultValidityDays = defaultValidityDays;
    }

    /** 누가 만들었든 다룰 수 있는 코드는 모두 보인다 — 거두기가 만든 사람을 묻지 않으니 목록도 묻지 않는다. */
    public PeopleApi.SignupCodeList list(String actor) {
        Account caller = requireIssuer(actor);
        List<QuringSignupCode> all = codes.findAllByOrderByCreatedAtDesc();
        Map<Long, List<Long>> carried = codeGroups.groupsOf(all.stream().map(QuringSignupCode::getSignupCodeId)
                .toList());
        List<QuringSignupCode> shown = wide(caller) ? all
                : all.stream().filter(c -> mayHandle(caller, c, carried.getOrDefault(c.getSignupCodeId(), List.of())))
                        .toList();
        LocalDateTime now = People.now();
        return new PeopleApi.SignupCodeList(shown.stream()
                .map(c -> view(c, carried.getOrDefault(c.getSignupCodeId(), List.of()), now)).toList());
    }

    public PeopleApi.SignupCodeIssued issue(String actor, PeopleApi.SignupCodeInput input) {
        Account caller = requireIssuer(actor);
        Set<Role> carried = People.grantable(input.roles() == null ? List.of() : input.roles());
        if (People.holdsDeploymentWide(carried)) {
            throw People.invalid("a Signup Code carries neither System Admin nor Access Admin");
        }
        if (!carried.isEmpty() && !caller.roles().contains(Role.ACCESS_ADMIN)) {
            throw People.accessAdminRefused(audit, actor, "only an Access Admin issues a Signup Code that carries roles");
        }
        List<Long> groups = codeGroups.requireQuringGroups(input.groupIds());
        List<Long> linked = codeGroups.universesOf(groups);
        Long universe = !linked.isEmpty() ? linked.get(0)
                : input.universeId() != null ? input.universeId() : caller.universeId();
        if (universe == null) {
            throw People.invalid("a Signup Code needs a Group linked to a Universe, and the issuer stands in none");
        }
        if (!mayHandle(caller, linked, universe)) {
            throw People.forbidden("a Universe Admin handles Signup Codes of its own Universes only");
        }
        int maxUses = input.maxUses() == null ? 1 : input.maxUses();
        if (maxUses < 1 || maxUses > MAX_USES) {
            throw People.invalid("maxUses is 1 to " + MAX_USES);
        }
        LocalDateTime expiresAt = input.expiresAt() == null ? People.now().plusDays(defaultValidityDays)
                : People.ahead(input.expiresAt(), "expiresAt");
        // 이미 끝난 계정 조건은 그 코드로 선 사람이 첫 로그인에서 막히는 모습으로만 드러난다.
        LocalDateTime accountExpiresAt = input.accountExpiresAt() == null ? null
                : People.ahead(input.accountExpiresAt(), "accountExpiresAt");
        String reason = People.reason(input.issueReason());
        String code = generate();
        QuringSignupCode saved = tx.execute(s -> {
            QuringSignupCode row = codes.save(QuringSignupCode.builder()
                    .codeHash(LoginService.codeHash(code)).roles(carried).universeId(universe).maxUses(maxUses)
                    .expiresAt(expiresAt).createdBy(actor).createdAt(People.now()).accountExpiresAt(accountExpiresAt)
                    .issueReason(reason).build());
            codeGroups.carry(row.getSignupCodeId(), groups);
            return row;
        });
        record(actor, saved.getSignupCodeId(), "issue");
        return new PeopleApi.SignupCodeIssued(code, view(saved, groups, People.now()));
    }

    /** 거둔다 — 이미 그 코드로 선 계정은 그대로다. */
    public PeopleApi.SignupCode revoke(String actor, String id) {
        Account caller = requireIssuer(actor);
        Long key = idOf(id);
        QuringSignupCode revoked = tx.execute(s -> {
            QuringSignupCode code = codes.findById(key).orElseThrow(SignupCodes::notFound);
            // 역할을 싣는 코드는 역할을 주는 일이라 Access Admin 의 것이다 — 그 Universe 의 Universe Admin 도 거두지 못한다.
            if (!code.roleSet().isEmpty() && !caller.roles().contains(Role.ACCESS_ADMIN)) {
                throw People.accessAdminRefused(audit, actor,
                        "only an Access Admin revokes a Signup Code that carries roles");
            }
            if (!mayHandle(caller, code, groupsOf(code))) {
                throw People.forbidden("a Universe Admin handles Signup Codes of its own Universes only");
            }
            code.revoke(People.now());
            return codes.save(code);
        });
        record(actor, revoked.getSignupCodeId(), "revoke");
        return view(revoked, groupsOf(revoked), People.now());
    }

    private Account requireIssuer(String actor) {
        return accounts.usable(actor).filter(a -> a.roles().stream().anyMatch(ISSUERS::contains))
                .orElseThrow(() -> People.forbidden(
                        "only an Access Admin, a System Admin or a Universe Admin handles Signup Codes"));
    }

    // System Admin·Access Admin 은 어느 코드든, Universe Admin 은 실은 Group 이 닿는 Universe 가 모두 자기 것인 코드를 다룬다. 닿는
    // Universe 가 없는 코드(Group 을 싣지 않았거나, 실은 Group 이 어디에도 이어지지 않은 것)는 코드에 적힌 Universe 로 잰다. 발급·목록·거두기가
    // 이 하나로 재야 발급한 코드를 보지도 거두지도 못하는 일이 없다.
    private static boolean mayHandle(Account caller, List<Long> linked, Long codeUniverse) {
        if (wide(caller)) {
            return true;
        }
        return linked.isEmpty() ? caller.reaches(codeUniverse) : linked.stream().allMatch(caller::reaches);
    }

    private boolean mayHandle(Account caller, QuringSignupCode code, List<Long> groups) {
        return wide(caller) || mayHandle(caller, codeGroups.universesOf(groups), code.getUniverseId());
    }

    private List<Long> groupsOf(QuringSignupCode code) {
        return codeGroups.groupsOf(List.of(code.getSignupCodeId())).getOrDefault(code.getSignupCodeId(), List.of());
    }

    private static boolean wide(Account caller) {
        return caller.roles().contains(Role.ACCESS_ADMIN) || caller.roles().contains(Role.SYSTEM_ADMIN);
    }

    private static PeopleApi.SignupCode view(QuringSignupCode c, List<Long> groups, LocalDateTime now) {
        String state;
        if (c.getRevokedAt() != null) {
            state = "revoked";
        } else if (c.expiredAt(now)) {
            state = "expired";
        } else if (c.getUsedCount() >= c.getMaxUses()) {
            state = "spent";
        } else {
            state = "usable";
        }
        return new PeopleApi.SignupCode(String.valueOf(c.getSignupCodeId()), People.names(c.roleSet()),
                c.getUniverseId(), c.getMaxUses(), c.getUsedCount(), People.millis(c.getExpiresAt()),
                People.millis(c.getRevokedAt()), state, c.getCreatedBy(), People.millis(c.getCreatedAt()),
                People.millis(c.getAccountExpiresAt()), c.getIssueReason(),
                groups.stream().map(String::valueOf).toList());
    }

    private void record(String actor, Long id, String kind) {
        audit.record(new AuditEntry(Instant.now(), null, null, actor, AuditEntry.Action.SIGNUP_CODE_CHANGED,
                "signup-code:" + id, null, kind, null, null));
    }

    private static String generate() {
        StringBuilder out = new StringBuilder();
        for (int g = 0; g < GROUPS; g++) {
            if (g > 0) {
                out.append('-');
            }
            for (int i = 0; i < GROUP_LENGTH; i++) {
                out.append(ALPHABET[RANDOM.nextInt(ALPHABET.length)]);
            }
        }
        return out.toString();
    }

    private static Long idOf(String id) {
        try {
            return Long.valueOf(id);
        } catch (NumberFormatException e) {
            throw notFound();
        }
    }

    private static CustomRoles.Rejected notFound() {
        return new CustomRoles.Rejected("signupCode.notFound", 404, "no such Signup Code");
    }
}
