package com.daquv.quvi.service;

import com.daquv.quvi.fixture.AccountRows;
import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.auth.UiProbeAccountDto;
import com.daquv.quvi.entity.UiProbeMode;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import com.daquv.quvi.service.user.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.lang.reflect.RecordComponent;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — UI 점검 문이 세울 수 있는 계정의 목록에는 허락이 꺼져 있지 않고 지금 들어올 수 있는(삭제·회수·만료가 아닌)
 *          계정만 오른다. 저장된 허락은 그대로(읽기 전용 1·전체 2) 실리고, 역할은 운영자가 준 것과 IdP 로 선 것을 합쳐 한 번씩이며,
 *          한 줄에는 로그인 id 와 점검에 필요한 칸 외에 이름·만료·발급 사유가 없다.
 *
 * Rule: AR-I26
 */
class UiProbeAccountsListTest extends BaseIntegrationTest {

    @Autowired private UserService userService;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;
    @Autowired private UniverseRepository universeRepository;

    private User save(String userId, UiProbeMode mode, Set<QuviRole> direct) {
        User user = User.builder().userId(userId).userPwd("").userNm("name-of-" + userId).build();
        AccountRows.uiProbe(user, mode);
        user = userRepository.save(user);
        UserFixtures.grant(userRoleRepository, userId, direct);
        userRoleRepository.flush();
        return user;
    }

    private UiProbeAccountDto listed(String userId) {
        return userService.uiProbeAccounts().stream().filter(a -> a.userId().equals(userId)).findFirst().orElse(null);
    }

    @Test
    void onlyAllowedAccountsAreListedWithTheirStoredMode() {
        save("pl-off", UiProbeMode.OFF, Set.of());
        save("pl-read", UiProbeMode.READ_ONLY, Set.of());
        save("pl-full", UiProbeMode.FULL, Set.of(QuviRole.UNIVERSE_ADMIN));

        assertThat(listed("pl-off")).isNull();
        assertThat(listed("pl-read").uiProbe()).isEqualTo(UiProbeMode.READ_ONLY.code());
        assertThat(listed("pl-full").uiProbe()).isEqualTo(UiProbeMode.FULL.code());
    }

    @Test
    void anAccountTheDoorCouldNotSignInIsNotListed() {
        User revoked = save("pl-revoked", UiProbeMode.READ_ONLY, Set.of());
        AccountRows.revokeAt(revoked, LocalDateTime.now().minusDays(1));
        User expired = save("pl-expired", UiProbeMode.FULL, Set.of());
        AccountRows.expireAt(expired, LocalDateTime.now().minusMinutes(1));
        User later = save("pl-expires-later", UiProbeMode.READ_ONLY, Set.of());
        AccountRows.expireAt(later, LocalDateTime.now().plusDays(3));
        User deleted = save("pl-deleted", UiProbeMode.READ_ONLY, Set.of());
        AccountRows.tombstone(deleted, LocalDateTime.now());
        userRepository.saveAll(List.of(revoked, expired, later, deleted));
        userRepository.flush();

        assertThat(listed("pl-revoked")).isNull();
        assertThat(listed("pl-expired")).isNull();
        assertThat(listed("pl-deleted")).isNull();
        assertThat(listed("pl-expires-later")).isNotNull();
    }

    @Test
    void rolesAreTheEffectiveNamesFromEverySourceEachOnce() {
        save("pl-roles", UiProbeMode.READ_ONLY, Set.of(QuviRole.UNIVERSE_ADMIN, QuviRole.SL_EDITOR));
        userRoleRepository.save(UserRole.builder().userId("pl-roles").role(QuviRole.UNIVERSE_ADMIN)
                .source(UserRoleSource.IDP).grantedBy("IdP").build());
        userRoleRepository.save(UserRole.builder().userId("pl-roles").role(QuviRole.AUDITOR)
                .source(UserRoleSource.IDP).grantedBy("IdP").build());
        userRoleRepository.flush();

        assertThat(listed("pl-roles").roles())
                .containsExactlyInAnyOrder("UNIVERSE_ADMIN", "SL_EDITOR", "AUDITOR");
    }

    @Test
    void theUniverseIdAndNameComeFromTheAccountsOwnAssignment() {
        Universe universe = universeRepository.save(Universe.builder().name("probe-list-universe").build());
        User assigned = save("pl-assigned", UiProbeMode.READ_ONLY, Set.of());
        assigned.assignUniverse(universe.getUniverseId());
        userRepository.save(assigned);
        userRepository.flush();

        UiProbeAccountDto row = listed("pl-assigned");

        assertThat(row.universeId()).isEqualTo(universe.getUniverseId());
        assertThat(row.universeName()).isEqualTo("probe-list-universe");
    }

    @Test
    void aRowCarriesNoNameExpiryOrIssueReason() {
        assertThat(Arrays.stream(UiProbeAccountDto.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("userId", "uiProbe", "universeId", "universeName", "roles");
    }
}
