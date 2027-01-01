package com.daquv.quviagent.account;

import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * IdP 가 SCIM 으로 사람을 바꾸는 자리 — 관리자처럼 쓰되 관리자가 못 하는 것은 못 한다. 계정의 id 는 IdP 의 {@code userName} 이고 바뀌지
 * 않는다.
 *
 * <p>불변식: 만든 계정은 비밀번호가 없다(IdP 로 로그인하고 PID-I2 의 email 묶음으로 이어진다). 지운 id 는 다시 태어나지 않는다. System
 * Admin·Access Admin 을 가진 계정은 멈추지도 지우지도 않는다. 역할·Custom Role 은 주지 않는다. 감사 줄은 부르는 쪽(SCIM 문)이 남긴다.
 */
@Service
public class ProvisionedPeople {

    private static final int MAX_NAME = 100;

    /** SCIM 이 보는 계정 — {@code active} 는 해지되지 않았는가다(만료는 보지 않는다). */
    public record Person(String id, String name, boolean active) {
    }

    private final QuringUserRepository users;
    private final QuringUserRoleRepository roles;
    private final People people;
    private final TransactionTemplate tx;

    ProvisionedPeople(QuringUserRepository users, QuringUserRoleRepository roles, People people,
                      PlatformTransactionManager txm) {
        this.users = users;
        this.roles = roles;
        this.people = people;
        this.tx = new TransactionTemplate(txm);
    }

    public Optional<Person> find(String id) {
        return id == null ? Optional.empty() : users.findLive(id).map(ProvisionedPeople::person);
    }

    /** 대소문자만 다른 id 도 같은 사람이다 — SCIM 의 {@code userName} 은 대소문자를 가리지 않는다. */
    public Optional<Person> findIgnoringCase(String userName) {
        return userName == null ? Optional.empty()
                : users.findLiveIgnoreCase(userName.strip()).map(ProvisionedPeople::person);
    }

    /** 묘비가 아닌 계정 모두 — id 순. */
    public List<Person> all() {
        return users.findAllLive().stream().map(ProvisionedPeople::person).toList();
    }

    /**
     * @throws CustomRoles.Rejected {@code request.invalid}(400) — id 꼴이 아니다. {@code account.idTaken}(409) — 살아 있는 계정이 그
     *                              id 를 쓴다(대소문자만 달라도). {@code account.tombstone}(409) — 지운 계정의 id 다
     */
    public Person create(String id, String name, boolean active) {
        String clean = id == null ? "" : id.strip();
        if (!LoginService.LOGIN_ID.matcher(clean).matches()) {
            throw People.invalid("userName is 3 to 100 letters, digits or . _ @ -");
        }
        try {
            tx.executeWithoutResult(s -> {
                if (users.findLiveIgnoreCase(clean).isPresent()) {
                    throw new CustomRoles.Rejected("account.idTaken", 409, "an account already has that userName");
                }
                if (users.countIgnoreCase(clean) > 0) {
                    throw new CustomRoles.Rejected("account.tombstone", 409,
                            "that userName belonged to a deleted account and is never given again");
                }
                QuringUser user = QuringUser.builder().userId(clean).userPwd("").userNm(name(name, clean)).build();
                if (!active) {
                    user.revoke(People.now());
                }
                users.save(user);
            });
        } catch (DataIntegrityViolationException e) {
            throw new CustomRoles.Rejected("account.idTaken", 409, "an account already has that userName");
        }
        return find(clean).orElseThrow();
    }

    public Person rename(String id, String name) {
        tx.executeWithoutResult(s -> {
            QuringUser user = live(id);
            String next = name(name, user.getUserNm());
            if (!next.equals(user.getUserNm())) {
                user.rename(next);
                users.save(user);
            }
        });
        return find(id).orElseThrow();
    }

    /**
     * 해지하거나 해지를 푼다 — 만료는 건드리지 않는다.
     *
     * @throws CustomRoles.Rejected {@code account.restoresOthers}(403) — System Admin·Access Admin 을 가진 계정을 멈춘다
     */
    public Person setActive(String id, boolean active) {
        tx.executeWithoutResult(s -> {
            QuringUser user = live(id);
            if (!active && user.getRevokedAt() == null) {
                requireNotDeploymentWide(id);
                user.revoke(People.now());
                users.save(user);
            } else if (active && user.getRevokedAt() != null) {
                user.restore();
                users.save(user);
            }
        });
        return find(id).orElseThrow();
    }

    /** @throws CustomRoles.Rejected {@code account.restoresOthers}(403), {@code account.lastAccessAdmin}(409) */
    public void delete(String actor, String id) {
        live(id);
        requireNotDeploymentWide(id);
        people.tombstone(actor, id);
    }

    private void requireNotDeploymentWide(String id) {
        Set<Role> held = EnumSet.noneOf(Role.class);
        roles.findByUserId(id).forEach(r -> held.add(r.getRole()));
        if (People.holdsDeploymentWide(held)) {
            throw new CustomRoles.Rejected("account.restoresOthers", 403,
                    "an account holding System Admin or Access Admin is neither stopped nor deleted from the IdP");
        }
    }

    private QuringUser live(String id) {
        return users.findLive(id).orElseThrow(() -> new CustomRoles.Rejected("account.notFound", 404,
                "no such account"));
    }

    // 이름이 없으면 그대로 두고(만들 때는 id), 긴 이름은 칸에 맞게 자른다 — IdP 의 이름 때문에 사람을 못 들이지 않게.
    private static String name(String name, String fallback) {
        String clean = name == null || name.isBlank() ? fallback : name.strip();
        return clean.length() > MAX_NAME ? clean.substring(0, MAX_NAME) : clean;
    }

    private static Person person(QuringUser u) {
        return new Person(u.getUserId(), u.getUserNm(), u.getRevokedAt() == null);
    }
}
