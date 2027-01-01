package com.daquv.quviagent.account;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 계정의 지금 상태를 읽는 단 하나의 자리 — 토큰을 찍고(로그인·브라우저·quvi·MCP 클라이언트), 받은 토큰의 사람이 아직 쓸 수
 * 있는지 보는 모든 길이 이것을 부른다.
 */
@Service
public class Accounts {

    // IN 목록의 길이를 제한하는 DBMS 가 있다.
    private static final int IN_CHUNK = 500;

    private final QuringUserRepository users;
    private final QuringUserRoleRepository roles;
    private final QuringCustomRoleRepository customRoles;
    // Group 기능이 Accounts 를 거쳐 계정을 읽으므로 생성 때 잡지 않고 부를 때 찾는다.
    private final ObjectProvider<AccountReach> reach;
    private final Clock clock;

    @Autowired
    Accounts(QuringUserRepository users, QuringUserRoleRepository roles, QuringCustomRoleRepository customRoles,
             ObjectProvider<AccountReach> reach) {
        this(users, roles, customRoles, reach, Clock.systemUTC());
    }

    Accounts(QuringUserRepository users, QuringUserRoleRepository roles, QuringCustomRoleRepository customRoles,
             ObjectProvider<AccountReach> reach, Clock clock) {
        this.users = users;
        this.roles = roles;
        this.customRoles = customRoles;
        this.reach = reach;
        this.clock = clock;
    }

    /** 쓸 수 있는 계정이면 그 순간의 모양, 묘비·회수·만료·없는 계정이면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Account> usable(String userId) {
        if (userId == null || userId.isBlank()) {
            return Optional.empty();
        }
        return users.findLive(userId).filter(u -> u.isUsableAt(now())).map(this::snapshot);
    }

    /**
     * 그 계정 줄을 이 트랜잭션이 끝날 때까지 잠근다 — quvi-data 가 한 사람의 custom context commit 을 줄 세우는 락과 같은 줄이라, 두 앱의
     * commit·되돌리기가 서로 기다린다. 없는 계정·묘비는 잠그지 않는다(quvi-data 와 같다).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockLive(String userId) {
        users.lockLive(userId);
    }

    /** 그 계정의 지금 비밀번호를 가리키는 표시 — 비밀번호가 바뀌거나 재설정되면 달라진다. 바뀐 적이 없거나 없는 계정이면 빈 글자다. */
    @Transactional(readOnly = true)
    public String passwordMark(String userId) {
        return users.findLive(userId).map(QuringUser::passwordMark).orElse("");
    }

    /** {@link #usable} 이거나 {@link AuthRejected#unavailable()}. */
    public Account require(String userId) {
        return usable(userId).orElseThrow(AuthRejected::unavailable);
    }

    /** 묘비가 아닌 계정 가운데 그 Universe 를 고른 계정의 id — 첫 기동이 Universe 의 사람을 그 Group 에 넣을 때 읽는다. */
    @Transactional(readOnly = true)
    public List<String> liveIdsChoosing(Long universeId) {
        return users.findLiveInUniverse(universeId).stream().map(QuringUser::getUserId).toList();
    }

    /** 묘비가 아닌 계정 모두의 id. */
    @Transactional(readOnly = true)
    public List<String> liveIds() {
        return users.findAllLive().stream().map(QuringUser::getUserId).toList();
    }

    /** 묘비가 아닌 계정 가운데 그 역할 하나라도 가진 계정의 id — 쓸 수 있는지(회수·만료)는 보지 않는다. */
    @Transactional(readOnly = true)
    public List<String> liveIdsHolding(Set<Role> held) {
        return held.isEmpty() ? List.of() : roles.findLiveHolders(held);
    }

    /** 쓸 수 있는 계정 모두의 id → 이름, id 순. */
    @Transactional(readOnly = true)
    public Map<String, String> usableNames() {
        LocalDateTime now = now();
        Map<String, String> out = new LinkedHashMap<>();
        for (QuringUser u : users.findAllLive()) {
            if (u.isUsableAt(now)) {
                out.put(u.getUserId(), u.getUserNm());
            }
        }
        return out;
    }

    /** @param usable 회수·만료가 아니다 */
    public record Known(String name, boolean usable) {
    }

    /** 그 계정들의 지금 이름과 쓸 수 있는지. 없는 계정과 묘비는 빠진다 — 묘비에는 그 사람의 이름이 없다. */
    @Transactional(readOnly = true)
    public Map<String, Known> known(Collection<String> userIds) {
        LocalDateTime now = now();
        List<String> ids = userIds.stream().distinct().toList();
        Map<String, Known> out = new HashMap<>();
        for (int from = 0; from < ids.size(); from += IN_CHUNK) {
            for (QuringUser u : users.findLiveIn(new ArrayList<>(ids.subList(from, Math.min(from + IN_CHUNK, ids.size()))))) {
                out.put(u.getUserId(), new Known(u.getUserNm(), u.isUsableAt(now)));
            }
        }
        return out;
    }

    /** 묘비가 아닌 계정인가 — 쓸 수 있는지(회수·만료)는 보지 않는다. */
    @Transactional(readOnly = true)
    public boolean isLive(String userId) {
        return userId != null && users.findLive(userId).isPresent();
    }

    Account snapshot(QuringUser user) {
        Set<Role> held = EnumSet.noneOf(Role.class);
        for (QuringUserRole r : roles.findByUserId(user.getUserId())) {
            if (r.getRole().known()) {
                held.add(r.getRole());
            }
        }
        AccountReach r = reach.getIfAvailable();
        List<Long> universes = r == null ? List.of() : r.universesOf(user.getUserId());
        Map<String, Object> attributes = r == null ? Map.of() : r.attributesOf(user.getUserId());
        return new Account(user.getUserId(), user.getUserNm(), held, customRoles.idsHeldBy(user.getUserId()),
                defaultUniverse(user.getUniverseId(), universes), universes, attributes);
    }

    /** 고른 것이 아직 그 사람의 것이면 그것, 아니면 가장 작은 id, 없으면 null. */
    static Long defaultUniverse(Long chosen, List<Long> universes) {
        if (chosen != null && universes.contains(chosen)) {
            return chosen;
        }
        return universes.isEmpty() ? null : universes.get(0);
    }

    LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }
}
