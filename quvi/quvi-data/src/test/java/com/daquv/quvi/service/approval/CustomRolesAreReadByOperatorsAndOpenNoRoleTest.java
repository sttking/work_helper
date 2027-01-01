package com.daquv.quvi.service.approval;

import com.daquv.quvi.entity.CustomRole;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.dto.approval.CustomRoleMemberView;
import com.daquv.quvi.dto.approval.CustomRoleView;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Custom Role 의 목록과 구성원은 승인할 사람을 고르는 운영자와 관리자만 읽고, Custom Role 을 쥐는 것만으로
 * 사람의 역할은 하나도 늘지 않는다.
 *
 * Rule: AP-I1
 */
class CustomRolesAreReadByOperatorsAndOpenNoRoleTest extends ApprovalIntegrationTest {

    @Autowired private CustomRoleService service;
    @Autowired private UserRoleService userRoleService;

    @Test
    void universeOperatorsReadTheListButAPersonWithNoRoleDoesNot() {
        Long universeId = universe();
        String holder = person(universeId);
        CustomRole role = customRole("deciders", holder);

        for (QuviRole reader : new QuviRole[] {QuviRole.UNIVERSE_ADMIN, QuviRole.SYSTEM_ADMIN, QuviRole.ACCESS_ADMIN}) {
            actAs(person(universeId, reader), reader);
            assertThat(service.list()).extracting(CustomRoleView::id).contains(role.getCustomRoleId());
            assertThat(service.members(role.getCustomRoleId())).extracting(CustomRoleMemberView::userId)
                    .containsExactly(holder);
        }
        actAs(person(universeId));
        assertThatThrownBy(() -> service.list()).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.members(role.getCustomRoleId())).isInstanceOf(BusinessException.class);
    }

    @Test
    void holdingACustomRoleAddsNoRoleToThePerson() {
        String holder = person(universe());
        customRole("deciders", holder);

        assertThat(userRoleService.rolesOfUserId(holder)).isEmpty();
    }
}
