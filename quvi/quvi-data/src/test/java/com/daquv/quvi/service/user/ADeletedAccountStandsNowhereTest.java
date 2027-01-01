package com.daquv.quvi.service.user;

import java.time.LocalDateTime;
import com.daquv.quvi.fixture.AccountRows;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.auth.AccountState;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.user.UserRoleService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — quring 이 지운 계정의 행은 id 를 막는 묘비다: 어느 문으로도 서지 않고, 없는 사람처럼 역할 없는 가상 사용자로
 * 서지도 않으며, 목록에 섞이지 않는다.
 *
 * Rule: AR-I16
 */
class ADeletedAccountStandsNowhereTest extends BaseIntegrationTest {

    @Autowired private UserService userService;
    @Autowired private UserRepository userRepository;
    @Autowired private UserRoleService userRoleService;

    @Test
    void theDeletedAccountStandsNowhere() {
        userRepository.saveAndFlush(AccountRows.tombstone(
                User.builder().userId("reuse-row").userPwd("hash").userNm("n").build(), LocalDateTime.now()));

        assertThat(userRoleService.authenticationOf("reuse-row")).isEmpty();
        assertThat(userRoleService.actorFor("reuse-row").kind()).isEqualTo(DelegatedActor.Kind.DELETED_ID);
        assertThat(userService.accountStateOf("reuse-row"))
                .as("앞단 인증이 헤더 역할로 세우지 않게 없는 id 와 가른다").isEqualTo(AccountState.BLOCKED);
        assertThat(userRepository.findLive("reuse-row")).isEmpty();
        assertThat(userRepository.findAllLive()).extracting(User::getUserId).doesNotContain("reuse-row");
        assertThat(userRepository.findLiveUnassigned()).extracting(User::getUserId).doesNotContain("reuse-row");
    }
}
