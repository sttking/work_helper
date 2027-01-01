package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.User;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Semantic Layer 역할은 사다리다: 위 단계는 아래 단계의 일을 모두 하고, 운영자가 주는 단계는 하나다.
 * 관리 역할에는 위아래가 없다.
 *
 * Rule: AR-I1, AR-I25
 */
class SemanticLayerRolesAreALadderTest {

    @Test
    void aHigherLevelHoldsEveryLevelBelowIt() {
        assertThat(QuviRole.expand(Set.of(QuviRole.SL_MAINTAINER)))
                .containsExactlyInAnyOrder(QuviRole.SL_EDITOR, QuviRole.SL_APPROVER, QuviRole.SL_MAINTAINER);
        assertThat(QuviRole.expand(Set.of(QuviRole.SL_APPROVER)))
                .containsExactlyInAnyOrder(QuviRole.SL_EDITOR, QuviRole.SL_APPROVER);
        assertThat(QuviRole.expand(Set.of(QuviRole.SL_EDITOR))).containsExactly(QuviRole.SL_EDITOR);
    }

    @Test
    void administrativeRolesStayAsHeld() {
        assertThat(QuviRole.expand(Set.of(QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR)))
                .containsExactlyInAnyOrder(QuviRole.SYSTEM_ADMIN, QuviRole.AUDITOR);
    }

    @Test
    void theSignedInPersonCarriesTheExpandedRolesWhereverItIsBuilt() {
        QuviUserDetails details = new QuviUserDetails(User.builder().userId("m").build(),
                Set.of(QuviRole.SL_MAINTAINER));

        assertThat(details.hasRole(QuviRole.SL_EDITOR)).isTrue();
        assertThat(details.getAuthorities()).extracting(Object::toString).contains("ROLE_SL_EDITOR", "ROLE_SL_APPROVER");
    }
}
