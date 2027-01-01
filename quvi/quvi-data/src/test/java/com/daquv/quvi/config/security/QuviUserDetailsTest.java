package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.User;
import com.daquv.quvi.fixture.UserFixtures;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — `QuviUserDetails` 의 Spring Security UserDetails 매핑.
 *            (1) 역할마다 `ROLE_<역할>` GrantedAuthority 하나, 그리고 모두에게 `ROLE_SIGNED_IN`·역할이 있으면
 *                `ROLE_CONSOLE`. 그 밖의 이름은 싣지 않는다 — 매처가 역할로만 잰다.
 *                깨지면 `@PreAuthorize` 전체 무력화.
 *            (2) Account flag 4종 (`isEnabled`/`isAccountNonExpired`/`isAccountNonLocked`/
 *                `isCredentialsNonExpired`) 모두 true 고정. quvi-data 는 account locking · expiry
 *                기능을 의도적으로 두지 않는다. 한 flag 라도 false 회귀 시 모든 로그인 차단.
 *          순수 getter (`getUsername`/`getPassword`/`getUser`/`getUserId`/`getDomainName`) 는
 *          Lombok 패턴 anti-pattern 으로 삭제 (CLAUDE.md `Testing > Test purpose`).
 */
public class QuviUserDetailsTest {

    @Test
    public void testGetAuthorities_ReturnsOneAuthorityPerRole() {
        // Given
        User user = UserFixtures.createAdminUser();
        QuviUserDetails details = new QuviUserDetails(user, UserFixtures.OPERATOR_ROLES);

        // When
        var authorities = details.getAuthorities();

        // Then
        // Semantic Layer 단계는 사다리로 펼쳐 싣는다 — Maintainer 는 Approver·Editor 의 권한도 갖는다.
        assertThat(authorities).extracting(a -> a.getAuthority())
                .containsExactly("ROLE_SIGNED_IN", "ROLE_CONSOLE",
                        "ROLE_UNIVERSE_ADMIN", "ROLE_SL_EDITOR", "ROLE_SL_APPROVER", "ROLE_SL_MAINTAINER");
    }

    @Test
    public void testGetAuthorities_NoRole_ReturnsSignedInOnly() {
        // Given
        User user = UserFixtures.createCustomerUser();
        QuviUserDetails details = new QuviUserDetails(user, Set.of());

        // When
        var authorities = details.getAuthorities();

        // Then — 역할이 없는 사람은 질문하는 문 하나만 연다
        assertThat(authorities).extracting(a -> a.getAuthority()).containsExactly("ROLE_SIGNED_IN");
    }

    @Test
    public void testAccountFlags_AllReturnTrue() {
        // Given
        User user = UserFixtures.createAdminUser();
        QuviUserDetails details = new QuviUserDetails(user, UserFixtures.OPERATOR_ROLES);

        // When / Then
        assertThat(details.isEnabled()).isTrue();
        assertThat(details.isAccountNonExpired()).isTrue();
        assertThat(details.isAccountNonLocked()).isTrue();
        assertThat(details.isCredentialsNonExpired()).isTrue();
    }
}
