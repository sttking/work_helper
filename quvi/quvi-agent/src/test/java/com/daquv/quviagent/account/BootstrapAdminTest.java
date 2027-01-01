package com.daquv.quviagent.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * invariant — a deployment with no Access Admin does not start unless the first account is set under an id not yet used, and one that already
 * has an Access Admin starts with the setting empty.
 *
 * <p>Rule: PID-I39
 */
class BootstrapAdminTest {

    private final QuringUserRepository users = mock(QuringUserRepository.class);
    private final QuringUserRoleRepository roles = mock(QuringUserRoleRepository.class);
    private final PasswordHasher hasher = mock(PasswordHasher.class);
    private final PlatformTransactionManager txm = mock(PlatformTransactionManager.class);

    private BootstrapAdmin bootstrap(String userId, String password, boolean passwordLogin) {
        return new BootstrapAdmin(users, roles, hasher, txm, userId, password, passwordLogin);
    }

    @Test
    void anEmptyDeploymentWithoutTheFirstAccountDoesNotStart() {
        when(roles.countHolders(Role.ACCESS_ADMIN)).thenReturn(0L);

        assertThatThrownBy(() -> bootstrap("", "", true).run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID");
        assertThatThrownBy(() -> bootstrap("root", " ", true).run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("QUVI_AGENT_BOOTSTRAP_ADMIN_PASSWORD");
    }

    @Test
    void anIdAlreadyUsedStopsTheStartAndIsNotPromoted() {
        when(roles.countHolders(Role.ACCESS_ADMIN)).thenReturn(0L);
        when(users.countIgnoreCase("root")).thenReturn(1L);
        List<QuringUserRole> savedRoles = new ArrayList<>();
        when(roles.save(any(QuringUserRole.class))).thenAnswer(i -> {
            savedRoles.add(i.getArgument(0));
            return i.getArgument(0);
        });

        assertThatThrownBy(() -> bootstrap("root", "first", true).run(null)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("QUVI_AGENT_BOOTSTRAP_ADMIN_USER_ID").hasMessageContaining("already used");
        assertThat(savedRoles).isEmpty();
    }

    @Test
    void anInstanceStartingBesideTheOneThatCreatedTheFirstAccountStarts() {
        when(roles.countHolders(Role.ACCESS_ADMIN)).thenReturn(0L, 1L);
        when(users.countIgnoreCase("root")).thenReturn(1L);

        assertThatCode(() -> bootstrap("root", "first", true).run(null)).doesNotThrowAnyException();
    }

    @Test
    void aDeploymentThatAlreadyHasAnAccessAdminStartsWithTheSettingEmpty() {
        when(roles.countHolders(Role.ACCESS_ADMIN)).thenReturn(1L);

        assertThatCode(() -> bootstrap("", "", true).run(null)).doesNotThrowAnyException();
    }

    @Test
    void theFirstAccountIsBornSystemAdminAndAccessAdminAndMustChangeItsPassword() {
        when(roles.countHolders(Role.ACCESS_ADMIN)).thenReturn(0L);
        when(users.countIgnoreCase("root")).thenReturn(0L);
        when(hasher.hash("first")).thenReturn("hashed");
        List<QuringUser> savedUsers = new ArrayList<>();
        List<QuringUserRole> savedRoles = new ArrayList<>();
        when(users.save(any(QuringUser.class))).thenAnswer(i -> {
            savedUsers.add(i.getArgument(0));
            return i.getArgument(0);
        });
        when(roles.save(any(QuringUserRole.class))).thenAnswer(i -> {
            savedRoles.add(i.getArgument(0));
            return i.getArgument(0);
        });

        bootstrap("root", "first", true).run(null);

        assertThat(savedUsers).singleElement().satisfies(u -> {
            assertThat(u.getUserId()).isEqualTo("root");
            assertThat(u.getMustChangePassword()).isTrue();
        });
        assertThat(savedRoles).extracting(QuringUserRole::getRole)
                .containsExactlyInAnyOrder(Role.SYSTEM_ADMIN, Role.ACCESS_ADMIN);
    }
}
