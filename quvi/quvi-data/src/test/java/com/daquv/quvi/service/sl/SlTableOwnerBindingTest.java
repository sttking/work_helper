package com.daquv.quvi.service.sl;

import com.daquv.quvi.fixture.UserFixtures;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.entity.SlOwnerKind;
import com.daquv.quvi.entity.SlTableOwner;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.UserRole;
import com.daquv.quvi.entity.UserRoleSource;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.repository.SlTableOwnerRepository;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.repository.UserRoleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — Semantic Table Owner 행은 그 Universe 의 DB Source binding 아래에만 생긴다. 없는 binding 이나
 * 다른 Universe 의 binding 을 가리키는 오너는 저장되지 않는다. 오너를 비우는 것은 새 행을 만들지 않으므로 binding 이
 * 없어도 된다.
 *
 * Rule: DL-I5
 */
class SlTableOwnerBindingTest extends BaseSlIntegrationTest {

    private static final Integer OWN_CONNECTION = 1;
    private static final Integer OTHER_CONNECTION = 2;
    private static final Long MISSING_BINDING = Long.MAX_VALUE;
    private static final String TABLE = "t_orders";
    private static final String OWNER = "binding_owner";

    @Autowired private SlTableOwnerService ownerService;
    @Autowired private SlTableOwnerRepository ownerRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleRepository userRoleRepository;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anOwnerUnderAnotherUniversesBindingIsRejected() {
        Long universeId = prepare();
        Long otherBinding = universeSourceIdFor(OTHER_CONNECTION);

        assertThatThrownBy(() -> ownerService.replaceOwners(universeId, otherBinding, null, null, TABLE, owners()))
                .isInstanceOf(BusinessException.class);
        assertThat(ownerRepository.findByUniverseIdOrderByTableNameAscUserIdAsc(universeId)).isEmpty();
    }

    @Test
    void anOwnerUnderAMissingBindingIsRejected() {
        Long universeId = prepare();

        assertThatThrownBy(() -> ownerService.replaceOwners(universeId, MISSING_BINDING, null, null, TABLE, owners()))
                .isInstanceOf(BusinessException.class);
        assertThat(ownerRepository.findByUniverseIdOrderByTableNameAscUserIdAsc(universeId)).isEmpty();
    }

    @Test
    void anOwnerUnderItsOwnUniversesBindingIsStored() {
        Long universeId = prepare();

        ownerService.replaceOwners(universeId, universeSourceIdFor(OWN_CONNECTION), null, null, TABLE, owners());

        assertThat(ownerRepository.findByUniverseIdOrderByTableNameAscUserIdAsc(universeId))
                .extracting(SlTableOwner::getUserId)
                .containsExactly(OWNER);
    }

    @Test
    void clearingOwnersOfAMissingBindingRemovesTheStrandedRows() {
        Long universeId = prepare();
        ownerRepository.saveAndFlush(SlTableOwner.builder()
                .universeId(universeId)
                .universeSourceId(MISSING_BINDING)
                .tableName(TABLE)
                .userId(OWNER)
                .kind(SlOwnerKind.BUSINESS)
                .createdBy("test")
                .build());

        ownerService.replaceOwners(universeId, MISSING_BINDING, null, null, TABLE, List.of());

        assertThat(ownerRepository.findByUniverseIdOrderByTableNameAscUserIdAsc(universeId)).isEmpty();
    }

    private static List<SlTableOwnerService.OwnerInput> owners() {
        return List.of(new SlTableOwnerService.OwnerInput(OWNER, "BUSINESS"));
    }

    /** 그 Universe 에 선 오너 후보와 Universe Admin 으로 선 호출자를 깔고 Universe id 를 돌려준다. */
    private Long prepare() {
        Long universeId = universeIdFor(OWN_CONNECTION);
        User owner = userRepository.findLive(OWNER).orElseGet(() -> userRepository.save(
                User.builder().userId(OWNER).userPwd("").userNm(OWNER).build()));
        owner.assignUniverse(universeId);
        userRepository.saveAndFlush(owner);
        userRoleRepository.deleteAllInBatch(userRoleRepository.findByUserId(OWNER));
        userRoleRepository.saveAndFlush(UserRole.builder().userId(OWNER).role(QuviRole.SL_EDITOR)
                .source(UserRoleSource.DIRECT).grantedBy("test").build());

        User admin = userRepository.findLive("binding_admin").orElseGet(() -> userRepository.save(
                User.builder().userId("binding_admin").userPwd("").userNm("binding_admin").build()));
        admin.assignUniverse(universeId);
        userRepository.saveAndFlush(admin);
        QuviUserDetails details = new QuviUserDetails(admin, UserFixtures.OPERATOR_ROLES);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
        return universeId;
    }
}
