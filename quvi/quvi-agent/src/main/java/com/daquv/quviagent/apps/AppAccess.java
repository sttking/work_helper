package com.daquv.quviagent.apps;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Role;

/**
 * 이 앱을 이 사람이 읽을 수 있나, 고칠 수 있나 — 사람이 가진 앱 권한의 단일 판정.
 *
 * <p>앱의 주인은 계정 하나다 — 앱은 Universe 를 모른다. <b>소유</b>만 역할에 따라 넓어진다: 주인은 자기 것을, 운영자는 모든 주인의 것을
 * 읽고 고친다. 주인이 아닌 사람에게 읽히는 길은 셋이다 — 모두에게 열렸거나, 주인이 그 사람을 받는 사람으로 지정했거나, 주인이 고른 Group 의
 * 구성원이거나. 못 읽는 것은 <b>없는 것</b>이다.
 *
 * <p>주인 없는 앱(제품이 싣거나 조직이 올린 것)은 여기서 다루지 않는다 — {@code needs} 가 정한다({@link AppNeeds}).
 */
final class AppAccess {

    /** 공유를 여는 역할 — 보고서의 운영자와 같은 집합이다. */
    private static final Set<Role> OPERATOR = Set.of(Role.UNIVERSE_ADMIN, Role.SYSTEM_ADMIN);

    /**
     * 앱이 지정한 읽는 사람 — 범위가 USERS 면 {@code users}, GROUPS 면 {@code groups} 만 본다.
     *
     * @param memberOf 읽으려는 사람이 구성원인 살아 있는 Group
     */
    record Audience(List<String> users, List<Long> groups, Collection<Long> memberOf) {

        static final Audience NONE = new Audience(List.of(), List.of(), List.of());
    }

    private AppAccess() {
    }

    static boolean operator(Account account) {
        return account.roles().stream().anyMatch(OPERATOR::contains);
    }

    static boolean readable(AppStore.View app, Account account, Audience audience) {
        if (app.ownerUserId() == null) {
            throw new IllegalArgumentException("an app without an owner is shown by its needs");
        }
        return app.ownerUserId().equals(account.userId()) || operator(account) || sharedWith(app, account, audience);
    }

    /** 공유 범위가 이 사람에게 닿나 — 역할은 보지 않는다. 운영자라서만 읽는 앱은 공유받은 앱이 아니다. */
    static boolean sharedWith(AppStore.View app, Account account, Audience audience) {
        return app.visibility() == AppVisibility.ALL
                || (app.visibility() == AppVisibility.USERS && audience.users().contains(account.userId()))
                || (app.visibility() == AppVisibility.GROUPS && audience.groups().stream()
                        .anyMatch(audience.memberOf()::contains));
    }

    /** 주인이거나 운영자 — 공유는 읽는 폭만 넓히므로 받은 사람은 고치지 못한다. */
    static boolean writable(AppStore.View app, Account account) {
        return app.ownerUserId() != null && (app.ownerUserId().equals(account.userId()) || operator(account));
    }
}
